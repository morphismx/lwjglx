import net.morphismmc.lwjglx.tooling.task.GenerateConstantsSourceTask

plugins {
    id("lwjglx.java-library")
    id("lwjglx.tooling")
}

val generateConstantsSource =
    tasks.register<GenerateConstantsSourceTask>("generateConstantsSource") {
        group = "lwjglx"
        description = "Generates read-only LWJGL 2 lookup constant sources under net.morphismmc.lwjglx.generated.*."
        outputDir.convention(layout.buildDirectory.dir("generated/sources/lwjgl2-constants"))
    }

sourceSets.named("main") {
    java.srcDir(generateConstantsSource.flatMap { it.outputDir })
}

dependencies {
    api(projects.api)
    compileOnly(libs.bundles.lwjgl3.api)
    testImplementation(libs.bundles.lwjgl3.api)
}
