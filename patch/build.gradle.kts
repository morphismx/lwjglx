plugins {
    id("lwjglx.java-library")
}

lwjglx {
    nullaway = false
}

dependencies {
    compileOnly(projects.patchTool)
    implementation(projects.api)
    implementation(projects.core)
    implementation(projects.shim)
    compileOnly(libs.bundles.lwjgl3.api)
    testImplementation(libs.bundles.lwjgl3.api)
}
