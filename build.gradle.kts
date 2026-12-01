import net.morphismmc.lwjglx.tooling.task.PatchJarsTask
import net.morphismmc.lwjglx.tooling.verify.CheckAnnotationsTask
import net.morphismmc.lwjglx.tooling.verify.ProblemsReportTask
import net.morphismmc.lwjglx.tooling.verify.ScanUsageTask
import net.morphismmc.lwjglx.tooling.verify.VerifyCapabilitiesTask
import net.morphismmc.lwjglx.tooling.verify.VerifyCoverageTask
import net.morphismmc.lwjglx.tooling.verify.VerifyStubsTask

plugins {
    id("lwjglx.java-base")
    id("lwjglx.tooling")
    `maven-publish`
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

val generatedShimsDirScope = configurations.dependencyScope("generatedShimsDir")
val generatedShimsDirFiles =
    configurations.resolvable("generatedShimsDirFiles") {
        isTransitive = false
        extendsFrom(generatedShimsDirScope.get())
        attributes {
            attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_API))
            attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
            attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.CLASSES))
            attribute(lwjglxComponent, "generated-shims-dir")
        }
    }

val bakedPatchesScope = configurations.dependencyScope("bakedPatches")
val bakedPatchesFiles =
    configurations.resolvable("bakedPatchesFiles") {
        isTransitive = false
        extendsFrom(bakedPatchesScope.get())
        attributes {
            attribute(lwjglxComponent, "baked-patches")
        }
    }

val plannedConversionsScope = configurations.dependencyScope("plannedConversions")
val plannedConversionsFiles =
    configurations.resolvable("plannedConversionsFiles") {
        isTransitive = false
        extendsFrom(plannedConversionsScope.get())
        attributes {
            attribute(lwjglxComponent, "planned-conversions")
        }
    }

val legacyFixture = sourceSets.create("legacyFixture")

configurations.named(legacyFixture.implementationConfigurationName) {
    extendsFrom(configurations.lwjgl2Api.get())
}
configurations.testImplementation {
    extendsFrom(configurations.lwjgl3Api.get())
}

dependencies {
    bundle(projects.patchTool)
    bundle(projects.api)
    bundle(projects.core)

    add(patchToolCli.name, projects.patchTool)
    add(finalizedShimsScope.name, projects.shim)
    add(generatedShimsScope.name, projects.shim)
    add(generatedShimsDirScope.name, projects.shim)
    add(bakedPatchesScope.name, projects.patch)
    add(plannedConversionsScope.name, projects.patch)

    testImplementation(legacyFixture.output)
    testImplementation(files(finalizedShimsClasses))
    testImplementation(files(generatedShimsClasspath))
    testRuntimeOnly(files(bakedPatchesFiles))
}

tasks.named<JavaCompile>(legacyFixture.compileJavaTaskName) {
    options.release = 8
}

tasks.jar {
    from(finalizedShimsClasses)
    from(generatedShimsDirFiles)
    from(bakedPatchesFiles)
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

val bakedDirProvider = layout.dir(bakedPatchesFiles.flatMap { it.elements }.map { it.single().asFile })
val finalizedShimsDirProvider = layout.dir(finalizedShimsClasses.flatMap { it.elements }.map { it.single().asFile })
val generatedShimsDirProvider = layout.dir(generatedShimsDirFiles.flatMap { it.elements }.map { it.single().asFile })
val plannedConversionsFileProvider = layout.file(plannedConversionsFiles.flatMap { it.elements }.map { it.single().asFile })

val checkAnnotations =
    tasks.register<CheckAnnotationsTask>("checkAnnotations") {
        group = "verification"
        description = "Verifies JSpecify/JetBrains annotation separation and @NullMarked package conventions."
        workspaceRootDir.set(layout.projectDirectory)
        allJavaSources.from(
            fileTree("patch-tool/src/main/java") { include("**/*.java") },
            fileTree("patch-tool/src/cli/java") { include("**/*.java") },
            fileTree("api/src/main/java") { include("**/*.java") },
            fileTree("core/src/main/java") { include("**/*.java") },
            fileTree("shim/src/main/java") { include("**/*.java") },
            fileTree("patch/src/main/java") { include("**/*.java") },
        )
        nullMarkedSourceRoots.from(
            layout.projectDirectory.dir("patch-tool/src/main/java"),
            layout.projectDirectory.dir("patch-tool/src/cli/java"),
            layout.projectDirectory.dir("api/src/main/java"),
            layout.projectDirectory.dir("core/src/main/java"),
        )
        lwjglSourceRoots.from(
            layout.projectDirectory.dir("shim/src/main/java"),
            layout.projectDirectory.dir("patch/src/main/java"),
        )
        reportFile.convention(layout.buildDirectory.file("reports/lwjglx/annotation-policy.txt"))
    }

val verifyCoverage =
    tasks.register<VerifyCoverageTask>("verifyCoverage") {
        group = "verification"
        description = "Verifies 100% LWJGL 2 API coverage, bytecode linkability, and reflective contracts on EffectiveGraph."
        patchToolCliClasspath.from(patchToolCliCp)
        bakedPatchesDir.set(bakedDirProvider)
        finalizedShimsDir.set(finalizedShimsDirProvider)
        generatedShimsDir.set(generatedShimsDirProvider)
        knownGapsFile.set(layout.projectDirectory.file("scope/known-gaps.txt"))
        reflectiveMembersFile.set(layout.projectDirectory.file("scope/reflective-members.txt"))
        reportFile.convention(layout.buildDirectory.file("reports/lwjglx/coverage-gaps.txt"))
    }

val verifyStubs =
    tasks.register<VerifyStubsTask>("verifyStubs") {
        group = "verification"
        description = "Asserts exact set equality between throws-only API methods in EffectiveGraph and scope/known-stubs.txt."
        patchToolCliClasspath.from(patchToolCliCp)
        bakedPatchesDir.set(bakedDirProvider)
        finalizedShimsDir.set(finalizedShimsDirProvider)
        generatedShimsDir.set(generatedShimsDirProvider)
        knownStubsFile.set(layout.projectDirectory.file("scope/known-stubs.txt"))
        reportFile.convention(layout.buildDirectory.file("reports/lwjglx/stubs.md"))
    }

val verifyCapabilities =
    tasks.register<VerifyCapabilitiesTask>("verifyCapabilities") {
        group = "verification"
        description = "Asserts the Capability Honesty invariant on synthesized ContextCapabilities.<init>()V."
        patchToolCliClasspath.from(patchToolCliCp)
        bakedPatchesDir.set(bakedDirProvider)
        finalizedShimsDir.set(finalizedShimsDirProvider)
        generatedShimsDir.set(generatedShimsDirProvider)
        reportFile.convention(layout.buildDirectory.file("reports/lwjglx/capabilities.txt"))
    }

tasks.register<ProblemsReportTask>("problemsReport") {
    group = "reporting"
    description = "Exports diagnostic problems report (NO_TARGET, manual bodies, unvendorable classes, always-false capabilities)."
    patchToolCliClasspath.from(patchToolCliCp)
    bakedPatchesDir.set(bakedDirProvider)
    finalizedShimsDir.set(finalizedShimsDirProvider)
    generatedShimsDir.set(generatedShimsDirProvider)
    plannedConversionsJson.set(plannedConversionsFileProvider)
    reportFile.convention(layout.buildDirectory.file("reports/lwjglx/problems.md"))
}

tasks.register<ScanUsageTask>("scanUsage") {
    group = "reporting"
    description = "Scans external mod JARs (-Pjars=\"a.jar;b.jar\") for LWJGL 2 references and @Mixin targets."
    patchToolCliClasspath.from(patchToolCliCp)
    bakedPatchesDir.set(bakedDirProvider)
    finalizedShimsDir.set(finalizedShimsDirProvider)
    generatedShimsDir.set(generatedShimsDirProvider)
    jarPathsProperty.set(providers.gradleProperty("jars"))
    reportFile.convention(layout.buildDirectory.file("reports/lwjglx/usage.md"))
}

tasks.register<PatchJarsTask>("patchJars") {
    group = "lwjglx"
    description = "Produces offline pre-patched LWJGL 3 jars under build/patched/ (not published to Maven)."
    bakedPatchesDir.set(bakedDirProvider)
    patchToolCliClasspath.from(patchToolCliCp)
    superLookupClasspath.from(finalizedShimsClasses, generatedShimsClasspath)
    val notice = layout.projectDirectory.file("NOTICE")
    if (notice.asFile.isFile) {
        noticeFile.set(notice)
    }
    outputDir.convention(layout.buildDirectory.dir("patched"))
}

publishing {
    publications.register<MavenPublication>("lwjglx") {
        artifactId = "lwjglx"
        artifact(tasks.jar)
    }
}

spotless {
    kotlinGradle {
        target("*.gradle.kts", "build-logic/**/*.gradle.kts")
        targetExclude("**/build/**")
    }

    kotlin {
        target("build-logic/src/**/*.kt")
        ktlint()
    }

    format("misc") {
        target(
            "**/*.md",
            "**/*.toml",
            "**/.editorconfig",
            "**/.gitattributes",
            "**/.gitignore",
            "gradle.properties",
        )
        targetExclude("**/build/**", "**/.gradle/**")
        trimTrailingWhitespace()
        endWithNewline()
    }
}

tasks.check {
    dependsOn(
        checkAnnotations,
        verifyCoverage,
        verifyStubs,
        verifyCapabilities,
        gradle.includedBuild("build-logic").task(":check"),
    )
}
