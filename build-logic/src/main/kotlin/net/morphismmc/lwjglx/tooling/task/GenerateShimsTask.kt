package net.morphismmc.lwjglx.tooling.task

import net.morphismmc.lwjglx.tooling.LWJGL2BaselineInputs
import net.morphismmc.lwjglx.tooling.LWJGL2BaselineTask
import net.morphismmc.lwjglx.tooling.LWJGL3TargetTask
import net.morphismmc.lwjglx.tooling.LWJGLClassGraphs
import net.morphismmc.lwjglx.tooling.shim.ShimGenerator
import net.morphismmc.lwjglx.tooling.shim.ShimReportRenderer
import net.morphismmc.lwjglx.tooling.support.BytecodeSupport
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
import java.io.File
import java.util.TreeSet

/**
 * Thin Gradle wrapper around [ShimGenerator] producing Java 8 (`V1_8`) `.class` files for removed
 * LWJGL 2 classes (`FORWARD`/`VENDOR`/`REBIND`/`CAPABILITIES`/`STUB`), `manual-shims.index`,
 * `/lwjglx/ffi-descriptors.txt`, and `native-calls.md`.
 */
@CacheableTask
abstract class GenerateShimsTask :
    DefaultTask(),
    LWJGL2BaselineTask,
    LWJGL3TargetTask {
    @get:Nested
    abstract override val lwjgl2Baseline: LWJGL2BaselineInputs

    abstract override val lwjgl3ApiClasspath: ConfigurableFileCollection

    /** Hand-written `.java` source paths under `shim/src/main/java` (never compiled classes!). */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val manualSourceFiles: ConfigurableFileCollection

    @get:ServiceReference(LWJGLClassGraphs.SERVICE_NAME)
    abstract val classGraphs: Property<LWJGLClassGraphs>

    @get:OutputDirectory
    abstract val generatedShimsDir: DirectoryProperty

    @get:OutputFile
    abstract val manualShimsIndex: RegularFileProperty

    @get:OutputFile
    abstract val nativeCallsReport: RegularFileProperty

    @TaskAction
    fun generate() {
        val graphs = classGraphs.get()
        val outDir = generatedShimsDir.get().asFile
        outDir.deleteRecursively()
        outDir.mkdirs()

        val manualTopLevel = discoverManualTopLevelClasses()
        val generator = ShimGenerator(graphs.lwjgl2, graphs.lwjgl3, graphs.typeResolver)
        val result = generator.generate(manualTopLevel)

        for ((className, bytes) in result.generatedClasses) {
            BytecodeSupport.writeClassFile(outDir, className, bytes)
        }

        val indexFile = manualShimsIndex.get().asFile
        indexFile.parentFile.mkdirs()
        indexFile.writeText(ShimReportRenderer.renderManualShimsIndex(result.manualClasses), Charsets.UTF_8)

        val ffiFile = File(outDir, "lwjglx/ffi-descriptors.txt")
        ffiFile.parentFile.mkdirs()
        ffiFile.writeText(ShimReportRenderer.renderFfiDescriptors(result.ffiDescriptors), Charsets.UTF_8)

        val reportFile = nativeCallsReport.get().asFile
        reportFile.parentFile.mkdirs()
        reportFile.writeText(ShimReportRenderer.renderNativeCallsReport(result), Charsets.UTF_8)

        val s = result.stats
        val r = result.rebindStats
        logger.lifecycle(
            "Generated shims: MANUAL={}, FORWARD={}, VENDOR={}, REBIND={} (JNI={}, widened={}, mapBuf={}, getPtrv={}, ffi={}), CAPABILITIES={}, STUB={}",
            s.manualCount,
            s.forwardCount,
            s.vendorCount,
            s.rebindCount,
            r.directJni,
            r.widenedJni,
            r.mapBuffer,
            r.getPointerv,
            r.libffi,
            if (s.capabilitiesEmitted) 1 else 0,
            s.stubCount,
        )
    }

    private fun discoverManualTopLevelClasses(): Set<String> {
        val out = TreeSet<String>()
        for (file in manualSourceFiles.files) {
            if (!file.isFile || !file.name.endsWith(".java")) continue
            val norm = file.invariantSeparatorsPath
            val idx = norm.indexOf("/${BytecodeSupport.ORG_LWJGL_PREFIX}")
            if (idx >= 0) {
                val internal = norm.substring(idx + 1).removeSuffix(".java")
                if (!internal.endsWith("/package-info")) {
                    out += internal
                }
            }
        }
        return out
    }
}
