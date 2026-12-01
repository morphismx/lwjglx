import net.morphismmc.lwjglx.tooling.task.FinalizeShimsTask
import net.morphismmc.lwjglx.tooling.task.GenerateShimsTask

plugins {
    id("lwjglx.java-library")
    id("lwjglx.tooling")
}

lwjglx {
    nullaway = false
}

val generateShims =
    tasks.register<GenerateShimsTask>("generateShims") {
        group = "lwjglx"
        description = "Generates V1_8 ASM shims (FORWARD/VENDOR/REBIND/CAPABILITIES/STUB) and manual-shims.index."
        manualSourceFiles.from(
            layout.projectDirectory
                .dir("src/main/java")
                .asFileTree
                .matching { include("**/*.java") },
        )
        generatedShimsDir.convention(layout.buildDirectory.dir("generated/shims"))
        manualShimsIndex.convention(layout.buildDirectory.file("lwjglx/manual-shims.index"))
        nativeCallsReport.convention(layout.buildDirectory.file("reports/lwjglx/native-calls.md"))
    }

val generatedShimsJar =
    tasks.register<Jar>("generatedShimsJar") {
        group = "lwjglx"
        description = "Packages generated ASM shim classes for downstream compilation."
        archiveClassifier = "generated-shims"
        from(generateShims.flatMap { it.generatedShimsDir })
    }

val finalizeShims =
    tasks.register<FinalizeShimsTask>("finalizeShims") {
        group = "verification"
        description = "Validates reverse API consistency of manual shims and stamps @LWJGL2Api provenance."
        compiledClassesDir.from(tasks.compileJava.map { it.destinationDirectory })
        finalizedShimsDir.convention(layout.buildDirectory.dir("classes/shims"))
    }

val lwjglxComponent = Attribute.of("net.morphismmc.lwjglx.component", String::class.java)

configurations.consumable("manualShimsIndexElements") {
    attributes {
        attribute(lwjglxComponent, "manual-shims-index")
    }
    outgoing.artifact(generateShims.flatMap { it.manualShimsIndex })
}

configurations.consumable("generatedShimsElements") {
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_API))
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.JAR))
        attribute(lwjglxComponent, "generated-shims")
    }
    outgoing.artifact(generatedShimsJar)
}

configurations.consumable("generatedShimsDirElements") {
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_API))
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.CLASSES))
        attribute(lwjglxComponent, "generated-shims-dir")
    }
    outgoing.artifact(generateShims.flatMap { it.generatedShimsDir })
}

configurations.consumable("finalizedShimsElements") {
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_API))
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.CLASSES))
        attribute(lwjglxComponent, "finalized-shims")
    }
    outgoing.artifact(finalizeShims.flatMap { it.finalizedShimsDir })
}

dependencies {
    api(projects.api)
    implementation(projects.core)
    compileOnly(files(generatedShimsJar))
    compileOnly(libs.bundles.lwjgl3.api)
    testImplementation(files(generatedShimsJar))
    testImplementation(libs.bundles.lwjgl3.api)
}

tasks.check {
    dependsOn(finalizeShims)
}
