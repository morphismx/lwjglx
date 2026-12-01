package net.morphismmc.lwjglx.tooling.verify

import net.morphismmc.lwjglx.tooling.LWJGL3TargetTask
import net.morphismmc.lwjglx.tooling.graph.EffectiveGraphBuilder
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import javax.inject.Inject

/**
 * Bytecode verification gate enforcing the Capability Honesty invariant on
 * `org.lwjgl.opengl.ContextCapabilities.<init>()V`.
 */
@CacheableTask
abstract class VerifyCapabilitiesTask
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

            val result = CapabilitiesVerifier.verify(effective)
            val out = reportFile.get().asFile
            out.parentFile.mkdirs()
            out.writeText(CapabilitiesVerifier.renderReport(result), Charsets.UTF_8)

            if (!result.passed) {
                throw GradleException(
                    "verifyCapabilities failed with ${result.violations.size} violation(s):\n" +
                        result.violations.joinToString("\n") { "  - $it" },
                )
            }

            logger.lifecycle(
                "Capabilities verified: {} flags ({} queried, {} always-false), {} REBIND pointers. Report: {}",
                result.totalFlags,
                result.driverQueriedFlags.size,
                result.alwaysFalseFlags.size,
                result.rebindPointersRead.size,
                out.path,
            )
        }
    }
