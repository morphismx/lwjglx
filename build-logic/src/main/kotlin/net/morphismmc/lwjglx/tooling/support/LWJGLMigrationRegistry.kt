package net.morphismmc.lwjglx.tooling.support

/**
 * Single source of truth for declarative LWJGL 2 -> LWJGL 3 migration tables shared across
 * `plan/`, `shim/`, `patch/`, and constant source generation.
 */
object LWJGLMigrationRegistry {
    /** Tier 2 `FORWARD` mappings from removed LWJGL 2 classes to LWJGL 3 core/renamed classes. */
    val FORWARD_TARGETS: Map<String, String> =
        linkedMapOf(
            "org/lwjgl/opengl/AMDMultiDrawIndirect" to "org/lwjgl/opengl/GL43",
            "org/lwjgl/opengl/EXTDrawRangeElements" to "org/lwjgl/opengl/GL12",
            "org/lwjgl/opengl/ATIDrawBuffers" to "org/lwjgl/opengl/GL20",
            "org/lwjgl/opengl/EXTMultiDrawArrays" to "org/lwjgl/opengl/GL14",
            "org/lwjgl/openal/EFX10" to "org/lwjgl/openal/EXTEfx",
        )

    /** Sibling / formerly-inherited OpenGL extension fallbacks used during call planning. */
    val SIBLING_EXTENSION_ALIASES: Map<String, List<String>> =
        linkedMapOf(
            "org/lwjgl/opengl/ARBVertexProgram" to listOf("org/lwjgl/opengl/ARBFragmentProgram"),
            "org/lwjgl/opengl/ARBFragmentProgram" to listOf("org/lwjgl/opengl/ARBVertexProgram"),
            "org/lwjgl/opengl/ARBVertexBufferObject" to listOf("org/lwjgl/opengl/GL15"),
            "org/lwjgl/opengl/ARBPixelBufferObject" to listOf("org/lwjgl/opengl/GL15"),
            "org/lwjgl/opengl/EXTPixelBufferObject" to listOf("org/lwjgl/opengl/GL15"),
        )

    /** Unified cross-class search aliases combining [FORWARD_TARGETS] and [SIBLING_EXTENSION_ALIASES]. */
    val CROSS_CLASS_ALIASES: Map<String, List<String>> =
        buildMap {
            for ((src, target) in FORWARD_TARGETS) {
                put(src, listOf(target))
            }
            for ((src, targets) in SIBLING_EXTENSION_ALIASES) {
                put(src, targets)
            }
        }

    /** The 5 LWJGL 2 stateless utility classes whose superclasses were removed in LWJGL 3. */
    val RESTORED_SUPER_MAP: Map<String, String> =
        linkedMapOf(
            "org/lwjgl/opengl/ARBFragmentProgram" to "org/lwjgl/opengl/ARBProgram",
            "org/lwjgl/opengl/ARBVertexProgram" to "org/lwjgl/opengl/ARBProgram",
            "org/lwjgl/opengl/ARBPixelBufferObject" to "org/lwjgl/opengl/ARBBufferObject",
            "org/lwjgl/opengl/ARBVertexBufferObject" to "org/lwjgl/opengl/ARBBufferObject",
            "org/lwjgl/opengl/EXTPixelBufferObject" to "org/lwjgl/opengl/ARBBufferObject",
        )

    /** LWJGL 2 classes whose compile-time constants are mirrored for `:core` internal lookup tables. */
    val CONSTANT_SOURCE_CLASSES: Map<String, String> =
        linkedMapOf(
            "org/lwjgl/input/Keyboard" to "KeyboardConstants",
            "org/lwjgl/input/Mouse" to "MouseConstants",
            "org/lwjgl/input/Cursor" to "CursorConstants",
            "org/lwjgl/LWJGLUtil" to "LWJGLUtilConstants",
            "org/lwjgl/opengl/Pbuffer" to "PbufferConstants",
        )

    /** Support classes referenced by REBIND bytecode (implemented across `:shim` and `:patch`). */
    val KNOWN_REBIND_SUPPORT_CLASSES: Set<String> =
        setOf(
            "org/lwjgl/opengl/APIUtil",
            "org/lwjgl/opengl/StateTracker",
            "org/lwjgl/opengl/References",
            "org/lwjgl/opengl/GLChecks",
            "org/lwjgl/opengl/ContextCapabilities",
            "org/lwjgl/opengl/GLContext",
            "org/lwjgl/BufferChecks",
            "org/lwjgl/MemoryUtil",
            "org/lwjgl/LWJGLUtil",
            "org/lwjgl/PointerBuffer",
            "org/lwjgl/BufferUtils",
            "org/lwjgl/opengl/GLSync",
            "org/lwjgl/PointerWrapper",
            "org/lwjgl/PointerWrapperAbstract",
            "org/lwjgl/LWJGLException",
            "org/lwjgl/opengl/OpenGLException",
        )

    /**
     * External non-`org/lwjgl/` package prefixes that are known dead/non-portable on modern JVMs
     * (removed/encapsulated JDK internals, legacy Apple JDK APIs, and LWJGL 2's ASM 3 `ClassAdapter`).
     * Other external third-party libraries (e.g. optional JInput `net/java/games/input/`) are allowed.
     */
    val FORBIDDEN_VENDOR_EXTERNAL_PREFIXES: List<String> =
        listOf(
            "sun/",
            "com/sun/",
            "jdk/",
            "com/apple/",
            "org/objectweb/asm/",
        )
}
