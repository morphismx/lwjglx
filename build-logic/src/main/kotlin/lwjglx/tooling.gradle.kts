package lwjglx

import net.morphismmc.lwjglx.tooling.LWJGLClassGraphs
import net.morphismmc.lwjglx.tooling.task.ApiDiffReportTask
import org.gradle.accessors.dm.LibrariesForLibs

val libs = the<LibrariesForLibs>()

val lwjgl2Api =
    configurations.dependencyScope("lwjgl2Api") {
        description = "Declaration bucket for the LWJGL 2 baseline API jars."
    }
val lwjgl2Classpath =
    configurations.resolvable("lwjgl2ApiClasspath") {
        description =
            "LWJGL 2 baseline API jars used for API analysis and fixture compilation; " +
            "resolvable only, never consumable and never leaked onto runtime classpaths."
        extendsFrom(lwjgl2Api.get())
    }

val lwjgl3Api =
    configurations.dependencyScope("lwjgl3Api") {
        description = "Declaration bucket for the LWJGL 3 target API jars."
    }
val lwjgl3Classpath =
    configurations.resolvable("lwjgl3ApiClasspath") {
        description =
            "LWJGL 3 target API jars used for API analysis; " +
            "resolvable only, never consumable."
        extendsFrom(lwjgl3Api.get())
    }

dependencies {
    add(lwjgl2Api.name, libs.bundles.lwjgl2.api)
    add(lwjgl3Api.name, libs.bundles.lwjgl3.api)
}

gradle.sharedServices.registerIfAbsent(
    LWJGLClassGraphs.SERVICE_NAME,
    LWJGLClassGraphs::class,
) {
    parameters.lwjgl2Api.from(lwjgl2Classpath)
    parameters.lwjgl3Api.from(lwjgl3Classpath)
}

tasks.register<ApiDiffReportTask>("apiDiffReport") {
    group = "reporting"
    description =
        "Generates Markdown and JSON API diff reports comparing LWJGL 2 and LWJGL 3 class graphs."
    lwjgl2ApiClasspath.from(lwjgl2Classpath)
    lwjgl3ApiClasspath.from(lwjgl3Classpath)
    packagePrefix.convention("org/lwjgl/")
    markdownReport.convention(layout.buildDirectory.file("reports/lwjglx/api-diff.md"))
    jsonReport.convention(layout.buildDirectory.file("reports/lwjglx/api-diff.json"))
}
