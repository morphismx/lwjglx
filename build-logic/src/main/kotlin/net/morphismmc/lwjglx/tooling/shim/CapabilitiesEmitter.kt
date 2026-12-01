package net.morphismmc.lwjglx.tooling.shim

import net.morphismmc.lwjglx.tooling.generate.ApiAnnotationSupport
import net.morphismmc.lwjglx.tooling.graph.ClassGraph
import net.morphismmc.lwjglx.tooling.graph.TypeResolver
import net.morphismmc.lwjglx.tooling.support.BytecodeSupport
import org.objectweb.asm.Label
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.FieldInsnNode
import org.objectweb.asm.tree.FieldNode
import org.objectweb.asm.tree.LdcInsnNode
import org.objectweb.asm.tree.MethodNode
import java.util.TreeSet

/**
 * Tier 5 `CAPABILITIES` emitter: synthesizes `org.lwjgl.opengl.ContextCapabilities` obeying the
 * Capability Honesty principle (STUB/unserviced extensions are hardcoded `false` without querying
 * driver extensions; surviving REBIND extensions short-circuit before resolving GL function addresses).
 */
object CapabilitiesEmitter {
    private const val CONTEXT_CAPABILITIES = RebindEngine.CONTEXT_CAPABILITIES
    private const val GL_CAPABILITIES = "org/lwjgl/opengl/GLCapabilities"
    private const val GL_NATIVE_DISPATCH = RebindEngine.GL_NATIVE_DISPATCH

    private data class CapInitEntry(
        val fieldName: String,
        val glSymbol: String,
    )

    fun emit(
        lwjgl2: ClassGraph,
        lwjgl3: ClassGraph,
        typeResolver: TypeResolver,
        manualClasses: Set<String>,
        forwardClasses: Set<String>,
        vendorClasses: Set<String>,
        rebindPtrsByClass: Map<String, Set<String>>,
        stubClasses: Set<String>,
    ): ByteArray {
        val cc2Full = checkNotNull(lwjgl2.fullNode(CONTEXT_CAPABILITIES))
        val gc3Node = lwjgl3.nodes[GL_CAPABILITIES]
        val gc3BoolFields =
            gc3Node
                ?.fields
                .orEmpty()
                .filter { it.desc == "Z" && (it.access and Opcodes.ACC_PUBLIC) != 0 }
                .mapTo(HashSet()) { it.name }

        val symbolByField = LinkedHashMap<String, String>()
        val entriesByExtFlag = LinkedHashMap<String, MutableList<CapInitEntry>>()
        for (m in cc2Full.methods.orEmpty()) {
            if (!m.name.endsWith("_initNativeFunctionAddresses")) continue
            val extFlag = "GL_" + m.name.removeSuffix("_initNativeFunctionAddresses")
            val entries = entriesByExtFlag.getOrPut(extFlag) { ArrayList() }
            var lastLdc: String? = null
            for (insn in m.instructions) {
                when (insn) {
                    is LdcInsnNode -> {
                        val s = insn.cst as? String
                        if (s != null) lastLdc = s
                    }

                    is FieldInsnNode -> {
                        if (insn.opcode == Opcodes.PUTFIELD &&
                            insn.owner == CONTEXT_CAPABILITIES &&
                            insn.desc == "J" &&
                            lastLdc != null
                        ) {
                            symbolByField.putIfAbsent(insn.name, lastLdc)
                            entries += CapInitEntry(insn.name, lastLdc)
                            lastLdc = null
                        }
                    }
                }
            }
        }

        val allRequiredPtrFields = TreeSet<String>()
        for (ptrs in rebindPtrsByClass.values) {
            allRequiredPtrFields += ptrs
        }

        val servicedNormalized = HashSet<String>()
        val stubNormalized = HashSet<String>()
        for (cls in manualClasses + forwardClasses + vendorClasses + rebindPtrsByClass.keys) {
            if (cls.startsWith("org/lwjgl/opengl/")) {
                servicedNormalized += cls.removePrefix("org/lwjgl/opengl/").lowercase()
            }
        }
        for (cls in stubClasses) {
            if (cls.startsWith("org/lwjgl/opengl/")) {
                stubNormalized += cls.removePrefix("org/lwjgl/opengl/").lowercase()
            }
        }

        val rebindPtrsByFlag = LinkedHashMap<String, MutableList<CapInitEntry>>()
        for ((flag, entries) in entriesByExtFlag) {
            val needed = entries.filter { it.fieldName in allRequiredPtrFields }
            if (needed.isNotEmpty()) {
                val unique = LinkedHashMap<String, CapInitEntry>()
                for (e in needed) {
                    unique.putIfAbsent(e.fieldName, e)
                }
                rebindPtrsByFlag[flag] = unique.values.toMutableList()
            }
        }

        val out = ClassNode(Opcodes.ASM9)
        out.version = Opcodes.V1_8
        out.access = Opcodes.ACC_PUBLIC or Opcodes.ACC_SUPER
        out.name = CONTEXT_CAPABILITIES
        out.superName = BytecodeSupport.JAVA_LANG_OBJECT

        val boolFields =
            cc2Full.fields
                .orEmpty()
                .filter { it.desc == "Z" && (it.access and Opcodes.ACC_PUBLIC) != 0 }
                .sortedBy { it.name }

        for (f in boolFields) {
            val fn = FieldNode(Opcodes.ASM9, Opcodes.ACC_PUBLIC or Opcodes.ACC_FINAL, f.name, "Z", null, null)
            val origins = lwjgl2.originsOfField(CONTEXT_CAPABILITIES, f.name, "Z")
            if (origins.isNotEmpty()) {
                fn.invisibleAnnotations = ApiAnnotationSupport.addLwjgl2ApiIfAbsent(fn.invisibleAnnotations, origins)
            }
            out.fields.add(fn)
        }

        // Package-private final long pointer fields ONLY for surviving REBIND classes (NO @LWJGL2Api).
        for (ptrField in allRequiredPtrFields) {
            out.fields.add(FieldNode(Opcodes.ASM9, Opcodes.ACC_FINAL, ptrField, "J", null, null))
        }

        val classOrigins = lwjgl2.originsOfClass(CONTEXT_CAPABILITIES)
        if (classOrigins.isNotEmpty()) {
            out.invisibleAnnotations = ApiAnnotationSupport.addLwjgl2ApiIfAbsent(out.invisibleAnnotations, classOrigins)
        }

        // Package-private `<init>(Z)V` delegating to `public <init>()V`.
        val compatCtor = MethodNode(Opcodes.ASM9, 0, "<init>", "(Z)V", null, null)
        compatCtor.visitCode()
        compatCtor.visitVarInsn(Opcodes.ALOAD, 0)
        compatCtor.visitMethodInsn(Opcodes.INVOKESPECIAL, CONTEXT_CAPABILITIES, "<init>", "()V", false)
        compatCtor.visitInsn(Opcodes.RETURN)
        compatCtor.visitMaxs(0, 0)
        compatCtor.visitEnd()
        out.methods.add(compatCtor)

        // Primary constructor `public ContextCapabilities()`.
        val ctor = MethodNode(Opcodes.ASM9, Opcodes.ACC_PUBLIC, "<init>", "()V", null, null)
        ctor.visitCode()
        ctor.visitVarInsn(Opcodes.ALOAD, 0)
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, BytecodeSupport.JAVA_LANG_OBJECT, "<init>", "()V", false)

        ctor.visitMethodInsn(Opcodes.INVOKESTATIC, "org/lwjgl/opengl/GL", "getCapabilities", "()L$GL_CAPABILITIES;", false)
        ctor.visitVarInsn(Opcodes.ASTORE, 1)

        ctor.visitVarInsn(Opcodes.ALOAD, 1)
        ctor.visitMethodInsn(
            Opcodes.INVOKESTATIC,
            GL_NATIVE_DISPATCH,
            "queryDriverExtensions",
            "(L$GL_CAPABILITIES;)Ljava/util/Set;",
            false,
        )
        ctor.visitVarInsn(Opcodes.ASTORE, 2)

        ctor.visitMethodInsn(
            Opcodes.INVOKESTATIC,
            "org/lwjgl/opengl/GL",
            "getFunctionProvider",
            "()Lorg/lwjgl/system/FunctionProvider;",
            false,
        )
        ctor.visitVarInsn(Opcodes.ASTORE, 3)

        val resolvedPtrsEmitted = HashSet<String>()
        for (f in boolFields) {
            val flag = f.name
            val norm = flag.removePrefix("GL_").replace("_", "").lowercase()
            val isStubbed = norm in stubNormalized
            val inGlCaps3 = flag in gc3BoolFields
            val rebindEntries = rebindPtrsByFlag[flag].orEmpty()
            val isServiced = norm in servicedNormalized || rebindEntries.isNotEmpty()

            when {
                isStubbed -> {
                    ctor.visitVarInsn(Opcodes.ALOAD, 0)
                    ctor.visitInsn(Opcodes.ICONST_0)
                    ctor.visitFieldInsn(Opcodes.PUTFIELD, CONTEXT_CAPABILITIES, flag, "Z")
                }

                rebindEntries.isNotEmpty() -> {
                    emitShortCircuitedRebindFlag(ctor, flag, rebindEntries, resolvedPtrsEmitted)
                }

                inGlCaps3 -> {
                    ctor.visitVarInsn(Opcodes.ALOAD, 0)
                    ctor.visitVarInsn(Opcodes.ALOAD, 1)
                    ctor.visitFieldInsn(Opcodes.GETFIELD, GL_CAPABILITIES, flag, "Z")
                    ctor.visitFieldInsn(Opcodes.PUTFIELD, CONTEXT_CAPABILITIES, flag, "Z")
                }

                isServiced && flag.startsWith("GL_") -> {
                    ctor.visitVarInsn(Opcodes.ALOAD, 0)
                    ctor.visitVarInsn(Opcodes.ALOAD, 2)
                    ctor.visitLdcInsn(flag)
                    ctor.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/Set", "contains", "(Ljava/lang/Object;)Z", true)
                    ctor.visitFieldInsn(Opcodes.PUTFIELD, CONTEXT_CAPABILITIES, flag, "Z")
                }

                else -> {
                    ctor.visitVarInsn(Opcodes.ALOAD, 0)
                    ctor.visitInsn(Opcodes.ICONST_0)
                    ctor.visitFieldInsn(Opcodes.PUTFIELD, CONTEXT_CAPABILITIES, flag, "Z")
                }
            }
        }

        for (ptrField in allRequiredPtrFields) {
            if (ptrField in resolvedPtrsEmitted) continue
            val sym = symbolByField[ptrField] ?: ptrField
            ctor.visitVarInsn(Opcodes.ALOAD, 0)
            ctor.visitVarInsn(Opcodes.ALOAD, 3)
            ctor.visitLdcInsn(sym)
            ctor.visitMethodInsn(
                Opcodes.INVOKESTATIC,
                GL_NATIVE_DISPATCH,
                "getFunctionAddress",
                "(Lorg/lwjgl/system/FunctionProvider;Ljava/lang/String;)J",
                false,
            )
            ctor.visitFieldInsn(Opcodes.PUTFIELD, CONTEXT_CAPABILITIES, ptrField, "J")
        }

        ctor.visitInsn(Opcodes.RETURN)
        ctor.visitMaxs(0, 0)
        ctor.visitEnd()
        out.methods.add(ctor)

        val cw = typeResolver.frameComputingWriter()
        out.accept(cw)
        return cw.toByteArray()
    }

    private fun emitShortCircuitedRebindFlag(
        mv: MethodVisitor,
        flag: String,
        entries: List<CapInitEntry>,
        emittedPtrs: MutableSet<String>,
    ) {
        val notPresent = Label()
        val done = Label()

        mv.visitVarInsn(Opcodes.ALOAD, 2)
        mv.visitLdcInsn(flag)
        mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/Set", "contains", "(Ljava/lang/Object;)Z", true)
        mv.visitJumpInsn(Opcodes.IFEQ, notPresent)

        mv.visitInsn(Opcodes.ICONST_1)
        mv.visitVarInsn(Opcodes.ISTORE, 4)

        for (entry in entries) {
            mv.visitVarInsn(Opcodes.ALOAD, 3)
            mv.visitLdcInsn(entry.glSymbol)
            mv.visitMethodInsn(
                Opcodes.INVOKESTATIC,
                GL_NATIVE_DISPATCH,
                "getFunctionAddress",
                "(Lorg/lwjgl/system/FunctionProvider;Ljava/lang/String;)J",
                false,
            )
            mv.visitVarInsn(Opcodes.LSTORE, 5)

            if (emittedPtrs.add(entry.fieldName)) {
                mv.visitVarInsn(Opcodes.ALOAD, 0)
                mv.visitVarInsn(Opcodes.LLOAD, 5)
                mv.visitFieldInsn(Opcodes.PUTFIELD, CONTEXT_CAPABILITIES, entry.fieldName, "J")
            }

            val nonZero = Label()
            mv.visitVarInsn(Opcodes.LLOAD, 5)
            mv.visitInsn(Opcodes.LCONST_0)
            mv.visitInsn(Opcodes.LCMP)
            mv.visitJumpInsn(Opcodes.IFNE, nonZero)
            mv.visitInsn(Opcodes.ICONST_0)
            mv.visitVarInsn(Opcodes.ISTORE, 4)
            mv.visitLabel(nonZero)
        }

        mv.visitVarInsn(Opcodes.ALOAD, 0)
        mv.visitVarInsn(Opcodes.ILOAD, 4)
        mv.visitFieldInsn(Opcodes.PUTFIELD, CONTEXT_CAPABILITIES, flag, "Z")
        mv.visitJumpInsn(Opcodes.GOTO, done)

        mv.visitLabel(notPresent)
        mv.visitVarInsn(Opcodes.ALOAD, 0)
        mv.visitInsn(Opcodes.ICONST_0)
        mv.visitFieldInsn(Opcodes.PUTFIELD, CONTEXT_CAPABILITIES, flag, "Z")

        mv.visitLabel(done)
    }
}
