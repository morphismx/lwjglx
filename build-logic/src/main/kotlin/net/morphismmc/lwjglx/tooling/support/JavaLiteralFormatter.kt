package net.morphismmc.lwjglx.tooling.support

import org.objectweb.asm.tree.FieldNode

/**
 * Unified Java source literal formatter for compile-time constants (`ConstantValue`) shared by
 * constant source generation, shim scaffolding, and manual-shim mismatch diagnostics.
 */
object JavaLiteralFormatter {
    /** Returns `(javaTypeName, javaLiteralExpression)` for supported JVM constant descriptors. */
    fun formatConstant(
        desc: String,
        value: Any,
    ): Pair<String, String>? =
        when (desc) {
            "Z" -> "boolean" to if ((value as Number).toInt() != 0) "true" else "false"
            "B" -> "byte" to "(byte) ${(value as Number).toInt()}"
            "C" -> "char" to formatChar((value as Number).toInt().toChar())
            "S" -> "short" to "(short) ${(value as Number).toInt()}"
            "I" -> "int" to formatInt((value as Number).toInt())
            "J" -> "long" to "${(value as Number).toLong()}L"
            "F" -> "float" to formatFloat((value as Number).toFloat())
            "D" -> "double" to formatDouble((value as Number).toDouble())
            "Ljava/lang/String;" -> "String" to "\"${escapeJavaString(value.toString())}\""
            else -> null
        }

    fun formatLiteral(
        desc: String,
        value: Any,
    ): String = formatConstant(desc, value)?.second ?: value.toString()

    fun formatPasteableConstantField(field: FieldNode): String {
        val value = field.value
        val (type, literal) =
            if (value != null) {
                formatConstant(field.desc, value) ?: (field.desc to value.toString())
            } else {
                field.desc to "null"
            }
        return "public static final $type ${field.name} = $literal;"
    }

    fun formatInt(value: Int): String = if (value >= 0x100) "0x${value.toUInt().toString(16).uppercase()}" else value.toString()

    fun formatChar(c: Char): String =
        when (c) {
            '\u0000' -> "'\\0'"
            '\n' -> "'\\n'"
            '\r' -> "'\\r'"
            '\t' -> "'\\t'"
            '\\' -> "'\\\\'"
            '\'' -> "'\\''"
            in ' '..'~' -> "'$c'"
            else -> String.format("'\\u%04X'", c.code)
        }

    fun formatFloat(v: Float): String =
        when {
            v.isNaN() -> "Float.NaN"
            v == Float.POSITIVE_INFINITY -> "Float.POSITIVE_INFINITY"
            v == Float.NEGATIVE_INFINITY -> "Float.NEGATIVE_INFINITY"
            else -> "${v}f"
        }

    fun formatDouble(v: Double): String =
        when {
            v.isNaN() -> "Double.NaN"
            v == Double.POSITIVE_INFINITY -> "Double.POSITIVE_INFINITY"
            v == Double.NEGATIVE_INFINITY -> "Double.NEGATIVE_INFINITY"
            else -> "${v}d"
        }

    fun escapeJavaString(raw: String): String =
        buildString(raw.length) {
            for (c in raw) {
                when (c) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> append(c)
                }
            }
        }
}
