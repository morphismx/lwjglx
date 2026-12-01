package net.morphismmc.lwjglx.tooling.task

import net.morphismmc.lwjglx.tooling.LWJGL2BaselineInputs
import net.morphismmc.lwjglx.tooling.LWJGL2BaselineTask
import net.morphismmc.lwjglx.tooling.LWJGLClassGraphs
import net.morphismmc.lwjglx.tooling.shim.ShimFinalizer
import net.morphismmc.lwjglx.tooling.support.BytecodeSupport
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.services.ServiceReference
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Nested
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/**
 * Thin Gradle wrapper around [ShimFinalizer] validating reverse API consistency and stamping
 * `@LWJGL2Api` provenance onto hand-written `:shim` classes into `shim/build/classes/shims/`.
 */
@CacheableTask
abstract class FinalizeShimsTask :
    DefaultTask(),
    LWJGL2BaselineTask {
    @get:Nested
    abstract override val lwjgl2Baseline: LWJGL2BaselineInputs

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val compiledClassesDir: ConfigurableFileCollection

    @get:ServiceReference(LWJGLClassGraphs.SERVICE_NAME)
    abstract val classGraphs: Property<LWJGLClassGraphs>

    @get:OutputDirectory
    abstract val finalizedShimsDir: DirectoryProperty

    @TaskAction
    fun finalizeShims() {
        val outDir = finalizedShimsDir.get().asFile
        outDir.deleteRecursively()
        outDir.mkdirs()

        val rawClasses = BytecodeSupport.collectClassFiles(compiledClassesDir.files).map { it.readBytes() }
        val result = ShimFinalizer.finalizeShims(rawClasses, classGraphs.get().lwjgl2)

        for ((name, bytes) in result.finalizedClasses) {
            BytecodeSupport.writeClassFile(outDir, name, bytes)
        }

        if (result.errors.isNotEmpty()) {
            throw GradleException(
                "finalizeShims failed with ${result.errors.size} violation(s):\n" +
                    result.errors.joinToString("\n") { "  - $it" },
            )
        }

        logger.lifecycle(
            "Finalized {} public shim class(es) and {} internal support class(es) into {}",
            result.publicCount,
            result.internalCount,
            outDir.path,
        )
    }
}
