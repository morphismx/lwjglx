package net.morphismmc.lwjglx.tooling.verify

import net.morphismmc.lwjglx.tooling.generate.ApiAnnotationSupport
import net.morphismmc.lwjglx.tooling.graph.EffectiveGraph
import net.morphismmc.lwjglx.tooling.support.ConversionReport
import net.morphismmc.lwjglx.tooling.support.ConversionStatus
import java.util.TreeSet

data class ProblemsDiagnostic(
    val noTargetEntries: List<String>,
    val manualMethodBodies: List<String>,
    val unvendorableClasses: Set<String>,
    val alwaysFalseCapabilities: Set<String>,
)

/**
 * Pure Gradle-free diagnostic exporter for `problemsReport` (`build/reports/lwjglx/problems.md`),
 * summarizing `NO_TARGET`, `Manual Method Body`, `Classes with Unvendorable Bodies`, and
 * `Capability flags that always read false` without failing builds.
 */
object ProblemsReporter {
    fun analyze(
        effective: EffectiveGraph,
        conversions: ConversionReport,
    ): ProblemsDiagnostic {
        val noTarget =
            conversions.entries
                .filter { it.status == ConversionStatus.UNPLANNABLE || it.status == ConversionStatus.AMBIGUOUS }
                .map { e ->
                    val reason = e.reason?.let { " — $it" }.orEmpty()
                    "${e.sourceOwner}.${e.sourceName}${e.sourceDesc} [${e.status}]$reason"
                }.sorted()

        val manualMethods =
            conversions.entries
                .filter { it.status == ConversionStatus.MANUAL }
                .map { "${it.sourceOwner}.${it.sourceName}${it.sourceDesc}" }
                .sorted()

        val unvendorable =
            VerificationSupport
                .detectGeneratedStubClasses(effective)
                .filterTo(TreeSet()) { cls ->
                    val node = effective.graph.nodes[cls]
                    node != null && ApiAnnotationSupport.isPublicOrProtectedApi(node.access)
                }

        val capsAnalysis = CapabilitiesVerifier.verify(effective)

        return ProblemsDiagnostic(
            noTargetEntries = noTarget,
            manualMethodBodies = manualMethods,
            unvendorableClasses = unvendorable,
            alwaysFalseCapabilities = capsAnalysis.alwaysFalseFlags,
        )
    }

    fun renderMarkdown(diag: ProblemsDiagnostic): String =
        buildString {
            appendLine("# LWJGLX Diagnostic Problems Report")
            appendLine()
            appendLine("| Category | Count |")
            appendLine("| :--- | ---: |")
            appendLine("| `NO_TARGET` | ${diag.noTargetEntries.size} |")
            appendLine("| `Manual Method Body` | ${diag.manualMethodBodies.size} |")
            appendLine("| `Classes with Unvendorable Bodies` | ${diag.unvendorableClasses.size} |")
            appendLine("| `Capability flags that always read false` | ${diag.alwaysFalseCapabilities.size} |")
            appendLine()

            appendLine("## 1. NO_TARGET (${diag.noTargetEntries.size})")
            appendLine()
            if (diag.noTargetEntries.isEmpty()) {
                appendLine("_None._")
            } else {
                for (item in diag.noTargetEntries) appendLine("- `$item`")
            }
            appendLine()

            appendLine("## 2. Manual Method Body (${diag.manualMethodBodies.size})")
            appendLine()
            if (diag.manualMethodBodies.isEmpty()) {
                appendLine("_None._")
            } else {
                for (item in diag.manualMethodBodies) appendLine("- `$item`")
            }
            appendLine()

            appendLine("## 3. Classes with Unvendorable Bodies (${diag.unvendorableClasses.size})")
            appendLine()
            if (diag.unvendorableClasses.isEmpty()) {
                appendLine("_None._")
            } else {
                for (cls in diag.unvendorableClasses) appendLine("- `${cls.replace('/', '.')}`")
            }
            appendLine()

            appendLine("## 4. Capability flags that always read false (${diag.alwaysFalseCapabilities.size})")
            appendLine()
            if (diag.alwaysFalseCapabilities.isEmpty()) {
                appendLine("_None._")
            } else {
                for (flag in diag.alwaysFalseCapabilities) appendLine("- `$flag`")
            }
        }
}
