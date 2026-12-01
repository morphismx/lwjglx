package net.morphismmc.lwjglx.tooling.verify

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/**
 * Static source gate verifying JSpecify/JetBrains annotation separation, `@NullMarked` package
 * coverage on owned modules (`:patch-tool`, `:api`, `:core`), and absence of `package-info.java`
 * under `org.lwjgl.*`.
 */
@CacheableTask
abstract class CheckAnnotationsTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val allJavaSources: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val nullMarkedSourceRoots: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val lwjglSourceRoots: ConfigurableFileCollection

    @get:Internal
    abstract val workspaceRootDir: DirectoryProperty

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    @TaskAction
    fun check() {
        val result =
            AnnotationPolicyChecker.check(
                allJavaFiles = allJavaSources.files,
                nullMarkedSourceRoots = nullMarkedSourceRoots.files,
                lwjglSourceRoots = lwjglSourceRoots.files,
                rootDir = workspaceRootDir.get().asFile,
            )

        val outFile = reportFile.get().asFile
        outFile.parentFile.mkdirs()
        outFile.writeText(AnnotationPolicyChecker.renderReport(result), Charsets.UTF_8)

        if (result.violations.isNotEmpty()) {
            throw GradleException(
                "checkAnnotations failed with ${result.violations.size} violation(s):\n" +
                    result.violations.joinToString("\n") { "  - $it" },
            )
        }

        logger.lifecycle(
            "Annotation policy check passed ({} files, {} @NullMarked packages). Report: {}",
            result.filesScanned,
            result.nullMarkedPackagesChecked,
            outFile.path,
        )
    }
}
