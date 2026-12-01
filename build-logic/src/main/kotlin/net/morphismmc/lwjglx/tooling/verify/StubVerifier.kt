package net.morphismmc.lwjglx.tooling.verify

import net.morphismmc.lwjglx.tooling.generate.ApiAnnotationSupport
import net.morphismmc.lwjglx.tooling.graph.ClassGraph
import net.morphismmc.lwjglx.tooling.graph.EffectiveClassBucket
import net.morphismmc.lwjglx.tooling.graph.EffectiveGraph
import net.morphismmc.lwjglx.tooling.graph.MemberSig
import net.morphismmc.lwjglx.tooling.support.BytecodeSupport
import java.util.TreeMap
import java.util.TreeSet

data class StubVerificationResult(
    val actualStubs: Set<String>,
    val stubsByClass: Map<String, List<String>>,
    val bucketByClass: Map<String, EffectiveClassBucket>,
    val unexpectedStubs: Set<String>,
    val staleKnownStubs: Set<String>,
) {
    val passed: Boolean get() = unexpectedStubs.isEmpty() && staleKnownStubs.isEmpty()
}

/**
 * Pure Gradle-free anti-regression gate scanning [EffectiveGraph] for every throws-only public/protected
 * method and asserting strict set equality against `scope/known-stubs.txt`.
 */
object StubVerifier {
    fun verify(
        effective: EffectiveGraph,
        knownStubs: Set<String>,
        lwjgl3Baseline: ClassGraph? = null,
    ): StubVerificationResult {
        val actualStubs = TreeSet<String>()
        val stubsByClass = TreeMap<String, MutableList<String>>()
        val bucketByClass = TreeMap<String, EffectiveClassBucket>()

        val graph = effective.graph
        val candidates =
            graph.nodes.keys
                .filter { it.startsWith(BytecodeSupport.ORG_LWJGL_PREFIX) }
                .sorted()

        for (cls in candidates) {
            val bucket = effective.bucketOf(cls) ?: continue
            if (!VerificationSupport.isOwnedRuntimeBucket(bucket)) continue
            val node = graph.nodes[cls] ?: continue
            if (!ApiAnnotationSupport.isPublicOrProtectedApi(node.access)) continue
            val full = graph.fullNode(cls) ?: continue
            val upstreamThrowsOnly =
                if (bucket == EffectiveClassBucket.PATCH && lwjgl3Baseline != null) {
                    lwjgl3Baseline
                        .fullNode(cls)
                        ?.methods
                        .orEmpty()
                        .filter { VerificationSupport.isThrowsOnlyMethod(it) }
                        .mapTo(HashSet()) { MemberSig(it.name, it.desc) }
                } else {
                    emptySet()
                }

            for (m in full.methods.orEmpty()) {
                if (m.name == "<clinit>") continue
                if (!VerificationSupport.isApiMember(full.access, m.access)) continue
                if (MemberSig(m.name, m.desc) in upstreamThrowsOnly) continue
                if (VerificationSupport.isThrowsOnlyMethod(m)) {
                    val sig = "${m.name}${m.desc}"
                    actualStubs += "$cls.$sig"
                    stubsByClass.getOrPut(cls) { ArrayList() } += sig
                    bucketByClass[cls] = bucket
                }
            }
        }

        val sortedByClass = stubsByClass.mapValues { it.value.sorted() }
        val unexpectedStubs = TreeSet(actualStubs - knownStubs)
        val staleKnownStubs = TreeSet(knownStubs - actualStubs)

        return StubVerificationResult(
            actualStubs = actualStubs,
            stubsByClass = sortedByClass,
            bucketByClass = bucketByClass,
            unexpectedStubs = unexpectedStubs,
            staleKnownStubs = staleKnownStubs,
        )
    }

    fun renderMarkdown(result: StubVerificationResult): String =
        buildString {
            appendLine("# LWJGLX Throws-Only Stub Inventory")
            appendLine()
            appendLine("- Total throws-only API methods: **${result.actualStubs.size}** across **${result.stubsByClass.size}** classes")
            appendLine("- Unexpected stubs: **${result.unexpectedStubs.size}**")
            appendLine("- Stale `scope/known-stubs.txt` entries: **${result.staleKnownStubs.size}**")
            appendLine()
            if (result.unexpectedStubs.isNotEmpty()) {
                appendLine("## Unexpected Stubs")
                appendLine()
                for (s in result.unexpectedStubs) appendLine("- `$s`")
                appendLine()
            }
            if (result.staleKnownStubs.isNotEmpty()) {
                appendLine("## Stale Known-Stub Entries")
                appendLine()
                for (s in result.staleKnownStubs) appendLine("- `$s`")
                appendLine()
            }
            appendLine("## Stubs by Class")
            appendLine()
            appendLine("| Class | Bucket | Throws-Only Methods |")
            appendLine("| :--- | :--- | ---: |")
            for ((cls, methods) in result.stubsByClass) {
                val bucket = result.bucketByClass[cls]?.name ?: "UNKNOWN"
                appendLine("| `${cls.replace('/', '.')}` | `$bucket` | ${methods.size} |")
            }
        }
}
