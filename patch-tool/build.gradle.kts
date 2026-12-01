plugins {
    id("lwjglx.java-library")
}

val cli =
    sourceSets.create("cli") {
        compileClasspath += sourceSets.main.get().output
        runtimeClasspath += sourceSets.main.get().output
    }

val cliImplementation =
    configurations.named(cli.implementationConfigurationName) {
        extendsFrom(configurations.implementation.get())
    }
val cliCompileOnly =
    configurations.named(cli.compileOnlyConfigurationName) {
        extendsFrom(configurations.compileOnly.get())
    }
val cliRuntimeOnly =
    configurations.named(cli.runtimeOnlyConfigurationName) {
        extendsFrom(configurations.runtimeOnly.get())
    }

dependencies {
    api(libs.bundles.asm)

    cliImplementation(libs.picocli)
    cliCompileOnly(libs.jspecify)
    cliCompileOnly(libs.jetbrains.annotations)

    testImplementation(cli.output)
    testImplementation(libs.picocli)
    testImplementation(libs.asm.util)
}

tasks.named<JavaCompile>(cli.compileJavaTaskName) {
    options.release = 21
}

val cliJar =
    tasks.register<Jar>("cliJar") {
        archiveClassifier = "cli"
        from(cli.output)
    }

val patchToolComponent = Attribute.of("net.morphismmc.lwjglx.component", String::class.java)

configurations.consumable("cliRuntimeElements") {
    description = "Isolated build-time CLI runtime classpath for JavaExec invocations from build-logic tasks."
    extendsFrom(configurations.api.get(), cliImplementation.get(), cliRuntimeOnly.get())
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.JAR))
        attribute(patchToolComponent, "patch-tool-cli")
    }
    outgoing.artifact(tasks.jar)
    outgoing.artifact(cliJar)
}
