package net.morphismmc.lwjglx.tooling.task

import net.morphismmc.lwjglx.tooling.LWJGL2BaselineInputs
import net.morphismmc.lwjglx.tooling.LWJGL2BaselineTask
import net.morphismmc.lwjglx.tooling.LWJGL3TargetTask
import net.morphismmc.lwjglx.tooling.LWJGLClassGraphs
import net.morphismmc.lwjglx.tooling.diff.ApiDiffReportRenderers
import net.morphismmc.lwjglx.tooling.diff.ClassGraphDiffer
import net.morphismmc.lwjglx.tooling.support.BytecodeSupport
import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.services.ServiceReference
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Nested
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction

/**
 * Generates Markdown and JSON API diff reports comparing the LWJGL 2 and LWJGL 3 class graphs.
 */
@CacheableTask
abstract class ApiDiffReportTask :
    DefaultTask(),
    LWJGL2BaselineTask,
    LWJGL3TargetTask {
    @get:Nested
    abstract override val lwjgl2Baseline: LWJGL2BaselineInputs

    abstract override val lwjgl3ApiClasspath: ConfigurableFileCollection

    @get:Input
    abstract val packagePrefix: Property<String>

    @get:ServiceReference(LWJGLClassGraphs.SERVICE_NAME)
    abstract val classGraphs: Property<LWJGLClassGraphs>

    @get:OutputFile
    abstract val markdownReport: RegularFileProperty

    @get:OutputFile
    abstract val jsonReport: RegularFileProperty

    @TaskAction
    fun generate() {
        val graphs = classGraphs.get()
        val prefix = packagePrefix.get()
        val report =
            if (prefix == BytecodeSupport.ORG_LWJGL_PREFIX) {
                graphs.lwjglDiff
            } else {
                ClassGraphDiffer.diff(
                    baseline = graphs.lwjgl2,
                    target = graphs.lwjgl3,
                    packagePrefix = prefix,
                )
            }

        val mdFile = markdownReport.get().asFile
        mdFile.parentFile.mkdirs()
        mdFile.writeText(ApiDiffReportRenderers.renderMarkdown(report), Charsets.UTF_8)

        val jsonFile = jsonReport.get().asFile
        jsonFile.parentFile.mkdirs()
        jsonFile.writeText(ApiDiffReportRenderers.renderJson(report), Charsets.UTF_8)

        val s = report.summary
        logger.lifecycle(
            "LWJGL API diff ({}): {} removed, {} changed, {} unchanged classes " +
                "(LWJGL 3 added: {}). Reports: {}, {}",
            report.packagePrefix,
            s.removedClassCount,
            s.changedClassCount,
            s.unchangedClassCount,
            s.addedClassCount,
            mdFile.path,
            jsonFile.path,
        )
    }
}
