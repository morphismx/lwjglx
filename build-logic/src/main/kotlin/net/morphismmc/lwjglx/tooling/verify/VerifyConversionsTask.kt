package net.morphismmc.lwjglx.tooling.verify

import net.morphismmc.lwjglx.tooling.LWJGL3TargetTask
import net.morphismmc.lwjglx.tooling.LWJGLClassGraphs
import net.morphismmc.lwjglx.tooling.support.PlannedConversionsCodec
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.services.ServiceReference
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/**
 * Semantic verification gate cross-checking `planned-conversions.json` against live LWJGL 3
 * `@NativeType` metadata via [ConversionVerifier].
 */
@CacheableTask
abstract class VerifyConversionsTask :
    DefaultTask(),
    LWJGL3TargetTask {
    abstract override val lwjgl3ApiClasspath: ConfigurableFileCollection

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val plannedConversionsJson: RegularFileProperty

    @get:ServiceReference(LWJGLClassGraphs.SERVICE_NAME)
    abstract val classGraphs: Property<LWJGLClassGraphs>

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    @TaskAction
    fun verify() {
        val lwjgl3 = classGraphs.get().lwjgl3
        val report = PlannedConversionsCodec.decode(plannedConversionsJson.get().asFile.readText(Charsets.UTF_8))
        val result = ConversionVerifier.verify(report, lwjgl3)

        val outFile = reportFile.get().asFile
        outFile.parentFile.mkdirs()
        outFile.writeText(ConversionVerifier.renderReport(result), Charsets.UTF_8)

        if (result.errors.isNotEmpty()) {
            throw GradleException(
                "verifyConversions failed with ${result.errors.size} violation(s):\n" +
                    result.errors.take(50).joinToString("\n") { "  - $it" },
            )
        }

        logger.lifecycle(
            "Verified {} planned conversion(s) against LWJGL 3 @NativeType metadata. Report: {}",
            result.plannedVerified,
            outFile.path,
        )
    }
}
