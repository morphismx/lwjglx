plugins {
    `kotlin-dsl`
}

group = "net.morphismmc"

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(files(libs.javaClass.superclass.protectionDomain.codeSource.location))

    implementation(libs.errorprone.gradlePlugin)
    implementation(libs.spotless.gradlePlugin)
    implementation(libs.openJavaFormat.gradlePlugin)

    implementation(libs.asm)
    implementation(libs.asm.tree)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
}

tasks.validatePlugins {
    enableStricterValidation = true
    failOnWarning = true
}
