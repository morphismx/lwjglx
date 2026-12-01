package net.morphismmc.lwjglx.tooling.plan.pipeline

import net.morphismmc.lwjglx.tooling.plan.NativeBuffer
import net.morphismmc.lwjglx.tooling.plan.NioBuffer

/**
 * Normalized C type metadata parsed from LWJGL 3 `@NativeType("...")` annotations.
 */
internal data class CType(
    val raw: String,
    val baseType: String,
    /** Pointer indirection depth (`*` / `[]` count). `0` means scalar (including `GLintptr`/`GLsizeiptr`). */
    val pointerDepth: Int,
    val kind: Kind,
    /**
     * Byte width of a sized base element (`1`/`2`/`4`/`8`), or `null` if untyped (`void`) / function / opaque /
     * platform-dependent.
     */
    val elementBytes: Int?,
) {
    internal enum class Kind {
        PLAIN,
        VOID,
        FUNCTION,
        BOOL,
        ENUM,

        /** General element/item count (`GLsizei`, `ALsizei`, `ALCsizei`). */
        SIZE,

        /** Byte length or pointer-sized offset (`size_t`, `GLsizeiptr`, `intptr_t`, ...). */
        BYTE_SIZE,

        /** Native opaque handle typedef (`GLsync`, `cl_mem`, `ALCdevice`, ...). */
        HANDLE,
    }

    val isScalar: Boolean get() = pointerDepth == 0
    val isPointer: Boolean get() = pointerDepth >= 1
    val isMultiPointer: Boolean get() = pointerDepth >= 2
    val isVoidPointer: Boolean get() = pointerDepth == 1 && kind == Kind.VOID
    val isFunctionPointer: Boolean get() = kind == Kind.FUNCTION

    val isEnum: Boolean get() = isScalar && kind == Kind.ENUM
    val isBool: Boolean get() = isScalar && kind == Kind.BOOL
    val isByteSizeScalar: Boolean get() = isScalar && kind == Kind.BYTE_SIZE
    val isSizeScalar: Boolean get() = isScalar && kind == Kind.SIZE
    val isHandleType: Boolean get() = kind == Kind.HANDLE

    /** Whether an NIO [buffer] can supply a native address for this C pointer type. */
    fun isCompatibleBufferAddress(buffer: NioBuffer): Boolean =
        pointerDepth == 1 &&
            when (buffer) {
                NioBuffer.GENERIC -> kind == Kind.VOID
                else -> kind == Kind.VOID || elementBytes == buffer.elementWidth
            }

    /** Whether [buffer] (`NioBuffer` or `PointerBuffer`) can supply a native address for this C type. */
    fun isCompatibleAddress(buffer: NativeBuffer): Boolean =
        when (buffer) {
            NativeBuffer.PointerBuffer -> {
                isMultiPointer ||
                    (pointerDepth == 1 && (kind == Kind.VOID || elementBytes == Long.SIZE_BYTES || isHandleType))
            }

            is NativeBuffer.Nio -> {
                isCompatibleBufferAddress(buffer.buffer)
            }
        }

    companion object {
        private data class TypeSpec(
            val bytes: Int?,
            val kind: Kind = Kind.PLAIN,
        )

        private val SPECS: Map<String, TypeSpec> =
            buildMap {
                operator fun Kind.invoke(
                    width: Int?,
                    vararg names: String,
                ) {
                    val spec = TypeSpec(width, this)
                    names.forEach { name ->
                        check(put(name, spec) == null) { "Duplicate CType spec: $name" }
                    }
                }

                // Untyped / Void
                Kind.VOID(null, "void", "VOID", "GLvoid", "ALvoid", "ALCvoid")

                // Booleans
                Kind.BOOL(1, "bool", "jboolean", "GLboolean", "ALboolean", "ALCboolean")
                Kind.BOOL(4, "cl_bool")
                Kind.BOOL(null, "BOOL", "Bool", "Boolean")

                // Enums & Sizes
                Kind.ENUM(4, "GLenum", "ALenum", "ALCenum")
                Kind.SIZE(4, "GLsizei", "ALsizei", "ALCsizei")
                Kind.BYTE_SIZE(
                    8,
                    "size_t",
                    "ssize_t",
                    "intptr_t",
                    "uintptr_t",
                    "ptrdiff_t",
                    "GLsizeiptr",
                    "GLsizeiptrARB",
                    "GLintptr",
                    "GLintptrARB",
                )

                // Opaque Handles
                Kind.HANDLE(8, "GLsync")
                Kind.HANDLE(
                    null,
                    "ALCdevice",
                    "ALCcontext",
                    "cl_platform_id",
                    "cl_device_id",
                    "cl_context",
                    "cl_command_queue",
                    "cl_mem",
                    "cl_program",
                    "cl_kernel",
                    "cl_event",
                    "cl_sampler",
                )

                // Plain 1-byte (8-bit)
                Kind.PLAIN(
                    1,
                    "char",
                    "signed char",
                    "unsigned char",
                    "int8_t",
                    "uint8_t",
                    "BYTE",
                    "jbyte",
                    "GLbyte",
                    "GLubyte",
                    "GLchar",
                    "GLcharARB",
                    "ALbyte",
                    "ALubyte",
                    "ALchar",
                    "ALCbyte",
                    "ALCubyte",
                    "ALCchar",
                )

                // Plain 2-byte (16-bit)
                Kind.PLAIN(
                    2,
                    "short",
                    "signed short",
                    "unsigned short",
                    "int16_t",
                    "uint16_t",
                    "SHORT",
                    "WORD",
                    "jshort",
                    "jchar",
                    "GLshort",
                    "GLushort",
                    "GLhalf",
                    "GLhalfNV",
                    "GLhalfARB",
                    "ALshort",
                    "ALushort",
                    "ALCshort",
                    "ALCushort",
                )

                // Plain 4-byte (32-bit)
                Kind.PLAIN(
                    4,
                    "int",
                    "signed int",
                    "unsigned int",
                    "unsigned",
                    "int32_t",
                    "uint32_t",
                    "float",
                    "UINT",
                    "DWORD",
                    "FLOAT",
                    "jint",
                    "jsize",
                    "jfloat",
                    "GLint",
                    "GLuint",
                    "GLbitfield",
                    "GLhandleARB",
                    "GLfloat",
                    "GLclampf",
                    "GLfixed",
                    "GLclampx",
                    "ALint",
                    "ALuint",
                    "ALfloat",
                    "ALCint",
                    "ALCuint",
                )

                // Plain 8-byte (64-bit)
                Kind.PLAIN(
                    8,
                    "long long",
                    "unsigned long long",
                    "int64_t",
                    "uint64_t",
                    "double",
                    "jlong",
                    "jdouble",
                    "GLint64",
                    "GLuint64",
                    "GLint64EXT",
                    "GLuint64EXT",
                    "GLdouble",
                    "GLclampd",
                    "GLvdpauSurfaceNV",
                    "ALint64SOFT",
                    "ALCint64SOFT",
                )
            }

        private val QUALIFIERS = setOf("const", "volatile", "restrict", "__restrict", "struct", "union", "enum")
        private val FUNCTION_PTR = Regex("""\(([^()]*\*[^()]*)\)\s*\(""")
        private val ARRAY_BRACKETS = Regex("""\[[^]]*]""")
        private val WHITESPACE = Regex("""\s+""")

        fun parse(raw: String): CType {
            val trimmed = raw.trim()
            // Function pointer syntax e.g. `void (*) (void *)`, `void (**)(int)`, `void (APIENTRY *cb)(GLenum)`
            FUNCTION_PTR.find(trimmed)?.let { match ->
                val declarator = match.groupValues[1]
                val arrayDims = ARRAY_BRACKETS.findAll(declarator).count()
                val stars = ARRAY_BRACKETS.replace(declarator, " ").count { it == '*' }
                if (stars > 0) {
                    return CType(
                        raw = trimmed,
                        baseType = trimmed,
                        pointerDepth = stars + arrayDims,
                        kind = Kind.FUNCTION,
                        elementBytes = null,
                    )
                }
            }

            val arrayDims = ARRAY_BRACKETS.findAll(trimmed).count()
            val withoutArrays = ARRAY_BRACKETS.replace(trimmed, " ")
            val pointerDepth = withoutArrays.count { it == '*' } + arrayDims

            val tokens =
                withoutArrays
                    .replace('*', ' ')
                    .trim()
                    .split(WHITESPACE)
                    .filter { it.isNotEmpty() }

            val hasEnumKeyword = "enum" in tokens
            val base = tokens.filterNot { it in QUALIFIERS }.joinToString(" ")
            val spec = SPECS[base]

            return CType(
                raw = trimmed,
                baseType = base,
                pointerDepth = pointerDepth,
                kind = spec?.kind ?: if (hasEnumKeyword) Kind.ENUM else Kind.PLAIN,
                elementBytes = spec?.bytes,
            )
        }
    }
}
