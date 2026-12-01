package net.morphismmc.lwjglx.tooling.plan.pipeline

import net.morphismmc.lwjglx.tooling.graph.ClassGraph
import net.morphismmc.lwjglx.tooling.plan.CallGuard
import net.morphismmc.lwjglx.tooling.plan.CallPlan
import net.morphismmc.lwjglx.tooling.plan.MethodRef
import net.morphismmc.lwjglx.tooling.plan.NativeBuffer
import net.morphismmc.lwjglx.tooling.plan.NioBuffer
import net.morphismmc.lwjglx.tooling.plan.ParamStep
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import org.objectweb.asm.tree.AbstractInsnNode
import org.objectweb.asm.tree.IntInsnNode
import org.objectweb.asm.tree.LdcInsnNode
import org.objectweb.asm.tree.MethodInsnNode
import org.objectweb.asm.tree.MethodNode
import org.objectweb.asm.tree.VarInsnNode

/**
 * Pipeline Stage 4: inspects original LWJGL 2 bytecode and client-array rules to infer zero-cost
 * pre-call [CallGuard]s (`BufferBounds` and `KeepBufferRef`) for the winning [CallPlan].
 */
internal class CallGuardDetector(
    private val lwjgl2: ClassGraph,
) {
    fun detect(plan: CallPlan): List<CallGuard> = detect(plan.source, plan.source.argumentTypes, plan.paramSteps)

    fun detect(
        source: MethodRef,
        sourceArgs: Array<Type>,
        steps: List<ParamStep>,
    ): List<CallGuard> =
        buildList {
            // 1. KEEP_BUFFER_REF for client-side vertex array gl*Pointer methods.
            val clientSlot = CLIENT_ARRAY_SLOTS[source.name]
            if (clientSlot != null) {
                val bufIndex = sourceArgs.indexOfLast { NioBuffer.fromType(it) != null }
                if (bufIndex >= 0) {
                    add(CallGuard.KeepBufferRef(sourceParamIndex = bufIndex, slot = clientSlot))
                }
            }

            // 2. BUFFER_BOUNDS inferred from original LWJGL 2 BufferChecks.checkBuffer(buf, minCount) calls.
            val fullClass = lwjgl2.fullNode(source.owner) ?: lwjgl2.fullSecondaryNode(source.owner)
            val origMethod = fullClass?.methods?.firstOrNull { it.name == source.name && it.desc == source.desc }
            if (origMethod != null) {
                addAll(scanBufferBoundsGuards(origMethod, sourceArgs, steps))
            }
        }

    private fun scanBufferBoundsGuards(
        method: MethodNode,
        sourceArgs: Array<Type>,
        steps: List<ParamStep>,
    ): List<CallGuard.BufferBounds> {
        val insns = method.instructions ?: return emptyList()
        if (insns.size() == 0) return emptyList()

        val isStatic = (method.access and Opcodes.ACC_STATIC) != 0
        val slotToParam = HashMap<Int, Int>()
        var slot = if (isStatic) 0 else 1
        for (i in sourceArgs.indices) {
            slotToParam[slot] = i
            slot += sourceArgs[i].size
        }

        val nullableSourceIndices =
            buildSet {
                for (step in steps) {
                    if (step.nullable) {
                        addAll(step.sourceIndices)
                    }
                }
            }

        val found = LinkedHashMap<Int, CallGuard.BufferBounds>()
        for (i in 2 until insns.size()) {
            val call = insns[i] as? MethodInsnNode ?: continue
            if (call.owner != "org/lwjgl/BufferChecks" || call.name != "checkBuffer") continue
            val minCount = extractIntConst(insns[i - 1]) ?: continue
            if (minCount <= 0) continue
            val load = insns[i - 2] as? VarInsnNode ?: continue
            if (load.opcode != Opcodes.ALOAD) continue
            val paramIdx = slotToParam[load.`var`] ?: continue
            val buffer = NativeBuffer.fromType(sourceArgs[paramIdx]) ?: continue
            found.putIfAbsent(
                paramIdx,
                CallGuard.BufferBounds(
                    sourceParamIndex = paramIdx,
                    minCount = minCount,
                    nullable = paramIdx in nullableSourceIndices,
                    isPointerBuffer = buffer == NativeBuffer.PointerBuffer,
                ),
            )
        }
        return found.values.toList()
    }

    private fun extractIntConst(insn: AbstractInsnNode): Int? =
        when (insn.opcode) {
            Opcodes.ICONST_0 -> 0
            Opcodes.ICONST_1 -> 1
            Opcodes.ICONST_2 -> 2
            Opcodes.ICONST_3 -> 3
            Opcodes.ICONST_4 -> 4
            Opcodes.ICONST_5 -> 5
            Opcodes.BIPUSH, Opcodes.SIPUSH -> (insn as IntInsnNode).operand
            Opcodes.LDC -> (insn as LdcInsnNode).cst as? Int
            else -> null
        }

    companion object {
        private val CLIENT_ARRAY_SLOTS: Map<String, Int> =
            mapOf(
                "glVertexPointer" to 0,
                "glNormalPointer" to 1,
                "glColorPointer" to 2,
                "glSecondaryColorPointer" to 3,
                "glTexCoordPointer" to 4,
                "glFogCoordPointer" to 5,
                "glEdgeFlagPointer" to 6,
                "glIndexPointer" to 7,
                "glInterleavedArrays" to 8,
                "glVertexAttribPointer" to 9,
                "glVertexAttribIPointer" to 10,
                "glVertexAttribLPointer" to 11,
                "glVertexAttribPointerARB" to 9,
            )
    }
}
