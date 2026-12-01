import net.morphismmc.lwjglx.tooling.task.BakePatchesTask
import net.morphismmc.lwjglx.tooling.task.GeneratePatchesTask
import net.morphismmc.lwjglx.tooling.verify.VerifyConversionsTask
import net.morphismmc.lwjglx.tooling.verify.VerifyPatchesTask

plugins {
    id("lwjglx.java-library")
    id("lwjglx.tooling")
}

lwjglx {
    nullaway = false
}

val lwjglxComponent = Attribute.of("net.morphismmc.lwjglx.component", String::class.java)

val patchToolCli = configurations.dependencyScope("patchToolCli")
val patchToolCliCp =
    configurations.resolvable("patchToolCliClasspath") {
        extendsFrom(patchToolCli.get())
        attributes {
            attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
            attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
            attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.JAR))
            attribute(lwjglxComponent, "patch-tool-cli")
        }
    }

val finalizedShimsScope = configurations.dependencyScope("finalizedShims")
val finalizedShimsClasses =
    configurations.resolvable("finalizedShimsClasses") {
        isTransitive = false
        extendsFrom(finalizedShimsScope.get())
        attributes {
            attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_API))
            attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
            attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.CLASSES))
            attribute(lwjglxComponent, "finalized-shims")
        }
    }

val generatedShimsScope = configurations.dependencyScope("generatedShims")
val generatedShimsClasspath =
    configurations.resolvable("generatedShimsClasspath") {
        isTransitive = false
        extendsFrom(generatedShimsScope.get())
        attributes {
            attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_API))
            attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
            attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.JAR))
            attribute(lwjglxComponent, "generated-shims")
        }
    }

dependencies {
    compileOnly(projects.patchTool)
    implementation(projects.api)
    implementation(projects.core)
    compileOnly(files(finalizedShimsClasses))
    compileOnly(files(generatedShimsClasspath))
    compileOnly(libs.bundles.lwjgl3.api)
    testImplementation(files(finalizedShimsClasses))
    testImplementation(files(generatedShimsClasspath))
    testImplementation(libs.bundles.lwjgl3.api)

    add(patchToolCli.name, projects.patchTool)
    add(finalizedShimsScope.name, projects.shim)
    add(generatedShimsScope.name, projects.shim)
}

val generatePatches =
    tasks.register<GeneratePatchesTask>("generatePatches") {
        group = "lwjglx"
        description = "Generates V1_8 ASM __LWJGLXGen_* patch classes, raw-patches.index, and planned-conversions.json."
        manualPatchClassesDir.from(tasks.compileJava.map { it.destinationDirectory })
        generatedPatchesDir.convention(layout.buildDirectory.dir("generated/patches"))
        rawPatchesIndex.convention(layout.buildDirectory.file("lwjglx/raw-patches.index"))
        plannedConversionsReport.convention(layout.buildDirectory.file("reports/lwjglx/planned-conversions.json"))
    }

val verifyPatches =
    tasks.register<VerifyPatchesTask>("verifyPatches") {
        group = "verification"
        description = "Verifies patch class versions, annotations, statelessness, constructors, and target compatibility."
        patchToolCliClasspath.from(patchToolCliCp)
        manualPatchClassesDir.from(tasks.compileJava.map { it.destinationDirectory })
        generatedPatchesDir.from(generatePatches.flatMap { it.generatedPatchesDir })
        rawPatchesIndex.set(generatePatches.flatMap { it.rawPatchesIndex })
        reportFile.convention(layout.buildDirectory.file("reports/lwjglx/patch-verification.txt"))
    }

val verifyConversions =
    tasks.register<VerifyConversionsTask>("verifyConversions") {
        group = "verification"
        description = "Cross-checks planned-conversions.json against LWJGL 3 @NativeType metadata."
        plannedConversionsJson.set(generatePatches.flatMap { it.plannedConversionsReport })
        reportFile.convention(layout.buildDirectory.file("reports/lwjglx/conversions.txt"))
    }

val bakePatches =
    tasks.register<BakePatchesTask>("bakePatches") {
        group = "lwjglx"
        description = "Bakes 1:1 canonical BakedPatch resources and /lwjglx/patch.index via :patch-tool CLI."
        dependsOn(verifyPatches)
        patchToolCliClasspath.from(patchToolCliCp)
        manualPatchClassesDir.from(tasks.compileJava.map { it.destinationDirectory })
        generatedPatchesDir.from(generatePatches.flatMap { it.generatedPatchesDir })
        rawPatchesIndex.set(generatePatches.flatMap { it.rawPatchesIndex })
        bakedPatchesDir.convention(layout.buildDirectory.dir("generated/baked-patches"))
    }

configurations.consumable("bakedPatchesElements") {
    attributes {
        attribute(lwjglxComponent, "baked-patches")
    }
    outgoing.artifact(bakePatches.flatMap { it.bakedPatchesDir })
}

configurations.consumable("plannedConversionsElements") {
    attributes {
        attribute(lwjglxComponent, "planned-conversions")
    }
    outgoing.artifact(generatePatches.flatMap { it.plannedConversionsReport })
}

tasks.check {
    dependsOn(verifyPatches, verifyConversions, bakePatches)
}
