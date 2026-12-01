plugins {
    id("lwjglx.java-library")
}

lwjglx {
    nullaway = false
}

dependencies {
    api(projects.api)
    implementation(projects.core)
    compileOnly(libs.bundles.lwjgl3.api)
    testImplementation(libs.bundles.lwjgl3.api)
}
