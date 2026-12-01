package net.morphismmc.lwjglx.tooling.shim

import net.morphismmc.lwjglx.tooling.graph.ClassGraph
import net.morphismmc.lwjglx.tooling.graph.TypeResolver
import net.morphismmc.lwjglx.tooling.plan.CallPlanner
import net.morphismmc.lwjglx.tooling.support.BytecodeSupport
import net.morphismmc.lwjglx.tooling.support.LWJGLMigrationRegistry
import java.util.TreeMap
import java.util.TreeSet

data class ShimGenerationStats(
    val manualCount: Int,
    val forwardCount: Int,
    val vendorCount: Int,
    val rebindCount: Int,
    val capabilitiesEmitted: Boolean,
    val stubCount: Int,
)

data class ShimGenerationResult(
    val generatedClasses: Map<String, ByteArray>,
    val manualClasses: Set<String>,
    val ffiDescriptors: Map<String, Int>,
    val stats: ShimGenerationStats,
    val rebindStats: RebindEngine.RebindStats,
    val eliminatedRebind: Map<String, String>,
)

/**
 * Pure Gradle-free 6-tier Shim generator orchestrator delegating to [ForwardShimEmitter],
 * [RebindEngine], [VendorClosure], [CapabilitiesEmitter], and [StubEmitter].
 */
class ShimGenerator(
    private val lwjgl2: ClassGraph,
    private val lwjgl3: ClassGraph,
    private val typeResolver: TypeResolver = TypeResolver(lwjgl2, lwjgl3),
) {
    private val planner = CallPlanner(lwjgl2, lwjgl3, typeResolver)

    fun generate(manualTopLevelClasses: Set<String> = emptySet()): ShimGenerationResult {
        // Step 1: Expand MANUAL classes to include nested classes under any manual top-level class.
        val manualClasses = TreeSet<String>()
        for (name in lwjgl2.nodes.keys) {
            if (!name.startsWith(BytecodeSupport.ORG_LWJGL_PREFIX)) continue
            val topLevel = name.substringBefore('$')
            if (topLevel in manualTopLevelClasses) {
                manualClasses += name
            }
        }
        manualClasses += manualTopLevelClasses

        val removedAll =
            lwjgl2.nodes.keys
                .filter { it.startsWith(BytecodeSupport.ORG_LWJGL_PREFIX) && it !in lwjgl3.nodes }
                .sorted()

        // Step 2: Identify FORWARD classes (Tier 2).
        val forwardClasses =
            LWJGLMigrationRegistry.FORWARD_TARGETS.filterKeys {
                it in lwjgl2.nodes && it !in lwjgl3.nodes && it !in manualClasses
            }

        // Step 3: Index LWJGL 3 JNI methods (excluding 'N' / CLong).
        val jniIndex = RebindEngine.buildJniIndex(lwjgl3)

        // Step 4: Identify & converge REBIND classes (Tier 4) before VENDOR closure.
        val rebindAnalysis =
            RebindEngine.analyzeCandidates(
                removedAll = removedAll,
                manualClasses = manualClasses,
                forwardClasses = forwardClasses.keys,
                lwjgl2 = lwjgl2,
                lwjgl3 = lwjgl3,
                jniIndex = jniIndex,
            )
        val rebindClasses = rebindAnalysis.survivingClasses

        // Step 5: Tier 3 VENDOR analysis (pure JVMS linkage safety, public-rooted).
        val vendorClasses =
            VendorClosure.computeClosure(
                removedAll = removedAll,
                manualClasses = manualClasses,
                forwardClasses = forwardClasses.keys,
                rebindClasses = rebindClasses.keys,
                lwjgl2 = lwjgl2,
                lwjgl3 = lwjgl3,
                typeResolver = typeResolver,
            )

        val generatedClasses = TreeMap<String, ByteArray>()

        // Step 6: Emit FORWARD classes.
        for ((srcName, targetName) in forwardClasses) {
            generatedClasses[srcName] = ForwardShimEmitter.emit(srcName, targetName, lwjgl2, planner, typeResolver)
        }

        // Step 7: Emit VENDOR classes.
        for (name in vendorClasses) {
            generatedClasses[name] = VendorClosure.emitClass(name, lwjgl2, typeResolver)
        }

        // Step 8: Emit REBIND classes and collect FFI descriptors + required ContextCapabilities pointers.
        val ffiDescriptors = LinkedHashMap<String, Int>()
        val rebindStats = RebindEngine.RebindStats()
        val rebindPtrsByClass = LinkedHashMap<String, Set<String>>()
        for ((name, plan) in rebindClasses) {
            generatedClasses[name] =
                RebindEngine.emitClass(name, plan, lwjgl2, typeResolver, ffiDescriptors, rebindStats)
            rebindPtrsByClass[name] = plan.requiredCapFields
        }

        // Step 9: Compute STUB closure (Tier 6) so ContextCapabilities knows exactly which extensions are STUB.
        val coveredSoFar = HashSet<String>()
        coveredSoFar += manualClasses
        coveredSoFar += forwardClasses.keys
        coveredSoFar += vendorClasses
        coveredSoFar += rebindClasses.keys
        coveredSoFar += RebindEngine.CONTEXT_CAPABILITIES

        val manualSignatureTypes = VendorClosure.collectManualSignatureTypes(manualClasses, lwjgl2)
        val stubClasses = StubEmitter.computeClosure(removedAll, coveredSoFar, lwjgl2, lwjgl3, manualSignatureTypes)

        // Step 10: Emit Tier 5 `ContextCapabilities` (unless MANUAL).
        val capEmitted =
            if (RebindEngine.CONTEXT_CAPABILITIES !in manualClasses &&
                RebindEngine.CONTEXT_CAPABILITIES in lwjgl2.nodes
            ) {
                generatedClasses[RebindEngine.CONTEXT_CAPABILITIES] =
                    CapabilitiesEmitter.emit(
                        lwjgl2 = lwjgl2,
                        lwjgl3 = lwjgl3,
                        typeResolver = typeResolver,
                        manualClasses = manualClasses,
                        forwardClasses = forwardClasses.keys,
                        vendorClasses = vendorClasses,
                        rebindPtrsByClass = rebindPtrsByClass,
                        stubClasses = stubClasses,
                    )
                true
            } else {
                false
            }

        // Step 11: Emit Tier 6 STUB classes (reusing the shared `typeResolver`).
        for (name in stubClasses) {
            generatedClasses[name] = StubEmitter.emitClass(name, lwjgl2, lwjgl3, typeResolver)
        }

        return ShimGenerationResult(
            generatedClasses = generatedClasses,
            manualClasses = manualClasses,
            ffiDescriptors = ffiDescriptors,
            stats =
                ShimGenerationStats(
                    manualCount = manualClasses.size,
                    forwardCount = forwardClasses.size,
                    vendorCount = vendorClasses.size,
                    rebindCount = rebindClasses.size,
                    capabilitiesEmitted = capEmitted,
                    stubCount = stubClasses.size,
                ),
            rebindStats = rebindStats,
            eliminatedRebind = rebindAnalysis.eliminatedReasons,
        )
    }
}
