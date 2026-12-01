plugins {
    id("lwjglx.java-library")
    `maven-publish`
}

base.archivesName = "lwjglx-api"

java {
    withSourcesJar()
}

dependencies {
    api(libs.bundles.asm)
    bundle(projects.patchTool)
}

publishing {
    publications.register<MavenPublication>("lwjglxApi") {
        artifactId = "lwjglx-api"
        from(components["java"])
    }
}
