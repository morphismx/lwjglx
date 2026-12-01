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
 * Anti-regression verification gate scanning [net.morphismmc.lwjglx.tooling.graph.EffectiveGraph]
 * for every throws-only public/protected API method and asserting exact parity with
 * `scope/known-stubs.txt`.
 */
@CacheableTask
abstract class VerifyStubsTask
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
        abstract val knownStubsFile: RegularFileProperty

        @get:ServiceReference(LWJGLClassGraphs.SERVICE_NAME)
        abstract val classGraphs: Property<LWJGLClassGraphs>

        @get:OutputFile
        abstract val reportFile: RegularFileProperty

        @TaskAction
        fun verify() {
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

            val knownStubs = VerificationSupport.parseScopeEntries(knownStubsFile.get().asFile)
            val result = StubVerifier.verify(effective, knownStubs, classGraphs.get().lwjgl3)

            val out = reportFile.get().asFile
            out.parentFile.mkdirs()
            out.writeText(StubVerifier.renderMarkdown(result), Charsets.UTF_8)

            if (!result.passed) {
                throw GradleException(
                    "verifyStubs failed: unexpectedStubs=${result.unexpectedStubs.size}, " +
                        "staleKnownStubs=${result.staleKnownStubs.size}. See ${out.path}",
                )
            }

            logger.lifecycle(
                "Verified {} throws-only stub method(s) across {} class(es). Report: {}",
                result.actualStubs.size,
                result.stubsByClass.size,
                out.path,
            )
        }
    }
