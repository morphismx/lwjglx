package net.morphismmc.lwjglx.tooling

import org.gradle.api.Task
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Nested

/**
 * Reusable `@Nested` Gradle task input capturing the dual-version LWJGL 2 baseline jars and
 * version strings so `@CacheableTask` fingerprints stay sound when `@LWJGL2Api` provenance changes.
 */
abstract class LWJGL2BaselineInputs {
    @get:Classpath
    abstract val primaryApiClasspath: ConfigurableFileCollection

    @get:Classpath
    abstract val secondaryApiClasspath: ConfigurableFileCollection

    @get:Input
    abstract val primaryVersion: Property<String>

    @get:Input
    abstract val secondaryVersion: Property<String>
}

/** Marker contract for Gradle tasks consuming the dual-version LWJGL 2 baseline via `lwjglx.tooling`. */
interface LWJGL2BaselineTask : Task {
    @get:Nested
    val lwjgl2Baseline: LWJGL2BaselineInputs
}

/** Marker contract for Gradle tasks consuming the LWJGL 3 target API classpath via `lwjglx.tooling`. */
interface LWJGL3TargetTask : Task {
    @get:Classpath
    val lwjgl3ApiClasspath: ConfigurableFileCollection
}
