package net.morphismmc.lwjglx.tooling.shim

import net.morphismmc.lwjglx.tooling.generate.ApiAnnotationSupport
import net.morphismmc.lwjglx.tooling.generate.DelegatingMethodEmitter
import net.morphismmc.lwjglx.tooling.graph.ClassGraph
import net.morphismmc.lwjglx.tooling.graph.MemberSig
import net.morphismmc.lwjglx.tooling.graph.TypeResolver
import net.morphismmc.lwjglx.tooling.support.BytecodeSupport
import net.morphismmc.lwjglx.tooling.support.LWJGLMigrationRegistry
import org.objectweb.asm.ClassReader
import org.objectweb.asm.Label
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.FieldInsnNode
import org.objectweb.asm.tree.MethodInsnNode
import org.objectweb.asm.tree.MethodNode
import org.objectweb.asm.tree.TypeInsnNode
import java.util.TreeMap
import java.util.TreeSet

/**
 * Tier 4 `REBIND` analyzer & bytecode emitter: identifies removed OpenGL extension classes whose
 * `static native` methods can be rebound to LWJGL 3 `JNI.call*` / `GLNativeDispatch` / static-indexed
 * `libffi`, converges reachability to a fixed point, and synthesizes pure Java 8 (`V1_8`) bytecode.
 */
object RebindEngine {
    const val JNI_CLASS = "org/lwjgl/system/JNI"
    const val GL_NATIVE_DISPATCH = "net/morphismmc/lwjglx/GLNativeDispatch"
    const val CONTEXT_CAPABILITIES = "org/lwjgl/opengl/ContextCapabilities"

    data class JniIndex(
        val byDesc: Map<String, String>,
    )

    sealed interface NativeBinding {
        data class DirectJni(
            val jniMethodName: String,
            val jniDesc: String,
            val widened: Boolean,
        ) : NativeBinding

        data class MapBuffer(
            val jniMethodName: String,
            val jniDesc: String,
            val cArgTypes: List<Type>,
        ) : NativeBinding

        data object GetPointerv : NativeBinding

        data object LibFfi : NativeBinding
    }

    data class RebindClassPlan(
        val name: String,
        val bindings: Map<MemberSig, NativeBinding>,
        val requiredCapFields: Set<String>,
    )

    data class RebindAnalysisResult(
        val survivingClasses: Map<String, RebindClassPlan>,
        val eliminatedReasons: Map<String, String>,
    )

    class RebindStats {
        var directJni = 0
        var widenedJni = 0
        var mapBuffer = 0
        var getPointerv = 0
        var libffi = 0

        val totalNatives: Int get() = directJni + widenedJni + mapBuffer + getPointerv + libffi
    }

    fun buildJniIndex(lwjgl3: ClassGraph): JniIndex {
        val jniNode = lwjgl3.nodes[JNI_CLASS] ?: return JniIndex(emptyMap())
        val map = LinkedHashMap<String, String>()
        for (m in jniNode.methods.orEmpty()) {
            val isPubStatic = (m.access and Opcodes.ACC_PUBLIC) != 0 && (m.access and Opcodes.ACC_STATIC) != 0
            if (!isPubStatic || !m.name.startsWith("call")) continue
            // Reject `N` (CLong): 32-bit on Win64 LLP64; use `P`/`J` for 64-bit long pointers.
            if ('N' in m.name) continue
            map.putIfAbsent(m.desc, m.name)
        }
        return JniIndex(map)
    }

    fun analyzeCandidates(
        removedAll: List<String>,
        manualClasses: Set<String>,
        forwardClasses: Set<String>,
        lwjgl2: ClassGraph,
        lwjgl3: ClassGraph,
        jniIndex: JniIndex,
    ): RebindAnalysisResult {
        val candidates = LinkedHashMap<String, RebindClassPlan>()
        val eliminated = TreeMap<String, String>()

        for (name in removedAll) {
            if (!name.startsWith("org/lwjgl/opengl/")) continue
            if (name in manualClasses || name in forwardClasses || name == CONTEXT_CAPABILITIES) continue
            val node = lwjgl2.nodes[name] ?: continue
            if ((node.access and Opcodes.ACC_PUBLIC) == 0) continue

            val full = lwjgl2.fullNode(name) ?: continue
            val natives = full.methods.orEmpty().filter { (it.access and Opcodes.ACC_NATIVE) != 0 }
            if (natives.isEmpty()) continue

            // Every native method must be static with trailing `long function_pointer`.
            if (!natives.all { (it.access and Opcodes.ACC_STATIC) != 0 && it.desc.contains("J)") }) {
                eliminated[name] = "Contains non-GL-style native method(s)"
                continue
            }

            val bindings = LinkedHashMap<MemberSig, NativeBinding>()
            var invalidReason: String? = null
            for (m in natives) {
                val binding = classifyNativeBinding(m, jniIndex)
                if (binding == null) {
                    invalidReason = "Unsupported native signature ${m.name}${m.desc}"
                    break
                }
                bindings[MemberSig(m.name, m.desc)] = binding
            }
            if (invalidReason != null) {
                eliminated[name] = invalidReason
                continue
            }

            // Collect `ContextCapabilities.<fn>:J` fields read by this class.
            val capPtrs = TreeSet<String>()
            for (m in full.methods.orEmpty()) {
                if (lwjgl2.isSecondaryOnlyMethod(name, m.name, m.desc)) continue
                for (insn in m.instructions) {
                    if (insn is FieldInsnNode && insn.owner == CONTEXT_CAPABILITIES && insn.desc == "J") {
                        capPtrs += insn.name
                    }
                }
            }
            candidates[name] = RebindClassPlan(name, bindings, capPtrs)
        }

        // Fixed-point elimination: drop any REBIND candidate referencing an unreachable class.
        var changed = true
        while (changed) {
            changed = false
            val iter = candidates.entries.iterator()
            while (iter.hasNext()) {
                val (name, _) = iter.next()
                // Downgrade any GL extension whose companion `*Util` class (e.g. NVVideoCaptureUtil)
                // was eliminated due to non-GL platform native methods.
                val companionUtil = "${name}Util"
                if (companionUtil in eliminated) {
                    eliminated[name] = "Companion utility class downgraded to STUB: $companionUtil"
                    iter.remove()
                    changed = true
                    continue
                }
                val full = lwjgl2.fullNode(name) ?: continue
                val badRef =
                    findUnreachableRebindRef(
                        className = name,
                        node = full,
                        survivingRebind = candidates.keys,
                        manualClasses = manualClasses,
                        forwardClasses = forwardClasses,
                        lwjgl2 = lwjgl2,
                        lwjgl3 = lwjgl3,
                    )
                if (badRef != null) {
                    eliminated[name] = "Unreachable reference: $badRef"
                    iter.remove()
                    changed = true
                }
            }
        }

        return RebindAnalysisResult(candidates, eliminated)
    }

    fun classifyNativeBinding(
        method: MethodNode,
        jniIndex: JniIndex,
    ): NativeBinding? {
        val desc = method.desc
        // Pattern 3: GetPointerv `(IIJJ)Ljava/nio/ByteBuffer;`
        if (desc == "(IIJJ)Ljava/nio/ByteBuffer;") {
            return NativeBinding.GetPointerv
        }
        // Pattern 2: MapBuffer `(...JLjava/nio/ByteBuffer;J)Ljava/nio/ByteBuffer;`
        if (desc.endsWith("JLjava/nio/ByteBuffer;J)Ljava/nio/ByteBuffer;")) {
            val args = Type.getArgumentTypes(desc)
            if (args.size >= 4) {
                val cArgs = args.slice(0 until args.size - 3)
                if (cArgs.all { it.sort != Type.OBJECT && it.sort != Type.ARRAY }) {
                    val jniDesc =
                        buildString {
                            append('(')
                            for (t in cArgs) append(if (t == Type.BYTE_TYPE || t == Type.BOOLEAN_TYPE) 'I' else t.descriptor)
                            append("J)J")
                        }
                    val jniName = jniIndex.byDesc[jniDesc]
                    if (jniName != null) {
                        return NativeBinding.MapBuffer(jniName, jniDesc, cArgs)
                    }
                }
            }
            return null
        }

        // Pattern 1: Direct JNI match
        jniIndex.byDesc[desc]?.let { return NativeBinding.DirectJni(it, desc, widened = false) }

        // Pattern 1b: C ABI B/Z -> I widened JNI match
        val widenedDesc = widenBZ(desc)
        if (widenedDesc != desc) {
            jniIndex.byDesc[widenedDesc]?.let { return NativeBinding.DirectJni(it, widenedDesc, widened = true) }
        }

        // Pattern 4: libffi static-indexed fallback for remaining primitive/void signatures
        val args = Type.getArgumentTypes(desc)
        val ret = Type.getReturnType(desc)
        if (args.isNotEmpty() &&
            args.last() == Type.LONG_TYPE &&
            args.all { it.sort != Type.OBJECT && it.sort != Type.ARRAY } &&
            ret.sort != Type.OBJECT &&
            ret.sort != Type.ARRAY
        ) {
            return NativeBinding.LibFfi
        }
        return null
    }

    fun emitClass(
        name: String,
        plan: RebindClassPlan,
        lwjgl2: ClassGraph,
        typeResolver: TypeResolver,
        ffiDescriptors: MutableMap<String, Int>,
        stats: RebindStats,
    ): ByteArray {
        val raw = checkNotNull(lwjgl2.rawBytes(name))
        val node = ClassNode(Opcodes.ASM9)
        ClassReader(raw).accept(node, 0)
        node.version = maxOf(node.version, Opcodes.V1_8)

        val newMethods = ArrayList<MethodNode>(node.methods.size)
        for (m in node.methods) {
            val sig = MemberSig(m.name, m.desc)
            val binding = plan.bindings[sig]
            if (binding != null) {
                newMethods += synthesizeRebindMethod(m, binding, ffiDescriptors, stats)
            } else {
                newMethods += BytecodeSupport.inlineJsrIfNeeded(m)
            }
        }
        node.methods = newMethods

        // Preserve secondary-baseline-only (e.g. LWJGL 2.9.1) public/protected ConstantValue fields.
        val existingFieldSigs = node.fields.orEmpty().mapTo(HashSet()) { MemberSig(it.name, it.desc) }
        lwjgl2.nodes[name]?.fields.orEmpty().forEach { f ->
            val sig = MemberSig(f.name, f.desc)
            if (sig !in existingFieldSigs &&
                lwjgl2.isSecondaryOnlyField(name, f.name, f.desc) &&
                ApiAnnotationSupport.isPublicOrProtectedApi(f.access) &&
                f.value != null &&
                (f.access and (Opcodes.ACC_STATIC or Opcodes.ACC_FINAL)) == (Opcodes.ACC_STATIC or Opcodes.ACC_FINAL)
            ) {
                node.fields.add(
                    org.objectweb.asm.tree
                        .FieldNode(Opcodes.ASM9, f.access, f.name, f.desc, f.signature, f.value),
                )
                existingFieldSigs += sig
            }
        }

        ApiAnnotationSupport.stampClassAndPublicMembers(node, lwjgl2)
        val cw = typeResolver.frameComputingWriter()
        node.accept(cw)
        return cw.toByteArray()
    }

    private fun widenBZ(desc: String): String {
        val args = Type.getArgumentTypes(desc)
        val ret = Type.getReturnType(desc)
        return buildString {
            append('(')
            for (t in args) {
                if (t == Type.BYTE_TYPE || t == Type.BOOLEAN_TYPE) append('I') else append(t.descriptor)
            }
            append(')')
            append(ret.descriptor)
        }
    }

    private fun findUnreachableRebindRef(
        className: String,
        node: ClassNode,
        survivingRebind: Set<String>,
        manualClasses: Set<String>,
        forwardClasses: Set<String>,
        lwjgl2: ClassGraph,
        lwjgl3: ClassGraph,
    ): String? {
        fun isReachableClass(target: String): Boolean {
            if (target == className) return true
            if (!target.startsWith(BytecodeSupport.ORG_LWJGL_PREFIX)) return BytecodeSupport.isPlatformClass(target)
            if (target in lwjgl3.nodes) return true
            if (target in survivingRebind || target in manualClasses || target in forwardClasses) return true
            if (target in LWJGLMigrationRegistry.KNOWN_REBIND_SUPPORT_CLASSES) return true
            // Constant-only or exception classes in lwjgl2 without natives will be VENDOR.
            val tNode = lwjgl2.nodes[target]
            if (tNode != null && tNode.methods.orEmpty().none { (it.access and Opcodes.ACC_NATIVE) != 0 }) {
                val tRefs = lwjgl2.outgoingRefs[target].orEmpty()
                if (tRefs.all { !it.startsWith(BytecodeSupport.ORG_LWJGL_PREFIX) && BytecodeSupport.isPlatformClass(it) }) {
                    return true
                }
            }
            return false
        }

        node.superName?.let { if (!isReachableClass(it)) return it }
        node.interfaces?.forEach { if (!isReachableClass(it)) return it }

        for (m in node.methods.orEmpty()) {
            if (lwjgl2.isSecondaryOnlyMethod(className, m.name, m.desc)) continue
            for (arg in Type.getArgumentTypes(m.desc)) {
                val obj = BytecodeSupport.elementInternalName(arg) ?: continue
                if (!isReachableClass(obj)) return obj
            }
            BytecodeSupport.elementInternalName(Type.getReturnType(m.desc))?.let { if (!isReachableClass(it)) return it }
            for (insn in m.instructions) {
                when (insn) {
                    is TypeInsnNode -> {
                        val obj = BytecodeSupport.rawToInternalName(insn.desc) ?: continue
                        if (!isReachableClass(obj)) return obj
                    }

                    is FieldInsnNode -> {
                        if (!isReachableClass(insn.owner)) return "${insn.owner}.${insn.name}"
                    }

                    is MethodInsnNode -> {
                        val owner = BytecodeSupport.rawToInternalName(insn.owner) ?: continue
                        if (!isReachableClass(owner)) return "$owner.${insn.name}${insn.desc}"
                    }
                }
            }
        }
        return null
    }

    private fun synthesizeRebindMethod(
        original: MethodNode,
        binding: NativeBinding,
        ffiDescriptors: MutableMap<String, Int>,
        stats: RebindStats,
    ): MethodNode {
        val access = original.access and Opcodes.ACC_NATIVE.inv()
        val mv = MethodNode(Opcodes.ASM9, access, original.name, original.desc, original.signature, original.exceptions?.toTypedArray())
        val args = Type.getArgumentTypes(original.desc)
        val ret = Type.getReturnType(original.desc)

        mv.visitCode()
        when (binding) {
            is NativeBinding.DirectJni -> {
                if (binding.widened) stats.widenedJni++ else stats.directJni++
                var slot = 0
                for (arg in args) {
                    mv.visitVarInsn(arg.getOpcode(Opcodes.ILOAD), slot)
                    slot += arg.size
                }
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, JNI_CLASS, binding.jniMethodName, binding.jniDesc, false)
                mv.visitInsn(ret.getOpcode(Opcodes.IRETURN))
            }

            is NativeBinding.MapBuffer -> {
                stats.mapBuffer++
                val paramSlots = IntArray(args.size)
                var slot = 0
                for (i in args.indices) {
                    paramSlots[i] = slot
                    slot += args[i].size
                }
                val cArgCount = args.size - 3
                for (i in 0 until cArgCount) {
                    mv.visitVarInsn(args[i].getOpcode(Opcodes.ILOAD), paramSlots[i])
                }
                mv.visitVarInsn(Opcodes.LLOAD, paramSlots[args.lastIndex])
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, JNI_CLASS, binding.jniMethodName, binding.jniDesc, false)
                mv.visitVarInsn(Opcodes.LLOAD, paramSlots[args.size - 3])
                mv.visitVarInsn(Opcodes.ALOAD, paramSlots[args.size - 2])
                mv.visitMethodInsn(
                    Opcodes.INVOKESTATIC,
                    GL_NATIVE_DISPATCH,
                    "mapped",
                    "(JJLjava/nio/ByteBuffer;)Ljava/nio/ByteBuffer;",
                    false,
                )
                mv.visitInsn(Opcodes.ARETURN)
            }

            is NativeBinding.GetPointerv -> {
                stats.getPointerv++
                mv.visitVarInsn(Opcodes.ILOAD, 0)
                mv.visitVarInsn(Opcodes.ILOAD, 1)
                mv.visitVarInsn(Opcodes.LLOAD, 2)
                mv.visitVarInsn(Opcodes.LLOAD, 4)
                mv.visitMethodInsn(
                    Opcodes.INVOKESTATIC,
                    GL_NATIVE_DISPATCH,
                    "getPointerv",
                    "(IIJJ)Ljava/nio/ByteBuffer;",
                    false,
                )
                mv.visitInsn(Opcodes.ARETURN)
            }

            is NativeBinding.LibFfi -> {
                stats.libffi++
                val cifId = ffiDescriptors.computeIfAbsent(original.desc) { ffiDescriptors.size }
                val cArgCount = args.size - 1
                val paramSlots = IntArray(args.size)
                var slot = 0
                for (i in args.indices) {
                    paramSlots[i] = slot
                    slot += args[i].size
                }

                DelegatingMethodEmitter.pushInt(mv, cArgCount)
                mv.visitIntInsn(Opcodes.NEWARRAY, Opcodes.T_LONG)
                for (i in 0 until cArgCount) {
                    mv.visitInsn(Opcodes.DUP)
                    DelegatingMethodEmitter.pushInt(mv, i)
                    val t = args[i]
                    mv.visitVarInsn(t.getOpcode(Opcodes.ILOAD), paramSlots[i])
                    when (t.sort) {
                        Type.BOOLEAN, Type.BYTE, Type.CHAR, Type.SHORT, Type.INT -> {
                            mv.visitInsn(Opcodes.I2L)
                        }

                        Type.LONG -> {}

                        Type.FLOAT -> {
                            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Float", "floatToRawIntBits", "(F)I", false)
                            mv.visitInsn(Opcodes.I2L)
                        }

                        Type.DOUBLE -> {
                            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Double", "doubleToRawLongBits", "(D)J", false)
                        }

                        else -> {
                            error("Unsupported libffi argument type: $t")
                        }
                    }
                    mv.visitInsn(Opcodes.LASTORE)
                }

                val arrSlot = slot
                mv.visitVarInsn(Opcodes.ASTORE, arrSlot)
                mv.visitVarInsn(Opcodes.LLOAD, paramSlots[args.lastIndex])
                DelegatingMethodEmitter.pushInt(mv, cifId)
                mv.visitVarInsn(Opcodes.ALOAD, arrSlot)
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, GL_NATIVE_DISPATCH, "ffi", "(JI[J)J", false)

                when (ret.sort) {
                    Type.VOID -> {
                        mv.visitInsn(Opcodes.POP2)
                        mv.visitInsn(Opcodes.RETURN)
                    }

                    Type.LONG -> {
                        mv.visitInsn(Opcodes.LRETURN)
                    }

                    Type.INT -> {
                        mv.visitInsn(Opcodes.L2I)
                        mv.visitInsn(Opcodes.IRETURN)
                    }

                    Type.BYTE -> {
                        mv.visitInsn(Opcodes.L2I)
                        mv.visitInsn(Opcodes.I2B)
                        mv.visitInsn(Opcodes.IRETURN)
                    }

                    Type.SHORT -> {
                        mv.visitInsn(Opcodes.L2I)
                        mv.visitInsn(Opcodes.I2S)
                        mv.visitInsn(Opcodes.IRETURN)
                    }

                    Type.CHAR -> {
                        mv.visitInsn(Opcodes.L2I)
                        mv.visitInsn(Opcodes.I2C)
                        mv.visitInsn(Opcodes.IRETURN)
                    }

                    Type.BOOLEAN -> {
                        val isZero = Label()
                        val done = Label()
                        mv.visitInsn(Opcodes.LCONST_0)
                        mv.visitInsn(Opcodes.LCMP)
                        mv.visitJumpInsn(Opcodes.IFEQ, isZero)
                        mv.visitInsn(Opcodes.ICONST_1)
                        mv.visitJumpInsn(Opcodes.GOTO, done)
                        mv.visitLabel(isZero)
                        mv.visitInsn(Opcodes.ICONST_0)
                        mv.visitLabel(done)
                        mv.visitInsn(Opcodes.IRETURN)
                    }

                    Type.FLOAT -> {
                        mv.visitInsn(Opcodes.L2I)
                        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Float", "intBitsToFloat", "(I)F", false)
                        mv.visitInsn(Opcodes.FRETURN)
                    }

                    Type.DOUBLE -> {
                        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Double", "longBitsToDouble", "(J)D", false)
                        mv.visitInsn(Opcodes.DRETURN)
                    }

                    else -> {
                        error("Unsupported libffi return type: $ret")
                    }
                }
            }
        }
        mv.visitMaxs(0, 0)
        mv.visitEnd()
        return mv
    }
}
