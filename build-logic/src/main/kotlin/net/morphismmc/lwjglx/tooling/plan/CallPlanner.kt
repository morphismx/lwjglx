package net.morphismmc.lwjglx.tooling.plan

import net.morphismmc.lwjglx.tooling.graph.ClassGraph
import net.morphismmc.lwjglx.tooling.graph.TypeResolver
import net.morphismmc.lwjglx.tooling.plan.pipeline.CallGuardDetector
import net.morphismmc.lwjglx.tooling.plan.pipeline.CallMatcher
import net.morphismmc.lwjglx.tooling.plan.pipeline.CandidateProvenance
import net.morphismmc.lwjglx.tooling.plan.pipeline.CandidateResolver
import net.morphismmc.lwjglx.tooling.plan.pipeline.TargetMetadataReader

/**
 * Deterministic call planner resolving LWJGL 2 methods to LWJGL 3 targets via an explicit
 * 4-stage internal pipeline:
 * 1. [CandidateResolver] — provenance-ordered cross-class aliases, reverse suffix unfolding, and `n*` expansion
 * 2. [TargetMetadataReader] — class-level lazy `@NativeType`/`@Nullable`/LVT index and `n*` inheritance
 * 3. [CallMatcher] — signature guardrails, bilateral arity tight bounds, and Pareto suffix DP over `ParamRule`s
 * 4. [CallGuardDetector] — bytecode `BufferChecks` and client-array guard attachment
 *
 * Candidate disambiguation uses a slot-wise partial-order lattice ([ConversionSpecificity]) with
 * primary-class bottom-element (`⊥`) short-circuiting and decoupled provenance tie-breaking.
 */
class CallPlanner(
    lwjgl2: ClassGraph,
    lwjgl3: ClassGraph,
    typeResolver: TypeResolver = TypeResolver(lwjgl2, lwjgl3),
) {
    private val candidates = CandidateResolver(lwjgl3)
    private val metadata = TargetMetadataReader(lwjgl3)
    private val matcher = CallMatcher(typeResolver)
    private val guards = CallGuardDetector(lwjgl2)

    /**
     * Plans a single LWJGL 2 [source] method against [targetClass] (plus cross-class fallbacks).
     * Selects the unique Pareto-minimal [CallPlan] in the slot-wise specificity lattice; incomparable
     * trade-offs or unresolved provenance ties return [PlanOutcome.Ambiguous].
     */
    fun plan(
        source: MethodRef,
        targetClass: String = source.owner,
        stripVendor: Boolean = false,
        extraTargetClasses: List<String> = emptyList(),
    ): PlanOutcome {
        val frontier = ArrayList<PlannedCandidate>()

        for (candidate in candidates.resolve(source, targetClass, stripVendor, extraTargetClasses)) {
            val meta = metadata.read(candidate.target) ?: continue
            val plans = matcher.matchAll(source, meta, candidate.targetIsInterface)
            for (plan in plans) {
                // Bottom-element short-circuit: within the single primary targetClass (`classTier == 0`),
                // provenance `(0, isUnsafeN, nameRank)` is unique per method name and JVM forbids duplicate
                // `(name, desc)` in a class, so the first global lattice bottom `⊥` is strictly unique.
                if (candidate.provenance.classTier == 0 && plan.specificity.isBottom) {
                    return finalizePlan(plan)
                }
                offerFrontier(frontier, PlannedCandidate(plan, candidate.provenance))
            }
        }

        return disambiguate(source, frontier)
    }

    private fun offerFrontier(
        frontier: MutableList<PlannedCandidate>,
        candidate: PlannedCandidate,
    ) {
        val iter = frontier.iterator()
        while (iter.hasNext()) {
            when (
                iter
                    .next()
                    .plan.specificity
                    .comparePartial(candidate.plan.specificity)
            ) {
                PartialOrder.STRICTLY_BETTER -> return
                PartialOrder.STRICTLY_WORSE -> iter.remove()
                PartialOrder.EQUIVALENT, PartialOrder.INCOMPARABLE -> Unit
            }
        }
        frontier += candidate
    }

    private fun disambiguate(
        source: MethodRef,
        frontier: List<PlannedCandidate>,
    ): PlanOutcome {
        if (frontier.isEmpty()) {
            return PlanOutcome.Unplannable("No valid LWJGL 3 target found for $source")
        }
        if (frontier.size == 1) {
            return finalizePlan(frontier.single().plan)
        }

        // Cross-parameter or incomparable-target conflict fuse: if any minimal elements on the
        // Pareto frontier are not semantically equivalent, honestly report Ambiguous.
        val reference = frontier.first().plan.specificity
        if (frontier.any { !it.plan.specificity.isSemanticallyEquivalentTo(reference) }) {
            return PlanOutcome.Ambiguous(frontier.map { it.plan })
        }

        // Semantically equivalent candidates: tie-break by strict provenance order
        // `(classTier ASC, isUnsafeN ASC, nameRank ASC)`.
        val bestProvenance = frontier.minOf { it.provenance }
        val winners = frontier.filter { it.provenance == bestProvenance }
        return if (winners.size == 1) {
            finalizePlan(winners.single().plan)
        } else {
            PlanOutcome.Ambiguous(winners.map { it.plan })
        }
    }

    private fun finalizePlan(plan: CallPlan): PlanOutcome.Planned = PlanOutcome.Planned(plan.copy(guards = guards.detect(plan)))

    private data class PlannedCandidate(
        val plan: CallPlan,
        val provenance: CandidateProvenance,
    )
}
