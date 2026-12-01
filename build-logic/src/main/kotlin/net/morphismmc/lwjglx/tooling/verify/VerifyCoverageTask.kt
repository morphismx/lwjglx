package net.morphismmc.lwjglx.tooling.verify

import net.morphismmc.lwjglx.tooling.LWJGL2BaselineInputs
import net.morphismmc.lwjglx.tooling.LWJGL2BaselineTask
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
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Nested
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import javax.inject.Inject

/**
 * Full-graph L6 verification gate assembling [net.morphismmc.lwjglx.tooling.graph.EffectiveGraph]
 * via `:patch-tool` CLI `merge` and asserting 100% LWJGL 2 API coverage, bytecode linkability,
 * exact `scope/known-gaps.txt` parity, and `scope/reflective-members.txt` contracts.
 */
@CacheableTask
abstract class VerifyCoverageTask
    @Inject
    constructor(
        private val execOperations: ExecOperations,
    ) : DefaultTask(),
        LWJGL2BaselineTask,
        LWJGL3TargetTask {
        @get:Nested
        abstract override val lwjgl2Baseline: LWJGL2BaselineInputs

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
        abstract val knownGapsFile: RegularFileProperty

        @get:InputFile
        @get:PathSensitive(PathSensitivity.RELATIVE)
        abstract val reflectiveMembersFile: RegularFileProperty

        @get:ServiceReference(LWJGLClassGraphs.SERVICE_NAME)
        abstract val classGraphs: Property<LWJGLClassGraphs>

        @get:OutputFile
        abstract val reportFile: RegularFileProperty

        @TaskAction
        fun verify() {
            val graphs = classGraphs.get()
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

            val knownGaps = VerificationSupport.parseScopeEntries(knownGapsFile.get().asFile)
            val reflectiveEntries = VerificationSupport.parseScopeEntries(reflectiveMembersFile.get().asFile)
            val result = CoverageVerifier.verify(graphs.lwjgl2, effective, knownGaps, reflectiveEntries)

            val out = reportFile.get().asFile
            out.parentFile.mkdirs()
            out.writeText(CoverageVerifier.renderReport(result), Charsets.UTF_8)

            if (!result.passed) {
                throw GradleException(
                    "verifyCoverage failed: unexpectedGaps=${result.unexpectedGaps.size}, " +
                        "staleKnownGaps=${result.staleKnownGaps.size}, " +
                        "reflectiveErrors=${result.reflectiveErrors.size}. See ${out.path}",
                )
            }

            logger.lifecycle(
                "Coverage verified: {} API classes, {} owned runtime classes, {} known gap(s), {} reflective contract(s). Report: {}",
                result.apiClassesChecked,
                result.ownedClassesLinked,
                result.actualGaps.size,
                result.reflectiveChecked,
                out.path,
            )
        }
    }
