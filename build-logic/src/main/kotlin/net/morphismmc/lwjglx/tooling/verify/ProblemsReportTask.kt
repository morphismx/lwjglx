package net.morphismmc.lwjglx.tooling.verify

import net.morphismmc.lwjglx.tooling.LWJGL3TargetTask
import net.morphismmc.lwjglx.tooling.graph.EffectiveGraphBuilder
import net.morphismmc.lwjglx.tooling.support.PlannedConversionsCodec
import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import javax.inject.Inject

/**
 * Pure diagnostic report exporter (never fails the build) writing `build/reports/lwjglx/problems.md`.
 */
@CacheableTask
abstract class ProblemsReportTask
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

        @get:InputFile
        @get:PathSensitive(PathSensitivity.RELATIVE)
        abstract val plannedConversionsJson: RegularFileProperty

        @get:OutputFile
        abstract val reportFile: RegularFileProperty

        @TaskAction
        fun report() {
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
            val conversions = PlannedConversionsCodec.decode(plannedConversionsJson.get().asFile.readText(Charsets.UTF_8))
            val diag = ProblemsReporter.analyze(effective, conversions)

            val out = reportFile.get().asFile
            out.parentFile.mkdirs()
            out.writeText(ProblemsReporter.renderMarkdown(diag), Charsets.UTF_8)

            logger.lifecycle(
                "Diagnostic problems report written to {} (NO_TARGET={}, manual={}, unvendorable={}, alwaysFalseCaps={})",
                out.path,
                diag.noTargetEntries.size,
                diag.manualMethodBodies.size,
                diag.unvendorableClasses.size,
                diag.alwaysFalseCapabilities.size,
            )
        }
    }
