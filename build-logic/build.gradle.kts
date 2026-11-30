plugins {
    `kotlin-dsl`
}

repositories {
    gradlePluginPortal()
    mavenCentral()
}

dependencies {
    implementation(libs.spotless.gradlePlugin)
    implementation(libs.openJavaFormat.gradlePlugin)
}
