package lwjglx

import org.gradle.api.provider.Property

/** Shared DSL extension (`lwjglx { ... }`) for module static analysis options. */
abstract class LWJGLXExtension {
    /** Whether NullAway nullability checking is enabled during Error Prone analysis. */
    abstract val nullaway: Property<Boolean>

    init {
        nullaway.convention(true)
    }
}
