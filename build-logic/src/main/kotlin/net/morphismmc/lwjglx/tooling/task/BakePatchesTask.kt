package net.morphismmc.lwjglx.tooling.task

import net.morphismmc.lwjglx.tooling.LWJGL2BaselineInputs
import net.morphismmc.lwjglx.tooling.LWJGL2BaselineTask
import net.morphismmc.lwjglx.tooling.LWJGLClassGraphs
import net.morphismmc.lwjglx.tooling.generate.ApiAnnotationSupport
import net.morphismmc.lwjglx.tooling.patch.PatchIndex
import net.morphismmc.lwjglx.tooling.support.BytecodeSupport
import net.morphismmc.lwjglx.tooling.support.PatchToolCliRunner
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.services.ServiceReference
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Nested
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import java.io.File
import java.util.TreeMap
import javax.inject.Inject

/**
 * 1:1 pre-baking task invoking `:patch-tool` `cli` SourceSet via [PatchToolCliRunner.bake]
 * to produce `lwjglx/patches/` + `lwjglx/patch.index` with `@LWJGL2Api` provenance.
 */
@CacheableTask
abstract class BakePatchesTask
    @Inject
    constructor(
        private val execOperations: ExecOperations,
    ) : DefaultTask(),
        LWJGL2BaselineTask {
        @get:Nested
        abstract override val lwjgl2Baseline: LWJGL2BaselineInputs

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

        @get:OutputDirectory
        abstract val bakedPatchesDir: DirectoryProperty

        @TaskAction
        fun bake() {
            val outDir = bakedPatchesDir.get().asFile
            outDir.deleteRecursively()
            outDir.mkdirs()

            val lwjgl2 = classGraphs.get().lwjgl2
            val rawEntries = PatchIndex.parseRawIndex(rawPatchesIndex.get().asFile.readText(Charsets.UTF_8))

            val classFilesByName = TreeMap<String, File>()
            classFilesByName.putAll(BytecodeSupport.collectClassFilesByInternalName(manualPatchClassesDir.files))
            classFilesByName.putAll(BytecodeSupport.collectClassFilesByInternalName(generatedPatchesDir.files))

            val specFile = File(temporaryDir, "bake-patches.spec")
            specFile.parentFile.mkdirs()
            specFile.writeText(PatchIndex.renderBakeSpec(rawEntries, classFilesByName, lwjgl2), Charsets.UTF_8)

            PatchToolCliRunner.bake(
                execOperations = execOperations,
                cliClasspath = patchToolCliClasspath,
                specFile = specFile,
                outputDir = outDir,
                apiAnnotationDesc = ApiAnnotationSupport.LWJGL2_API_DESC,
            )

            val indexFile = File(outDir, "lwjglx/patch.index")
            if (!indexFile.isFile) {
                throw GradleException("PatchToolCli bake did not produce ${indexFile.path}")
            }

            logger.lifecycle(
                "Baked {} 1:1 canonical patch(es) into {} (index: {})",
                rawEntries.size,
                outDir.path,
                indexFile.path,
            )
        }
    }
