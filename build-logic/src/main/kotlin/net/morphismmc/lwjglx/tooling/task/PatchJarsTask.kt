package net.morphismmc.lwjglx.tooling.task

import net.morphismmc.lwjglx.tooling.LWJGL3TargetTask
import net.morphismmc.lwjglx.tooling.support.PatchToolCliRunner
import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import javax.inject.Inject

/**
 * Optional offline jar pre-patching task (`./gradlew patchJars`) invoking `:patch-tool` `cli`
 * via [PatchToolCliRunner.patchJars] to produce deterministic, Multi-Release-aware
 * `build/patched/lwjglx-patched-*.jar` artifacts.
 */
@CacheableTask
abstract class PatchJarsTask
    @Inject
    constructor(
        private val execOperations: ExecOperations,
    ) : DefaultTask(),
        LWJGL3TargetTask {
        @get:InputDirectory
        @get:PathSensitive(PathSensitivity.RELATIVE)
        abstract val bakedPatchesDir: DirectoryProperty

        abstract override val lwjgl3ApiClasspath: ConfigurableFileCollection

        @get:Classpath
        abstract val patchToolCliClasspath: ConfigurableFileCollection

        @get:InputFiles
        @get:PathSensitive(PathSensitivity.RELATIVE)
        abstract val superLookupClasspath: ConfigurableFileCollection

        @get:InputFile
        @get:Optional
        @get:PathSensitive(PathSensitivity.NONE)
        abstract val noticeFile: RegularFileProperty

        @get:OutputDirectory
        abstract val outputDir: DirectoryProperty

        @TaskAction
        fun patchJars() {
            val out = outputDir.get().asFile
            out.deleteRecursively()
            out.mkdirs()

            PatchToolCliRunner.patchJars(
                execOperations = execOperations,
                cliClasspath = patchToolCliClasspath,
                tempDir = temporaryDir,
                bakedDir = bakedPatchesDir.get().asFile,
                outputDir = out,
                inputJars = lwjgl3ApiClasspath.files.toList(),
                superPaths = superLookupClasspath.files.toList(),
                noticeFile = noticeFile.orNull?.asFile,
            )

            val produced = out.listFiles { f -> f.isFile && f.name.endsWith(".jar") }?.size ?: 0
            logger.lifecycle("Produced {} offline patched LWJGL 3 jar(s) in {}", produced, out.path)
        }
    }
