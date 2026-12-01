package net.morphismmc.lwjglx.tooling.graph

import net.morphismmc.lwjglx.tooling.support.PatchToolCliRunner
import org.gradle.api.file.FileCollection
import org.gradle.process.ExecOperations
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

/** Effective runtime provenance bucket for a class in [EffectiveGraph]. */
enum class EffectiveClassBucket {
    PATCH,
    SHIM_MANUAL,
    SHIM_GENERATED,
    PASS,
}

/**
 * Combined effective runtime [ClassGraph] (`merged PATCH` > `finalized MANUAL SHIM` >
 * `generated SHIM` > `LWJGL 3 PASS`) with per-class bucket attribution for downstream
 * verification and diagnostic gates (`verifyCoverage`, `verifyStubs`, `verifyCapabilities`,
 * `problemsReport`, `scanUsage`).
 */
data class EffectiveGraph(
    val graph: ClassGraph,
    val patchedTargets: Set<String>,
    val finalizedShimClasses: Set<String>,
    val generatedShimClasses: Set<String>,
) {
    fun bucketOf(internalName: String): EffectiveClassBucket? {
        if (internalName !in graph.nodes) return null
        return when (internalName) {
            in patchedTargets -> EffectiveClassBucket.PATCH
            in finalizedShimClasses -> EffectiveClassBucket.SHIM_MANUAL
            in generatedShimClasses -> EffectiveClassBucket.SHIM_GENERATED
            else -> EffectiveClassBucket.PASS
        }
    }
}

/**
 * Builds an [EffectiveGraph] either purely from pre-merged directories/jars ([assemble]) or by
 * invoking `:patch-tool` CLI `merge` first ([mergeAndAssemble]).
 */
object EffectiveGraphBuilder {
    fun assemble(
        mergedPatchesDir: Path? = null,
        finalizedShimsDir: Path? = null,
        generatedShimsDir: Path? = null,
        lwjgl3Entries: Collection<Path>,
    ): EffectiveGraph {
        val patchedTargets = readClassNamesIfPresent(mergedPatchesDir)
        val finalizedShims = readClassNamesIfPresent(finalizedShimsDir)
        val generatedShims = readClassNamesIfPresent(generatedShimsDir) - finalizedShims

        // First-entry-wins order matching runtime classloading:
        // merged PATCH > finalized MANUAL SHIM > generated SHIM > LWJGL 3 PASS.
        val orderedEntries = ArrayList<Path>()
        mergedPatchesDir?.takeIf { Files.exists(it) }?.let(orderedEntries::add)
        finalizedShimsDir?.takeIf { Files.exists(it) }?.let(orderedEntries::add)
        generatedShimsDir?.takeIf { Files.exists(it) }?.let(orderedEntries::add)
        orderedEntries.addAll(lwjgl3Entries.filter { Files.exists(it) })

        return EffectiveGraph(
            graph = ClassGraph.read(orderedEntries),
            patchedTargets = patchedTargets,
            finalizedShimClasses = finalizedShims,
            generatedShimClasses = generatedShims,
        )
    }

    fun mergeAndAssemble(
        execOperations: ExecOperations,
        cliClasspath: FileCollection,
        tempDir: File,
        bakedPatchesDir: File,
        finalizedShimsDir: File?,
        generatedShimsDir: File?,
        lwjgl3Entries: List<File>,
        extraSuperPaths: List<File> = emptyList(),
    ): EffectiveGraph {
        val mergedDir = File(tempDir, "effective-merged-patches")
        mergedDir.deleteRecursively()
        mergedDir.mkdirs()

        val superPaths =
            buildList {
                finalizedShimsDir?.takeIf { it.exists() }?.let(::add)
                generatedShimsDir?.takeIf { it.exists() }?.let(::add)
                addAll(extraSuperPaths)
            }

        PatchToolCliRunner.merge(
            execOperations = execOperations,
            cliClasspath = cliClasspath,
            tempDir = tempDir,
            bakedDir = bakedPatchesDir,
            outputDir = mergedDir,
            inputs = lwjgl3Entries,
            supers = superPaths,
        )

        return assemble(
            mergedPatchesDir = mergedDir.toPath(),
            finalizedShimsDir = finalizedShimsDir?.toPath(),
            generatedShimsDir = generatedShimsDir?.toPath(),
            lwjgl3Entries = lwjgl3Entries.map { it.toPath() },
        )
    }

    private fun readClassNamesIfPresent(entry: Path?): Set<String> {
        if (entry == null || !Files.exists(entry)) return emptySet()
        return ClassGraph.read(listOf(entry)).nodes.keys
    }
}
