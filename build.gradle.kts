plugins {
    id("lwjglx.java-base")
    id("lwjglx.tooling")
    `maven-publish`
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
    bundle(projects.shim)

    testImplementation(legacyFixture.output)
}

tasks.named<JavaCompile>(legacyFixture.compileJavaTaskName) {
    options.release = 8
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
    dependsOn(gradle.includedBuild("build-logic").task(":check"))
}
