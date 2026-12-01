package net.morphismmc.lwjglx.tooling.task

import net.morphismmc.lwjglx.tooling.LWJGL2BaselineInputs
import net.morphismmc.lwjglx.tooling.LWJGL2BaselineTask
import net.morphismmc.lwjglx.tooling.LWJGL3TargetTask
import net.morphismmc.lwjglx.tooling.LWJGLClassGraphs
import net.morphismmc.lwjglx.tooling.patch.PatchGenerator
import net.morphismmc.lwjglx.tooling.patch.PatchIndex
import net.morphismmc.lwjglx.tooling.support.BytecodeSupport
import net.morphismmc.lwjglx.tooling.support.PlannedConversionsCodec
import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.services.ServiceReference
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Nested
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.objectweb.asm.ClassReader
import org.objectweb.asm.Opcodes
import org.objectweb.asm.tree.ClassNode

/**
 * Thin Gradle wrapper around [PatchGenerator] producing Java 8 (`V1_8`) `__LWJGLXGen_<Target>.class`
 * patch classes, `raw-patches.index`, and `planned-conversions.json`.
 */
@CacheableTask
abstract class GeneratePatchesTask :
    DefaultTask(),
    LWJGL2BaselineTask,
    LWJGL3TargetTask {
    @get:Nested
    abstract override val lwjgl2Baseline: LWJGL2BaselineInputs

    abstract override val lwjgl3ApiClasspath: ConfigurableFileCollection

    /** Compiled hand-written `@Patch` `.class` files from `:patch:compileJava`. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val manualPatchClassesDir: ConfigurableFileCollection

    @get:ServiceReference(LWJGLClassGraphs.SERVICE_NAME)
    abstract val classGraphs: Property<LWJGLClassGraphs>

    @get:OutputDirectory
    abstract val generatedPatchesDir: DirectoryProperty

    @get:OutputFile
    abstract val rawPatchesIndex: RegularFileProperty

    @get:OutputFile
    abstract val plannedConversionsReport: RegularFileProperty

    @TaskAction
    fun generate() {
        val graphs = classGraphs.get()
        val outDir = generatedPatchesDir.get().asFile
        outDir.deleteRecursively()
        outDir.mkdirs()

        val manualNodes =
            BytecodeSupport.collectClassFiles(manualPatchClassesDir.files).map { file ->
                ClassNode(Opcodes.ASM9).also { node ->
                    ClassReader(file.readBytes()).accept(node, ClassReader.SKIP_CODE or ClassReader.SKIP_DEBUG)
                }
            }

        val generator =
            PatchGenerator(
                lwjgl2 = graphs.lwjgl2,
                lwjgl3 = graphs.lwjgl3,
                typeResolver = graphs.typeResolver,
                diffReport = graphs.lwjglDiff,
            )
        val result = generator.generate(manualNodes)

        for ((className, bytes) in result.generatedClasses) {
            BytecodeSupport.writeClassFile(outDir, className, bytes)
        }

        val indexFile = rawPatchesIndex.get().asFile
        indexFile.parentFile.mkdirs()
        indexFile.writeText(PatchIndex.renderRawIndex(result.rawIndexEntries), Charsets.UTF_8)

        val reportFile = plannedConversionsReport.get().asFile
        reportFile.parentFile.mkdirs()
        reportFile.writeText(PlannedConversionsCodec.encode(result.conversionReport), Charsets.UTF_8)

        val s = result.stats
        logger.lifecycle(
            "Generated {} patch class(es) for {} targets: planned={}, stubbed={}, manual={}, fields={}. Index: {}",
            s.generatedClasses,
            s.targetCount,
            s.plannedMethods,
            s.stubbedMethods,
            s.manualCoveredMethods,
            s.injectedFields,
            indexFile.path,
        )
    }
}
