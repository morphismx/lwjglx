package net.morphismmc.lwjglx.tooling.verify

import net.morphismmc.lwjglx.tooling.LWJGL3TargetTask
import net.morphismmc.lwjglx.tooling.LWJGLClassGraphs
import net.morphismmc.lwjglx.tooling.patch.PatchIndex
import net.morphismmc.lwjglx.tooling.patch.PatchVerifier
import net.morphismmc.lwjglx.tooling.support.BytecodeSupport
import net.morphismmc.lwjglx.tooling.support.PatchToolCliRunner
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.services.ServiceReference
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import java.io.File
import java.util.TreeMap
import javax.inject.Inject

/**
 * Thin Gradle verification gate running [PatchVerifier] (Rules 1–6) and `:patch-tool` CLI
 * `verify-ctors` prior to `:patch:bakePatches`.
 */
@CacheableTask
abstract class VerifyPatchesTask
    @Inject
    constructor(
        private val execOperations: ExecOperations,
    ) : DefaultTask(),
        LWJGL3TargetTask {
        abstract override val lwjgl3ApiClasspath: ConfigurableFileCollection

        @get:Classpath
        abstract val patchToolCliClasspath: ConfigurableFileCollection

        @get:InputFiles
        @get:PathSensitive(PathSensitivity.RELATIVE)
        abstract val manualPatchClassesDir: ConfigurableFileCollection

        @get:InputFiles
        @get:PathSensitive(PathSensitivity.RELATIVE)
        abstract val generatedPatchesDir: ConfigurableFileCollection

        @get:InputFile
        @get:PathSensitive(PathSensitivity.RELATIVE)
        abstract val rawPatchesIndex: RegularFileProperty

        @get:ServiceReference(LWJGLClassGraphs.SERVICE_NAME)
        abstract val classGraphs: Property<LWJGLClassGraphs>

        @get:OutputFile
        abstract val reportFile: RegularFileProperty

        @TaskAction
        fun verify() {
            val lwjgl3 = classGraphs.get().lwjgl3
            val rawEntries = PatchIndex.parseRawIndex(rawPatchesIndex.get().asFile.readText(Charsets.UTF_8))

            val classFilesByName = TreeMap<String, File>()
            classFilesByName.putAll(BytecodeSupport.collectClassFilesByInternalName(manualPatchClassesDir.files))
            classFilesByName.putAll(BytecodeSupport.collectClassFilesByInternalName(generatedPatchesDir.files))

            val patchBytes = classFilesByName.mapValues { it.value.readBytes() }
            val result = PatchVerifier.verify(rawEntries, patchBytes, lwjgl3)

            val cliErrors = ArrayList<String>()
            val indexedFiles = result.indexedPatchClassNames.sorted().mapNotNull { classFilesByName[it] }
            val ctorCheck =
                PatchToolCliRunner.verifyCtors(
                    execOperations = execOperations,
                    cliClasspath = patchToolCliClasspath,
                    tempDir = temporaryDir,
                    patchFiles = indexedFiles,
                )
            if (!ctorCheck.succeeded) {
                cliErrors += "PatchToolCli verify-ctors failed (exit=${ctorCheck.exitCode}):\n${ctorCheck.stderr}"
            }

            val allErrors = result.errors + cliErrors
            val out = reportFile.get().asFile
            out.parentFile.mkdirs()
            out.writeText(PatchVerifier.renderReport(result, cliErrors), Charsets.UTF_8)

            if (allErrors.isNotEmpty()) {
                throw GradleException(
                    "verifyPatches failed with ${allErrors.size} violation(s):\n" +
                        allErrors.take(50).joinToString("\n") { "  - $it" },
                )
            }

            logger.lifecycle(
                "Verified {} patch class(es) across {} target(s). Report: {}",
                result.patchClassesVerified,
                result.targetsVerified,
                out.path,
            )
        }
    }
