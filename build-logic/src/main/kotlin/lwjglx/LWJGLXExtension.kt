package lwjglx

import org.gradle.api.provider.Property

/** Shared DSL extension (`lwjglx { ... }`) for module compilation and static analysis options. */
abstract class LWJGLXExtension {
    /** Target Java release version for main compilation (defaults to Java 8). */
    abstract val javaVersion: Property<Int>

    /** Whether NullAway nullability checking is enabled during Error Prone analysis. */
    abstract val nullaway: Property<Boolean>

    init {
        javaVersion.convention(8)
        nullaway.convention(true)
    }
}
