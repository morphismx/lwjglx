package net.morphismmc.lwjglx.tooling.shim

import net.morphismmc.lwjglx.tooling.generate.ApiAnnotationSupport
import net.morphismmc.lwjglx.tooling.generate.DelegatingMethodEmitter
import net.morphismmc.lwjglx.tooling.graph.ClassGraph
import net.morphismmc.lwjglx.tooling.graph.TypeResolver
import net.morphismmc.lwjglx.tooling.plan.CallPlanner
import net.morphismmc.lwjglx.tooling.plan.MethodRef
import net.morphismmc.lwjglx.tooling.plan.PlanOutcome
import net.morphismmc.lwjglx.tooling.support.BytecodeSupport
import org.objectweb.asm.Opcodes
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.FieldNode
import org.objectweb.asm.tree.MethodNode

/**
 * Tier 2 `FORWARD` shim emitter: synthesizes Java 8 (`V1_8`) forwarding classes for removed
 * LWJGL 2 classes whose API moved into core or renamed LWJGL 3 classes.
 */
object ForwardShimEmitter {
    fun emit(
        srcName: String,
        targetName: String,
        lwjgl2: ClassGraph,
        planner: CallPlanner,
        typeResolver: TypeResolver,
    ): ByteArray {
        val srcNode = checkNotNull(lwjgl2.nodes[srcName])
        val out = ClassNode(Opcodes.ASM9)
        out.version = Opcodes.V1_8
        out.access = srcNode.access
        out.name = srcName
        out.superName = srcNode.superName ?: BytecodeSupport.JAVA_LANG_OBJECT
        out.interfaces = ArrayList(srcNode.interfaces.orEmpty())

        // Copy all visible compile-time ConstantValue fields.
        srcNode.fields
            ?.filter { ApiAnnotationSupport.isPublicOrProtectedApi(it.access) && it.value != null }
            ?.sortedWith(compareBy({ it.name }, { it.desc }))
            ?.forEach { f ->
                out.fields.add(FieldNode(Opcodes.ASM9, f.access, f.name, f.desc, f.signature, f.value))
            }

        // Emit private no-arg constructor matching LWJGL 2 utility classes.
        val privateInit = MethodNode(Opcodes.ASM9, Opcodes.ACC_PRIVATE, "<init>", "()V", null, null)
        privateInit.visitCode()
        privateInit.visitVarInsn(Opcodes.ALOAD, 0)
        privateInit.visitMethodInsn(Opcodes.INVOKESPECIAL, out.superName, "<init>", "()V", false)
        privateInit.visitInsn(Opcodes.RETURN)
        privateInit.visitMaxs(0, 0)
        privateInit.visitEnd()
        out.methods.add(privateInit)

        // Emit all public/protected methods planned against `targetName`.
        srcNode.methods
            ?.filter { it.name != "<init>" && it.name != "<clinit>" && ApiAnnotationSupport.isPublicOrProtectedApi(it.access) }
            ?.sortedWith(compareBy({ it.name }, { it.desc }))
            ?.forEach { m ->
                val isStatic = (m.access and Opcodes.ACC_STATIC) != 0
                val outcome =
                    planner.plan(
                        source = MethodRef(srcName, m.name, m.desc, isStatic),
                        targetClass = targetName,
                        stripVendor = true,
                    )
                val emitted =
                    when (outcome) {
                        is PlanOutcome.Planned -> {
                            DelegatingMethodEmitter.emit(
                                access = m.access,
                                plan = outcome.plan,
                                exceptions = m.exceptions?.toTypedArray(),
                            )
                        }

                        else -> {
                            DelegatingMethodEmitter.emitStub(
                                access = m.access,
                                owner = srcName,
                                name = m.name,
                                desc = m.desc,
                                exceptions = m.exceptions?.toTypedArray(),
                            )
                        }
                    }
                out.methods.add(emitted)
            }

        ApiAnnotationSupport.stampClassAndPublicMembers(out, lwjgl2)
        val cw = typeResolver.frameComputingWriter()
        out.accept(cw)
        return cw.toByteArray()
    }
}
