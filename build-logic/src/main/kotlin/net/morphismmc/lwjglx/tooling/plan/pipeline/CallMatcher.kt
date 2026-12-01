package net.morphismmc.lwjglx.tooling.plan.pipeline

import net.morphismmc.lwjglx.tooling.graph.TypeResolver
import net.morphismmc.lwjglx.tooling.plan.CallPlan
import net.morphismmc.lwjglx.tooling.plan.ConversionSpecificity
import net.morphismmc.lwjglx.tooling.plan.HandleKind
import net.morphismmc.lwjglx.tooling.plan.MethodRef
import net.morphismmc.lwjglx.tooling.plan.NioBuffer
import net.morphismmc.lwjglx.tooling.plan.ParamStep
import net.morphismmc.lwjglx.tooling.plan.PartialOrder
import net.morphismmc.lwjglx.tooling.plan.ReturnPlan
import net.morphismmc.lwjglx.tooling.plan.SlotSpec
import org.objectweb.asm.Type

/**
 * Immutable context shared by all [ParamRule] evaluations within a single `(source, targetMeta)` match.
 */
internal class MatchContext(
    val source: MethodRef,
    val sourceArgs: Array<Type>,
    val effectiveSourceCount: Int,
    val targetMeta: MethodMeta,
) {
    val targetParams: List<ParamMeta> get() = targetMeta.params

    fun hasSource(index: Int): Boolean = index < effectiveSourceCount

    fun hasTarget(index: Int): Boolean = index < targetParams.size

    fun sourceType(index: Int): Type = sourceArgs[index]

    fun targetParam(index: Int): ParamMeta = targetParams[index]

    fun isNullablePointer(param: ParamMeta): Boolean = param.nullable || targetMeta.name in ParamRules.NULLABLE_FALLBACK_METHODS

    /**
     * Returns the unique element type of all following typed NIO buffers from [fromIndex] onward,
     * or `null` if none exists or if multiple distinct buffer element types cause attribution ambiguity.
     */
    fun findUniqueFollowingTypedBuffer(fromIndex: Int): NioBuffer? {
        var found: NioBuffer? = null
        for (i in fromIndex until effectiveSourceCount) {
            val buf = NioBuffer.fromType(sourceArgs[i])?.takeIf { it.isTyped } ?: continue
            if (found != null && found != buf) return null
            found = buf
        }
        return found
    }
}

/**
 * Declarative parameter conversion rule evaluated uniformly by [CallMatcher]'s Pareto DP solver.
 * Cursor advancement is derived directly from the matched [ParamStep]'s `sourceIndices`/`targetIndices`.
 */
internal interface ParamRule {
    val consumesGlType: Boolean get() = false

    fun match(
        ctx: MatchContext,
        si: Int,
        ti: Int,
    ): ParamStep?
}

internal fun interface ReturnRule {
    fun match(
        sourceRet: Type,
        sourceArgs: Array<Type>,
        targetRet: Type,
        targetMeta: MethodMeta,
    ): ReturnPlan?
}

/**
 * Classifies LWJGL 2 native handle wrapper types (`GLSync`, `ALCdevice`, `ALCcontext`,
 * `PointerWrapper` subclasses) and validates compatibility against target [CType] metadata.
 */
internal class HandleClassifier(
    private val typeResolver: TypeResolver,
) {
    fun classifyUnwrap(internalName: String): HandleKind? =
        when {
            internalName == HandleKind.ALC_DEVICE.internalName -> HandleKind.ALC_DEVICE

            internalName == HandleKind.ALC_CONTEXT.internalName -> HandleKind.ALC_CONTEXT

            internalName == GL_SYNC ||
                internalName == HandleKind.POINTER_WRAPPER.internalName ||
                internalName == POINTER_WRAPPER_ABSTRACT ||
                typeResolver.isAssignableFrom(HandleKind.POINTER_WRAPPER.internalName, internalName) -> HandleKind.POINTER_WRAPPER

            else -> null
        }

    fun classifyWrap(internalName: String): HandleKind? =
        when (internalName) {
            GL_SYNC -> HandleKind.POINTER_WRAPPER
            HandleKind.ALC_DEVICE.internalName -> HandleKind.ALC_DEVICE
            HandleKind.ALC_CONTEXT.internalName -> HandleKind.ALC_CONTEXT
            else -> null
        }

    fun isCompatibleCType(
        wrapperInternalName: String,
        cType: CType?,
    ): Boolean {
        if (cType == null || cType.isEnum || cType.isBool) return false
        return when (wrapperInternalName) {
            GL_SYNC -> cType.baseType == "GLsync" || (cType.isPointer && cType.kind == CType.Kind.VOID)
            HandleKind.ALC_DEVICE.internalName -> cType.baseType == "ALCdevice" && cType.pointerDepth == 1
            HandleKind.ALC_CONTEXT.internalName -> cType.baseType == "ALCcontext" && cType.pointerDepth == 1
            else -> cType.isHandleType || cType.isPointer
        }
    }

    companion object {
        private const val GL_SYNC = "org/lwjgl/opengl/GLSync"
        private const val POINTER_WRAPPER_ABSTRACT = "org/lwjgl/PointerWrapperAbstract"
    }
}

/**
 * Pipeline Stage 3: evaluates signature guardrails, bilateral arity tight bounds, return rules,
 * and a memoized suffix Pareto DP solver over ordered [ParamRule]s to produce minimal [CallPlan]s.
 */
internal class CallMatcher(
    private val typeResolver: TypeResolver,
    private val handles: HandleClassifier = HandleClassifier(typeResolver),
    private val paramRules: List<ParamRule> = ParamRules.defaultRules(handles),
) {
    private val returnRules: List<ReturnRule> =
        listOf(
            ReturnRule { sRet, _, tRet, _ ->
                if (sRet == tRet) ReturnPlan.Direct else null
            },
            ReturnRule { sRet, _, tRet, _ ->
                if (sRet.sort == Type.OBJECT &&
                    tRet.sort == Type.OBJECT &&
                    typeResolver.isAssignableFrom(tRet.internalName, sRet.internalName)
                ) {
                    ReturnPlan.CovariantCast
                } else {
                    null
                }
            },
            ReturnRule { sRet, _, tRet, tMeta ->
                if (sRet.sort == Type.OBJECT && tRet == Type.LONG_TYPE) {
                    val kind = handles.classifyWrap(sRet.internalName)
                    if (kind != null && handles.isCompatibleCType(sRet.internalName, tMeta.returnCType)) {
                        ReturnPlan.WrapHandle(kind)
                    } else {
                        null
                    }
                } else {
                    null
                }
            },
            ReturnRule { sRet, sArgs, tRet, tMeta ->
                if (NioBuffer.fromType(sRet) == NioBuffer.BYTE &&
                    tRet == Type.LONG_TYPE &&
                    sArgs.isNotEmpty() &&
                    sArgs.last() == Type.LONG_TYPE &&
                    (tMeta.returnCType == null || tMeta.returnCType.isPointer)
                ) {
                    ReturnPlan.ByteBufferWithSize(resultSizeParamIndex = sArgs.lastIndex)
                } else {
                    null
                }
            },
        )

    fun matchAll(
        source: MethodRef,
        targetMeta: MethodMeta,
        targetIsInterface: Boolean,
    ): List<CallPlan> {
        if (source.isStatic != targetMeta.isStatic) return emptyList()

        val sourceArgs = source.argumentTypes
        val sourceRet = source.returnType
        val targetRet = targetMeta.returnType

        // Guardrail 1: forbid heap-array overloads unless the source itself passes an identical array type.
        for (targetParam in targetMeta.params) {
            val tArg = targetParam.type
            if (tArg.sort == Type.ARRAY && sourceArgs.none { it == tArg }) {
                return emptyList()
            }
        }

        val returnPlan =
            returnRules.firstNotNullOfOrNull { it.match(sourceRet, sourceArgs, targetRet, targetMeta) }
                ?: return emptyList()
        val effectiveSourceCount =
            if (returnPlan is ReturnPlan.ByteBufferWithSize) sourceArgs.size - 1 else sourceArgs.size

        // O(1) bilateral arity tight bound: m' <= n <= m' + b_typed + g
        // Every rule satisfies targetIndices.size >= sourceIndices.size; only ByteSizeAndAddress (+1 per typed buffer)
        // and GlType (+1 at most once when at least one typed buffer exists) increase target arity.
        val targetParamCount = targetMeta.params.size
        var typedBufferCount = 0
        for (i in 0 until effectiveSourceCount) {
            if (NioBuffer.fromType(sourceArgs[i])?.isTyped == true) {
                typedBufferCount++
            }
        }
        val maxGlTypeInsertions = if (typedBufferCount > 0) 1 else 0
        if (targetParamCount < effectiveSourceCount ||
            targetParamCount > effectiveSourceCount + typedBufferCount + maxGlTypeInsertions
        ) {
            return emptyList()
        }

        val ctx = MatchContext(source, sourceArgs, effectiveSourceCount, targetMeta)
        val solutions = solveParams(ctx)
        if (solutions.isEmpty()) return emptyList()

        return solutions.map { steps ->
            CallPlan(
                source = source,
                target = targetMeta.method,
                targetIsInterface = targetIsInterface,
                paramSteps = steps,
                returnPlan = returnPlan,
                specificity = ConversionSpecificity.of(steps, returnPlan),
            )
        }
    }

    private data class SuffixPlan(
        val steps: List<ParamStep>,
        val slots: List<SlotSpec>,
    )

    private fun solveParams(ctx: MatchContext): List<List<ParamStep>> {
        val nSrc = ctx.effectiveSourceCount
        val nTgt = ctx.targetParams.size
        val memo = HashMap<Long, List<SuffixPlan>>()

        fun solve(
            si: Int,
            ti: Int,
            glTypeUsed: Boolean,
        ): List<SuffixPlan> {
            if (si == nSrc && ti == nTgt) return listOf(SuffixPlan(emptyList(), emptyList()))
            if (si > nSrc || ti >= nTgt || (nTgt - ti) < (nSrc - si)) return emptyList()

            val key = stateKey(si, ti, glTypeUsed)
            memo[key]?.let { return it }

            val frontier = ArrayList<SuffixPlan>()
            for (rule in paramRules) {
                if (rule.consumesGlType && glTypeUsed) continue
                val step = rule.match(ctx, si, ti) ?: continue
                val nextSi = si + step.sourceIndices.size
                val nextTi = ti + step.targetIndices.size
                val restPlans = solve(nextSi, nextTi, glTypeUsed || rule.consumesGlType)
                for (rest in restPlans) {
                    val combined =
                        SuffixPlan(
                            steps = listOf(step) + rest.steps,
                            slots = step.slotSpecs + rest.slots,
                        )
                    offerSuffix(frontier, combined)
                }
            }

            memo[key] = frontier
            return frontier
        }

        return solve(0, 0, glTypeUsed = false).map { it.steps }
    }

    private fun offerSuffix(
        frontier: MutableList<SuffixPlan>,
        candidate: SuffixPlan,
    ) {
        val iter = frontier.iterator()
        while (iter.hasNext()) {
            when (compareSlotLists(iter.next().slots, candidate.slots)) {
                PartialOrder.STRICTLY_BETTER, PartialOrder.EQUIVALENT -> return
                PartialOrder.STRICTLY_WORSE -> iter.remove()
                PartialOrder.INCOMPARABLE -> Unit
            }
        }
        frontier += candidate
    }

    private fun compareSlotLists(
        a: List<SlotSpec>,
        b: List<SlotSpec>,
    ): PartialOrder {
        var aDominates = true
        var bDominates = true
        for (i in a.indices) {
            val sa = a[i]
            val sb = b[i]
            when {
                sa.rank < sb.rank -> {
                    bDominates = false
                }

                sa.rank > sb.rank -> {
                    aDominates = false
                }

                sa.incomparableTag != sb.incomparableTag -> {
                    aDominates = false
                    bDominates = false
                }
            }
            if (!aDominates && !bDominates) return PartialOrder.INCOMPARABLE
        }
        return when {
            aDominates && bDominates -> PartialOrder.EQUIVALENT
            aDominates -> PartialOrder.STRICTLY_BETTER
            else -> PartialOrder.STRICTLY_WORSE
        }
    }

    private fun stateKey(
        si: Int,
        ti: Int,
        glTypeUsed: Boolean,
    ): Long = (si.toLong() shl 33) or (ti.toLong() shl 1) or if (glTypeUsed) 1L else 0L
}
