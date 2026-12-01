package lwjglx

import net.morphismmc.lwjglx.tooling.LWJGL2BaselineTask
import net.morphismmc.lwjglx.tooling.LWJGL3TargetTask
import net.morphismmc.lwjglx.tooling.LWJGLClassGraphs
import net.morphismmc.lwjglx.tooling.task.ApiDiffReportTask
import net.morphismmc.lwjglx.tooling.task.ScaffoldShimTask
import net.morphismmc.lwjglx.tooling.verify.CheckSplitPackageTask
import org.gradle.accessors.dm.LibrariesForLibs

val libs = the<LibrariesForLibs>()

val lwjgl2Api =
    configurations.dependencyScope("lwjgl2Api") {
        description = "Declaration bucket for the primary LWJGL 2 baseline API jars."
    }
val lwjgl2Classpath =
    configurations.resolvable("lwjgl2ApiClasspath") {
        description =
            "Primary LWJGL 2 baseline API jars used for API analysis and fixture compilation; " +
            "resolvable only, never consumable and never leaked onto runtime classpaths."
        extendsFrom(lwjgl2Api.get())
    }

val lwjgl2SecondaryApi =
    configurations.dependencyScope("lwjgl2SecondaryApi") {
        description = "Declaration bucket for the secondary LWJGL 2 baseline API jars (2.9.1)."
    }
val lwjgl2SecondaryClasspath =
    configurations.resolvable("lwjgl2SecondaryApiClasspath") {
        description =
            "Secondary LWJGL 2 baseline API jars merged with the primary baseline for version " +
            "provenance tracking; resolvable only, never consumable."
        extendsFrom(lwjgl2SecondaryApi.get())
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
    add(lwjgl2SecondaryApi.name, libs.bundles.lwjgl2.secondary.api)
    add(lwjgl3Api.name, libs.bundles.lwjgl3.api)
}

val hostLwjglNativesClassifier: String =
    run {
        val os = System.getProperty("os.name").lowercase()
        val arch = System.getProperty("os.arch").lowercase()
        val isArm64 = arch.contains("aarch64") || arch.contains("arm64")
        when {
            os.contains("win") -> if (isArm64) "natives-windows-arm64" else "natives-windows"
            os.contains("mac") || os.contains("darwin") -> if (isArm64) "natives-macos-arm64" else "natives-macos"
            else -> if (isArm64) "natives-linux-arm64" else "natives-linux"
        }
    }

plugins.withId("java") {
    val lwjgl3Version = libs.versions.lwjgl3.get()
    dependencies {
        add("testRuntimeOnly", "org.lwjgl:lwjgl:$lwjgl3Version:$hostLwjglNativesClassifier")
        add("testRuntimeOnly", "org.lwjgl:lwjgl-opengl:$lwjgl3Version:$hostLwjglNativesClassifier")
        add("testRuntimeOnly", "org.lwjgl:lwjgl-openal:$lwjgl3Version:$hostLwjglNativesClassifier")
    }
}

gradle.sharedServices.registerIfAbsent(
    LWJGLClassGraphs.SERVICE_NAME,
    LWJGLClassGraphs::class,
) {
    parameters.lwjgl2Api.from(lwjgl2Classpath)
    parameters.lwjgl2SecondaryApi.from(lwjgl2SecondaryClasspath)
    parameters.lwjgl2PrimaryVersion.set(libs.versions.lwjgl2)
    parameters.lwjgl2SecondaryVersion.set(libs.versions.lwjgl2Secondary)
    parameters.lwjgl3Api.from(lwjgl3Classpath)
}

tasks.withType<LWJGL2BaselineTask>().configureEach {
    lwjgl2Baseline.primaryApiClasspath.from(lwjgl2Classpath)
    lwjgl2Baseline.secondaryApiClasspath.from(lwjgl2SecondaryClasspath)
    lwjgl2Baseline.primaryVersion.convention(libs.versions.lwjgl2)
    lwjgl2Baseline.secondaryVersion.convention(libs.versions.lwjgl2Secondary)
}

tasks.withType<LWJGL3TargetTask>().configureEach {
    lwjgl3ApiClasspath.from(lwjgl3Classpath)
}

if (project == rootProject) {
    tasks.register<ApiDiffReportTask>("apiDiffReport") {
        group = "reporting"
        description =
            "Generates Markdown and JSON API diff reports comparing LWJGL 2 and LWJGL 3 class graphs."
        packagePrefix.convention("org/lwjgl/")
        markdownReport.convention(layout.buildDirectory.file("reports/lwjglx/api-diff.md"))
        jsonReport.convention(layout.buildDirectory.file("reports/lwjglx/api-diff.json"))
    }

    val checkSplitPackage =
        tasks.register<CheckSplitPackageTask>("checkSplitPackage") {
            group = "verification"
            description =
                "Verifies that LWJGL 3 API jars are neither package-sealed nor digitally signed."
            reportFile.convention(layout.buildDirectory.file("reports/lwjglx/split-package.txt"))
        }

    tasks.register<ScaffoldShimTask>("scaffoldShim") {
        group = "lwjglx"
        description = "Scaffolds a hand-written LWJGL 2 shim Java skeleton via --shim=<fqcn>."
        outputDir.convention(layout.buildDirectory.dir("shim-skeletons"))
    }

    tasks.named("check") {
        dependsOn(checkSplitPackage)
    }
}
