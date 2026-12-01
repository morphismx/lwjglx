package net.morphismmc.lwjglx.tooling.verify

import net.morphismmc.lwjglx.tooling.LWJGL3TargetTask
import net.morphismmc.lwjglx.tooling.LWJGLClassGraphs
import net.morphismmc.lwjglx.tooling.graph.EffectiveGraphBuilder
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.services.ServiceReference
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.UntrackedTask
import org.gradle.process.ExecOperations
import java.io.File
import javax.inject.Inject

/**
 * On-demand external mod JAR usage scanner (`./gradlew scanUsage -Pjars="a.jar;b.jar"`).
 */
@UntrackedTask(because = "Reads external JAR files from -Pjars outside tracked task inputs")
abstract class ScanUsageTask
    @Inject
    constructor(
        private val execOperations: ExecOperations,
    ) : DefaultTask(),
        LWJGL3TargetTask {
        abstract override val lwjgl3ApiClasspath: ConfigurableFileCollection

        @get:Classpath
        abstract val patchToolCliClasspath: ConfigurableFileCollection

        @get:InputDirectory
        @get:PathSensitive(PathSensitivity.RELATIVE)
        abstract val bakedPatchesDir: DirectoryProperty

        @get:InputDirectory
        @get:PathSensitive(PathSensitivity.RELATIVE)
        abstract val finalizedShimsDir: DirectoryProperty

        @get:InputDirectory
        @get:PathSensitive(PathSensitivity.RELATIVE)
        abstract val generatedShimsDir: DirectoryProperty

        @get:Input
        @get:Optional
        abstract val jarPathsProperty: Property<String>

        @get:ServiceReference(LWJGLClassGraphs.SERVICE_NAME)
        abstract val classGraphs: Property<LWJGLClassGraphs>

        @get:OutputFile
        abstract val reportFile: RegularFileProperty

        @TaskAction
        fun scan() {
            val raw = jarPathsProperty.orNull?.trim().orEmpty()
            if (raw.isEmpty()) {
                throw GradleException("Missing -Pjars=\"path1.jar;path2.jar\" argument for scanUsage")
            }
            val files =
                raw
                    .split(';', ',')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .map { File(it) }
            val missing = files.filterNot { it.isFile }
            if (missing.isNotEmpty()) {
                throw GradleException("scanUsage jar(s) not found: ${missing.joinToString(", ") { it.path }}")
            }

            val effective =
                EffectiveGraphBuilder.mergeAndAssemble(
                    execOperations = execOperations,
                    cliClasspath = patchToolCliClasspath,
                    tempDir = temporaryDir,
                    bakedPatchesDir = bakedPatchesDir.get().asFile,
                    finalizedShimsDir = finalizedShimsDir.get().asFile,
                    generatedShimsDir = generatedShimsDir.get().asFile,
                    lwjgl3Entries = lwjgl3ApiClasspath.files.sortedBy { it.name },
                )

            val graphs = classGraphs.get()
            val result = UsageScanner.scan(files, effective, graphs.lwjgl3, graphs.lwjgl2)
            val out = reportFile.get().asFile
            out.parentFile.mkdirs()
            out.writeText(UsageScanner.renderMarkdown(result), Charsets.UTF_8)

            logger.lifecycle(
                "Scanned {} jar(s) ({} classes): SUPPORTED={}, STUB={}, GAP={}. Report: {}",
                result.jarsScanned.size,
                result.classesScanned,
                result.countByStatus(UsageStatus.SUPPORTED),
                result.countByStatus(UsageStatus.STUB),
                result.countByStatus(UsageStatus.GAP),
                out.path,
            )
        }
    }
