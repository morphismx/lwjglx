package lwjglx

import net.ltgt.gradle.errorprone.CheckSeverity.ERROR
import net.ltgt.gradle.errorprone.CheckSeverity.OFF
import net.ltgt.gradle.errorprone.errorprone
import org.gradle.accessors.dm.LibrariesForLibs

plugins {
    `java-library`
    id("lwjglx.java-base")
    id("net.ltgt.errorprone")
}

val libs = the<LibrariesForLibs>()
val lwjglx = extensions.create<LWJGLXExtension>("lwjglx")

dependencies {
    compileOnlyApi(libs.jspecify)
    compileOnlyApi(libs.jetbrains.annotations)
    errorprone(libs.errorprone.core)
    errorprone(libs.nullaway)

    testCompileOnly(libs.jspecify)
    testCompileOnly(libs.jetbrains.annotations)
}

tasks.compileJava {
    options.release.convention(lwjglx.javaVersion)
}

tasks.withType<JavaCompile>().configureEach {
    options.errorprone {
        enabled = name != "compileTestJava"
        disableWarningsInGeneratedCode = true
        check("NullAway", lwjglx.nullaway.map { if (it) ERROR else OFF })
        option("NullAway:OnlyNullMarked")
        option("NullAway:JSpecifyMode")
        option("NullAway:CheckContracts")
        option("NullAway:CheckOptionalEmptiness")
    }
}
