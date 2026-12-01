package net.morphismmc.lwjglx.tooling.shim

/**
 * Deterministic renderers for shim build artifacts (`manual-shims.index`, `ffi-descriptors.txt`,
 * and `native-calls.md`).
 */
object ShimReportRenderer {
    fun renderManualShimsIndex(manualClasses: Set<String>): String =
        buildString {
            appendLine("# Hand-written shim internal class names scanned from shim/src/main/java")
            for (name in manualClasses.sorted()) {
                appendLine(name)
            }
        }

    fun renderFfiDescriptors(ffiDescriptors: Map<String, Int>): String =
        buildString {
            appendLine("# cifId=jvmDescriptor")
            for ((desc, id) in ffiDescriptors) {
                appendLine("$id=$desc")
            }
        }

    fun renderNativeCallsReport(result: ShimGenerationResult): String =
        buildString {
            val stats = result.stats
            val rebindStats = result.rebindStats
            appendLine("# LWJGLX Shim Generation & Native Rebind Report")
            appendLine()
            appendLine("## Tier Summary")
            appendLine()
            appendLine("| Tier | Count |")
            appendLine("| :--- | ---: |")
            appendLine("| `MANUAL` | ${stats.manualCount} |")
            appendLine("| `FORWARD` | ${stats.forwardCount} |")
            appendLine("| `VENDOR` | ${stats.vendorCount} |")
            appendLine("| `REBIND` | ${stats.rebindCount} |")
            appendLine("| `CAPABILITIES` | ${if (stats.capabilitiesEmitted) 1 else 0} |")
            appendLine("| `STUB` | ${stats.stubCount} |")
            appendLine()
            appendLine("## REBIND Native Dispatch Breakdown")
            appendLine()
            appendLine("| Dispatch Strategy | Methods |")
            appendLine("| :--- | ---: |")
            appendLine("| Direct `JNI.call*` | ${rebindStats.directJni} |")
            appendLine("| Widened (`B`/`Z` -> `I`) `JNI.call*` | ${rebindStats.widenedJni} |")
            appendLine("| `MapBuffer` (`JNI.call*P` + `GLNativeDispatch.mapped`) | ${rebindStats.mapBuffer} |")
            appendLine("| `GetPointerv` (`GLNativeDispatch.getPointerv`) | ${rebindStats.getPointerv} |")
            appendLine("| Static-indexed `libffi` (`GLNativeDispatch.ffi`) | ${rebindStats.libffi} |")
            appendLine("| **Total** | **${rebindStats.totalNatives}** |")
            appendLine()
            if (result.ffiDescriptors.isNotEmpty()) {
                appendLine("## Static `libffi` Descriptor Table (`/lwjglx/ffi-descriptors.txt`)")
                appendLine()
                appendLine("| `cifId` | JVM Descriptor |")
                appendLine("| ---: | :--- |")
                for ((desc, id) in result.ffiDescriptors) {
                    appendLine("| $id | `$desc` |")
                }
                appendLine()
            }
            if (result.eliminatedRebind.isNotEmpty()) {
                appendLine("## Eliminated REBIND Candidates (Downgraded to `STUB`)")
                appendLine()
                for ((cls, reason) in result.eliminatedRebind) {
                    appendLine("- `${cls.replace('/', '.')}`: $reason")
                }
            }
        }
}
