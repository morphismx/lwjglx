package net.morphismmc.lwjglx.tooling

import net.morphismmc.lwjglx.tooling.diff.ApiDiffReport
import net.morphismmc.lwjglx.tooling.diff.ClassGraphDiffer
import net.morphismmc.lwjglx.tooling.graph.ClassGraph
import net.morphismmc.lwjglx.tooling.graph.LabeledBaseline
import net.morphismmc.lwjglx.tooling.graph.TypeResolver
import net.morphismmc.lwjglx.tooling.support.BytecodeSupport
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.provider.Property
import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters

/**
 * Shared classpath graphs for the dual-version LWJGL 2 baseline (`2.9.4-nightly ∪ 2.9.1`) and
 * LWJGL 3 target configurations. Each [ClassGraph] is built lazily on first access so jar reading
 * only occurs when a task consumes a graph.
 */
abstract class LWJGLClassGraphs : BuildService<LWJGLClassGraphs.Params> {
    interface Params : BuildServiceParameters {
        val lwjgl2Api: ConfigurableFileCollection
        val lwjgl2SecondaryApi: ConfigurableFileCollection
        val lwjgl2PrimaryVersion: Property<String>
        val lwjgl2SecondaryVersion: Property<String>
        val lwjgl3Api: ConfigurableFileCollection
    }

    val lwjgl2: ClassGraph by lazy {
        val primaryFiles = parameters.lwjgl2Api.files.map { it.toPath() }
        val secondaryFiles = parameters.lwjgl2SecondaryApi.files.map { it.toPath() }
        val baselines = ArrayList<LabeledBaseline>(2)
        baselines += LabeledBaseline(parameters.lwjgl2PrimaryVersion.get(), primaryFiles)
        if (secondaryFiles.isNotEmpty()) {
            baselines += LabeledBaseline(parameters.lwjgl2SecondaryVersion.get(), secondaryFiles)
        }
        ClassGraph.readMerged(baselines)
    }

    val lwjgl3: ClassGraph by lazy {
        ClassGraph.read(parameters.lwjgl3Api.files.map { it.toPath() })
    }

    val typeResolver: TypeResolver by lazy {
        TypeResolver(lwjgl2, lwjgl3)
    }

    val lwjglDiff: ApiDiffReport by lazy {
        ClassGraphDiffer.diff(lwjgl2, lwjgl3, BytecodeSupport.ORG_LWJGL_PREFIX)
    }

    companion object {
        const val SERVICE_NAME = "lwjglClassGraphs"
    }
}
