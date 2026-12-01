package net.morphismmc.lwjglx.tooling.task

import net.morphismmc.lwjglx.tooling.LWJGL2BaselineInputs
import net.morphismmc.lwjglx.tooling.LWJGL2BaselineTask
import net.morphismmc.lwjglx.tooling.LWJGLClassGraphs
import net.morphismmc.lwjglx.tooling.shim.ShimScaffolder
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.services.ServiceReference
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Nested
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.options.Option
import java.io.File

/**
 * On-demand developer scaffolding task (`./gradlew scaffoldShim --shim=<fqcn>`) delegating Java 8
 * skeleton rendering to [ShimScaffolder].
 */
@CacheableTask
abstract class ScaffoldShimTask :
    DefaultTask(),
    LWJGL2BaselineTask {
    @get:Nested
    abstract override val lwjgl2Baseline: LWJGL2BaselineInputs

    @get:Input
    @get:Optional
    @get:Option(option = "shim", description = "Fully-qualified LWJGL 2 class name to scaffold (e.g. org.lwjgl.opengl.Pbuffer)")
    abstract val shimClass: Property<String>

    @get:ServiceReference(LWJGLClassGraphs.SERVICE_NAME)
    abstract val classGraphs: Property<LWJGLClassGraphs>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun scaffold() {
        val fqcn =
            shimClass.orNull?.trim()?.takeIf { it.isNotEmpty() }
                ?: throw GradleException(
                    "Missing required option --shim=<fqcn>, e.g. ./gradlew scaffoldShim --shim=org.lwjgl.opengl.Pbuffer",
                )
        val internalName = fqcn.replace('.', '/')
        val node =
            classGraphs.get().lwjgl2.nodes[internalName]
                ?: throw GradleException("LWJGL 2 class not found in baseline: $fqcn")

        val source = ShimScaffolder.renderSkeleton(node)
        val outFile = File(outputDir.get().asFile, "$internalName.java")
        outFile.parentFile.mkdirs()
        outFile.writeText(source, Charsets.UTF_8)

        logger.lifecycle("Scaffolded shim skeleton for {} -> {}", fqcn, outFile.path)
    }
}
