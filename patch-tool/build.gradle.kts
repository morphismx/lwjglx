plugins {
    id("lwjglx.java-library")
}

dependencies {
    api(libs.bundles.asm)
    testImplementation(libs.asm.util)
}
