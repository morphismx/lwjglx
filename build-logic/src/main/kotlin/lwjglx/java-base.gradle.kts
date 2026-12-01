package lwjglx

import com.diffplug.spotless.LineEnding
import org.gradle.accessors.dm.LibrariesForLibs

plugins {
    java
    id("com.diffplug.spotless")
    id("dev.openjavaformat.java-format")
}

val libs = the<LibrariesForLibs>()

java.toolchain.languageVersion = JavaLanguageVersion.of(21)

val bundle =
    configurations.dependencyScope("bundle") {
        description = "Internal subprojects whose compiled classes are embedded into this module's jar."
    }
val bundledClasses =
    configurations.resolvable("bundledClasses") {
        isTransitive = false
        attributes {
            attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_API))
            attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.CLASSES))
        }
        extendsFrom(bundle.get())
    }

configurations.compileOnly { extendsFrom(bundle.get()) }
configurations.testImplementation { extendsFrom(bundle.get()) }

dependencies {
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.compilerArgs.add("-Xlint:-options")
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}

tasks.jar {
    from(bundledClasses)
}

spotless {
    lineEndings = LineEnding.UNIX

    java {
        target("src/**/*.java")
        endWithNewline()
    }

    kotlinGradle {
        target("*.gradle.kts")
        ktlint()
    }
}
