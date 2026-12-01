plugins {
    id("lwjglx.java-library")
}

dependencies {
    api(projects.api)
    compileOnly(libs.bundles.lwjgl3.api)
    testImplementation(libs.bundles.lwjgl3.api)
}
