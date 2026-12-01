package net.morphismmc.lwjglx.tooling.shim

import net.morphismmc.lwjglx.tooling.generate.ApiAnnotationSupport
import net.morphismmc.lwjglx.tooling.generate.DelegatingMethodEmitter
import net.morphismmc.lwjglx.tooling.graph.ClassGraph
import net.morphismmc.lwjglx.tooling.graph.TypeResolver
import net.morphismmc.lwjglx.tooling.support.BytecodeSupport
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.FieldNode
import org.objectweb.asm.tree.InnerClassNode
import org.objectweb.asm.tree.MethodNode
import java.util.TreeSet

/**
 * Tier 6 `STUB` closure expander & bytecode emitter: computes the transitive type/nested-class
 * closure for uncovered removed LWJGL 2 classes and emits throwing `V1_8` stubs preserving
 * signatures, constants, and `InnerClasses` metadata.
 */
object StubEmitter {
    fun computeClosure(
        removedAll: List<String>,
        covered: Set<String>,
        lwjgl2: ClassGraph,
        lwjgl3: ClassGraph,
        extraRoots: Set<String> = emptySet(),
    ): Set<String> {
        val stubs = TreeSet<String>()
        val queue = ArrayDeque<String>()

        fun enqueue(name: String) {
            if (!name.startsWith(BytecodeSupport.ORG_LWJGL_PREFIX)) return
            if (name in lwjgl3.nodes || name in covered) return
            if (name !in lwjgl2.nodes) return
            if (stubs.add(name)) {
                queue.add(name)
            }
        }

        for (name in removedAll) {
            if (name in covered) continue
            val node = lwjgl2.nodes[name] ?: continue
            if (ApiAnnotationSupport.isPublicOrProtectedApi(node.access)) {
                enqueue(name)
            }
        }
        for (root in extraRoots) {
            enqueue(root)
        }

        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            val node = lwjgl2.nodes[current] ?: continue

            node.superName?.let(::enqueue)
            node.interfaces?.forEach(::enqueue)

            node.fields?.forEach { f ->
                if (ApiAnnotationSupport.isPublicOrProtectedApi(f.access)) {
                    BytecodeSupport.elementInternalName(Type.getType(f.desc))?.let(::enqueue)
                }
            }
            node.methods?.forEach { m ->
                if (ApiAnnotationSupport.isPublicOrProtectedApi(m.access)) {
                    Type.getArgumentTypes(m.desc).forEach { BytecodeSupport.elementInternalName(it)?.let(::enqueue) }
                    BytecodeSupport.elementInternalName(Type.getReturnType(m.desc))?.let(::enqueue)
                    m.exceptions?.forEach(::enqueue)
                }
            }

            if ('$' in current) {
                enqueue(current.substringBeforeLast('$'))
            }

            val nestedPrefix = "$current$"
            for (candidate in removedAll) {
                if (candidate.startsWith(nestedPrefix)) {
                    val nestedNode = lwjgl2.nodes[candidate] ?: continue
                    if (ApiAnnotationSupport.isPublicOrProtectedApi(nestedNode.access)) {
                        enqueue(candidate)
                    }
                }
            }
        }

        return stubs
    }

    fun emitClass(
        name: String,
        lwjgl2: ClassGraph,
        lwjgl3: ClassGraph,
        typeResolver: TypeResolver,
    ): ByteArray {
        val src = checkNotNull(lwjgl2.nodes[name])
        val isInterface = (src.access and Opcodes.ACC_INTERFACE) != 0
        val out = ClassNode(Opcodes.ASM9)
        out.version = Opcodes.V1_8
        out.access = src.access
        out.name = src.name
        out.signature = src.signature
        out.superName = src.superName ?: BytecodeSupport.JAVA_LANG_OBJECT
        out.interfaces = ArrayList(src.interfaces.orEmpty())

        src.innerClasses?.forEach { ic ->
            if (ic.name == name || (ic.outerName == name && ApiAnnotationSupport.isPublicOrProtectedApi(ic.access))) {
                out.innerClasses.add(InnerClassNode(ic.name, ic.outerName, ic.innerName, ic.access))
            }
        }

        val interfaceDefaultFields = ArrayList<FieldNode>()
        src.fields
            ?.filter { ApiAnnotationSupport.isPublicOrProtectedApi(it.access) }
            ?.forEach { f ->
                val fn = FieldNode(Opcodes.ASM9, f.access, f.name, f.desc, f.signature, f.value)
                out.fields.add(fn)
                if (isInterface && f.value == null && (f.access and Opcodes.ACC_STATIC) != 0) {
                    interfaceDefaultFields += fn
                }
            }

        if (interfaceDefaultFields.isNotEmpty()) {
            val clinit = MethodNode(Opcodes.ASM9, Opcodes.ACC_STATIC, "<clinit>", "()V", null, null)
            clinit.visitCode()
            for (f in interfaceDefaultFields) {
                BytecodeSupport.pushDefaultValue(clinit, Type.getType(f.desc))
                clinit.visitFieldInsn(Opcodes.PUTSTATIC, name, f.name, f.desc)
            }
            clinit.visitInsn(Opcodes.RETURN)
            clinit.visitMaxs(0, 0)
            clinit.visitEnd()
            out.methods.add(clinit)
        }

        var hasVisibleCtor = false
        val superCtorDesc = if (!isInterface) BytecodeSupport.resolveSuperCall(out.superName, lwjgl2, lwjgl3) else null

        src.methods
            ?.filter { it.name != "<clinit>" && ApiAnnotationSupport.isPublicOrProtectedApi(it.access) }
            ?.forEach { m ->
                if (m.name == "<init>") {
                    hasVisibleCtor = true
                    out.methods.add(
                        emitStubConstructor(
                            name,
                            out.superName,
                            m.access,
                            m.desc,
                            m.exceptions?.toTypedArray(),
                            superCtorDesc ?: "()V",
                        ),
                    )
                } else if ((m.access and Opcodes.ACC_ABSTRACT) != 0) {
                    out.methods.add(
                        MethodNode(
                            Opcodes.ASM9,
                            m.access and Opcodes.ACC_NATIVE.inv(),
                            m.name,
                            m.desc,
                            m.signature,
                            m.exceptions?.toTypedArray(),
                        ),
                    )
                } else {
                    out.methods.add(
                        DelegatingMethodEmitter.emitStub(
                            access = m.access,
                            owner = name,
                            name = m.name,
                            desc = m.desc,
                            exceptions = m.exceptions?.toTypedArray(),
                        ),
                    )
                }
            }

        if (!isInterface && !hasVisibleCtor) {
            val pkgCtor =
                src.methods
                    .orEmpty()
                    .filter { it.name == "<init>" && (it.access and Opcodes.ACC_PRIVATE) == 0 }
                    .minByOrNull { Type.getArgumentTypes(it.desc).size }
            if (pkgCtor != null) {
                out.methods.add(
                    emitStubConstructor(
                        owner = name,
                        superName = out.superName,
                        access = pkgCtor.access,
                        desc = pkgCtor.desc,
                        exceptions = pkgCtor.exceptions?.toTypedArray(),
                        superCtorDesc = superCtorDesc ?: "()V",
                    ),
                )
            }
        }

        ApiAnnotationSupport.stampClassAndPublicMembers(out, lwjgl2)
        val cw = typeResolver.frameComputingWriter()
        out.accept(cw)
        return cw.toByteArray()
    }

    private fun emitStubConstructor(
        owner: String,
        superName: String,
        access: Int,
        desc: String,
        exceptions: Array<String>?,
        superCtorDesc: String,
    ): MethodNode {
        val ctor = MethodNode(Opcodes.ASM9, access, "<init>", desc, null, exceptions)
        ctor.visitCode()
        ctor.visitVarInsn(Opcodes.ALOAD, 0)
        for (argType in Type.getArgumentTypes(superCtorDesc)) {
            BytecodeSupport.pushDefaultValue(ctor, argType)
        }
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, superName, "<init>", superCtorDesc, false)
        ctor.visitTypeInsn(Opcodes.NEW, "java/lang/UnsupportedOperationException")
        ctor.visitInsn(Opcodes.DUP)
        ctor.visitLdcInsn("LWJGLX stub: ${owner.replace('/', '.')}.<init>")
        ctor.visitMethodInsn(
            Opcodes.INVOKESPECIAL,
            "java/lang/UnsupportedOperationException",
            "<init>",
            "(Ljava/lang/String;)V",
            false,
        )
        ctor.visitInsn(Opcodes.ATHROW)
        ctor.visitMaxs(0, 0)
        ctor.visitEnd()
        return ctor
    }
}
