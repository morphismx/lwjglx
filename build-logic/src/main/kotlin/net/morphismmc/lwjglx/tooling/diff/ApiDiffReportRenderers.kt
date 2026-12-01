package net.morphismmc.lwjglx.tooling.diff

/**
 * Renders [ApiDiffReport] into human-readable Markdown and deterministic JSON formats.
 */
object ApiDiffReportRenderers {
    fun renderMarkdown(report: ApiDiffReport): String =
        buildString {
            val s = report.summary
            appendLine("# LWJGL 2 -> LWJGL 3 API Diff Report")
            appendLine()
            appendLine("## Summary")
            appendLine()
            appendLine("| Metric | Count |")
            appendLine("| --- | ---: |")
            appendLine("| Package filter | `${report.packagePrefix.ifEmpty { "(all)" }}` |")
            appendLine("| LWJGL 2 API classes | ${s.lwjgl2ClassCount} |")
            appendLine("| LWJGL 3 API classes | ${s.lwjgl3ClassCount} |")
            appendLine("| Removed classes | ${s.removedClassCount} |")
            appendLine("| Changed classes | ${s.changedClassCount} |")
            appendLine("| Unchanged classes | ${s.unchangedClassCount} |")
            appendLine("| Added classes in LWJGL 3 | ${s.addedClassCount} |")
            appendLine("| Removed constructors | ${s.removedConstructorCount} |")
            appendLine("| Removed methods | ${s.removedMethodCount} |")
            appendLine("| Signature-changed methods | ${s.signatureChangedMethodCount} |")
            appendLine("| Modifier-changed methods | ${s.modifierChangedMethodCount} |")
            appendLine("| Removed fields | ${s.removedFieldCount} |")
            appendLine("| Type-changed fields | ${s.typeChangedFieldCount} |")
            appendLine("| Changed fields (modifiers/constants) | ${s.changedFieldCount} |")

            appendLine()
            appendLine("## Removed Classes (${report.removedClasses.size})")
            appendLine()
            if (report.removedClasses.isEmpty()) {
                appendLine("No classes removed.")
            } else {
                val grouped = report.removedClasses.groupBy { packageNameOf(it.name) }
                for ((pkg, classes) in grouped) {
                    appendLine("### `$pkg` (${classes.size})")
                    appendLine()
                    appendLine("| Class | Kind | Constructors | Methods | Fields | LWJGL 2 Refs |")
                    appendLine("| --- | --- | ---: | ---: | ---: | ---: |")
                    for (c in classes) {
                        val simpleName = c.name.substringAfterLast('/')
                        appendLine(
                            "| `${escapeCell(simpleName)}` | ${c.kind.name} | " +
                                "${c.publicConstructorCount} | ${c.publicMethodCount} | " +
                                "${c.publicFieldCount} | ${c.incomingRefCount} |",
                        )
                    }
                    appendLine()
                }
            }

            appendLine("## Changed Classes (${report.changedClasses.size})")
            appendLine()
            if (report.changedClasses.isEmpty()) {
                appendLine("No shared classes have breaking API changes.")
            } else {
                appendLine(
                    "| Class | Supertypes | Ctors | Removed Methods | " +
                        "Sig Changed | Mod Changed | Fields |",
                )
                appendLine("| --- | ---: | ---: | ---: | ---: | ---: | ---: |")
                for (c in report.changedClasses) {
                    val fieldTotal = c.removedFields.size + c.typeChangedFields.size + c.changedFields.size
                    appendLine(
                        "| `${escapeCell(dotName(c.name))}` | ${c.removedSupertypes.size} | " +
                            "${c.removedConstructors.size} | ${c.removedMethods.size} | " +
                            "${c.signatureChangedMethods.size} | ${c.modifierChangedMethods.size} | " +
                            "$fieldTotal |",
                    )
                }
                appendLine()

                for (c in report.changedClasses) {
                    appendLine("### `${dotName(c.name)}`")
                    appendLine()
                    if (c.kindChange != null || c.modifierChanges.isNotEmpty() || c.removedSupertypes.isNotEmpty()) {
                        appendLine("- **Class & Hierarchy Changes**")
                        c.kindChange?.let {
                            appendLine("  - Kind: `${it.before}` -> `${it.after}`")
                        }
                        if (c.modifierChanges.isNotEmpty()) {
                            appendLine("  - Modifiers: ${c.modifierChanges.joinToString(", ")}")
                        }
                        if (c.removedSupertypes.isNotEmpty()) {
                            val supertypes = c.removedSupertypes.joinToString(", ") { "`${dotName(it)}`" }
                            appendLine("  - Removed supertypes: $supertypes")
                        }
                    }
                    if (c.removedConstructors.isNotEmpty()) {
                        appendLine("- **Removed Constructors (${c.removedConstructors.size})**")
                        for (ctor in c.removedConstructors) {
                            appendLine("  - `${ctor.visibility} ${ctor.readable}`")
                        }
                        if (c.remainingConstructors.isNotEmpty()) {
                            val remaining = c.remainingConstructors.joinToString(", ") { "`${it.readable}`" }
                            appendLine("  - LWJGL 3 constructors: $remaining")
                        }
                    }
                    if (c.removedMethods.isNotEmpty()) {
                        appendLine("- **Removed Methods (${c.removedMethods.size})**")
                        for (m in c.removedMethods) {
                            appendLine("  - `${formatMethodModifier(m)}${m.readable}`")
                        }
                    }
                    if (c.signatureChangedMethods.isNotEmpty()) {
                        appendLine("- **Signature-Changed Methods (${c.signatureChangedMethods.size})**")
                        for (m in c.signatureChangedMethods) {
                            val overloads =
                                m.candidateOverloads.joinToString(" | ") {
                                    "`${formatMethodModifier(it)}${it.readable}`"
                                }
                            appendLine("  - `${formatMethodModifier(m.before)}${m.before.readable}` -> $overloads")
                        }
                    }
                    if (c.modifierChangedMethods.isNotEmpty()) {
                        appendLine("- **Modifier-Changed Methods (${c.modifierChangedMethods.size})**")
                        for (m in c.modifierChangedMethods) {
                            appendLine(
                                "  - `${formatMethodModifier(m.before)}${m.before.readable}` " +
                                    "(${m.changes.joinToString(", ")})",
                            )
                        }
                    }
                    if (c.removedFields.isNotEmpty()) {
                        appendLine("- **Removed Fields (${c.removedFields.size})**")
                        for (f in c.removedFields) {
                            appendLine("  - `${formatFieldSignature(f)}`")
                        }
                    }
                    if (c.typeChangedFields.isNotEmpty()) {
                        appendLine("- **Type-Changed Fields (${c.typeChangedFields.size})**")
                        for (f in c.typeChangedFields) {
                            val targets = f.after.joinToString(" | ") { "`${formatFieldSignature(it)}`" }
                            appendLine("  - `${formatFieldSignature(f.before)}` -> $targets")
                        }
                    }
                    if (c.changedFields.isNotEmpty()) {
                        appendLine("- **Changed Fields (${c.changedFields.size})**")
                        for (f in c.changedFields) {
                            appendLine("  - `${formatFieldSignature(f.before)}` (${f.changes.joinToString(", ")})")
                        }
                    }
                    appendLine()
                }
            }

            appendLine("## LWJGL 3 Added Classes Summary (${s.addedClassCount})")
            appendLine()
            if (report.addedClassesByPackage.isEmpty()) {
                appendLine("No new classes in LWJGL 3.")
            } else {
                appendLine("| Package | Added Classes |")
                appendLine("| --- | ---: |")
                for ((pkg, count) in report.addedClassesByPackage) {
                    appendLine("| `${escapeCell(pkg)}` | $count |")
                }
            }
        }.trimEnd() + "\n"

    fun renderJson(report: ApiDiffReport): String {
        val j = JsonWriter()
        j.obj {
            j.field("packagePrefix", report.packagePrefix)
            j.field("summary") { writeSummary(j, report.summary) }
            j.arrayField("removedClasses", report.removedClasses) { c -> writeRemovedClass(j, c) }
            j.arrayField("changedClasses", report.changedClasses) { c -> writeChangedClass(j, c) }
            j.stringArrayField("unchangedClasses", report.unchangedClasses)
            j.field("addedClassesByPackage") {
                j.obj {
                    for ((pkg, count) in report.addedClassesByPackage) {
                        j.field(pkg, count)
                    }
                }
            }
        }
        return j.toString() + "\n"
    }

    private fun writeSummary(
        j: JsonWriter,
        s: ApiDiffSummary,
    ) {
        j.obj {
            j.field("lwjgl2ClassCount", s.lwjgl2ClassCount)
            j.field("lwjgl3ClassCount", s.lwjgl3ClassCount)
            j.field("removedClassCount", s.removedClassCount)
            j.field("changedClassCount", s.changedClassCount)
            j.field("unchangedClassCount", s.unchangedClassCount)
            j.field("addedClassCount", s.addedClassCount)
            j.field("removedConstructorCount", s.removedConstructorCount)
            j.field("removedMethodCount", s.removedMethodCount)
            j.field("signatureChangedMethodCount", s.signatureChangedMethodCount)
            j.field("modifierChangedMethodCount", s.modifierChangedMethodCount)
            j.field("removedFieldCount", s.removedFieldCount)
            j.field("typeChangedFieldCount", s.typeChangedFieldCount)
            j.field("changedFieldCount", s.changedFieldCount)
        }
    }

    private fun writeRemovedClass(
        j: JsonWriter,
        c: RemovedClass,
    ) {
        j.obj {
            j.field("name", c.name)
            j.field("kind", c.kind.name)
            j.field("superName", c.superName)
            j.stringArrayField("interfaces", c.interfaces)
            j.field("publicConstructorCount", c.publicConstructorCount)
            j.field("publicMethodCount", c.publicMethodCount)
            j.field("publicFieldCount", c.publicFieldCount)
            j.field("incomingRefCount", c.incomingRefCount)
        }
    }

    private fun writeChangedClass(
        j: JsonWriter,
        c: ChangedClass,
    ) {
        j.obj {
            j.field("name", c.name)
            j.field("kindChange") {
                if (c.kindChange == null) {
                    j.raw("null")
                } else {
                    j.obj {
                        j.field("before", c.kindChange.before.name)
                        j.field("after", c.kindChange.after.name)
                    }
                }
            }
            j.stringArrayField("modifierChanges", c.modifierChanges)
            j.stringArrayField("removedSupertypes", c.removedSupertypes)
            j.arrayField("removedConstructors", c.removedConstructors) { writeMethod(j, it) }
            j.arrayField("remainingConstructors", c.remainingConstructors) { writeMethod(j, it) }
            j.arrayField("removedMethods", c.removedMethods) { writeMethod(j, it) }
            j.arrayField("signatureChangedMethods", c.signatureChangedMethods) { m ->
                j.obj {
                    j.field("before") { writeMethod(j, m.before) }
                    j.arrayField("candidateOverloads", m.candidateOverloads) { writeMethod(j, it) }
                }
            }
            j.arrayField("modifierChangedMethods", c.modifierChangedMethods) { m ->
                j.obj {
                    j.field("before") { writeMethod(j, m.before) }
                    j.field("after") { writeMethod(j, m.after) }
                    j.stringArrayField("changes", m.changes)
                }
            }
            j.arrayField("removedFields", c.removedFields) { writeField(j, it) }
            j.arrayField("typeChangedFields", c.typeChangedFields) { f ->
                j.obj {
                    j.field("before") { writeField(j, f.before) }
                    j.arrayField("after", f.after) { writeField(j, it) }
                }
            }
            j.arrayField("changedFields", c.changedFields) { f ->
                j.obj {
                    j.field("before") { writeField(j, f.before) }
                    j.field("after") { writeField(j, f.after) }
                    j.stringArrayField("changes", f.changes)
                }
            }
        }
    }

    private fun writeMethod(
        j: JsonWriter,
        m: MethodEntry,
    ) {
        j.obj {
            j.field("name", m.name)
            j.field("desc", m.desc)
            j.field("readable", m.readable)
            j.field("isStatic", m.isStatic)
            j.field("visibility", m.visibility)
            j.field("owner", m.owner)
        }
    }

    private fun writeField(
        j: JsonWriter,
        f: FieldEntry,
    ) {
        j.obj {
            j.field("name", f.name)
            j.field("desc", f.desc)
            j.field("readableType", f.readableType)
            j.field("isStatic", f.isStatic)
            j.field("isFinal", f.isFinal)
            j.field("visibility", f.visibility)
            j.field("owner", f.owner)
            j.fieldAny("constantValue", f.constantValue)
        }
    }

    private fun formatMethodModifier(m: MethodEntry): String = if (m.isStatic) "${m.visibility} static " else "${m.visibility} "

    private fun formatFieldSignature(f: FieldEntry): String {
        val modifiers =
            buildList {
                add(f.visibility)
                if (f.isStatic) add("static")
                if (f.isFinal) add("final")
            }.joinToString(" ")
        return "$modifiers ${f.readableType} ${f.name}"
    }

    private fun dotName(internalName: String): String = internalName.replace('/', '.')

    private fun packageNameOf(internalName: String): String =
        internalName.substringBeforeLast('/', missingDelimiterValue = "(default)").replace('/', '.')

    private fun escapeCell(text: String): String = text.replace("|", "\\|")

    private class JsonWriter {
        private val sb = StringBuilder(8192)
        private var indent = 0

        fun obj(block: () -> Unit) {
            sb.append('{')
            indent += 2
            var first = true
            val before = sb.length
            val marker =
                FieldScope {
                    if (!first) sb.append(',')
                    first = false
                    sb.append('\n').appendIndent()
                }
            scopes.addLast(marker)
            block()
            scopes.removeLast()
            indent -= 2
            if (sb.length != before) {
                sb.append('\n').appendIndent()
            }
            sb.append('}')
        }

        private val scopes = ArrayDeque<FieldScope>()

        private class FieldScope(
            val beforeEntry: () -> Unit,
        )

        fun field(
            name: String,
            value: String?,
        ) {
            scopes.last().beforeEntry()
            appendString(name)
            sb.append(": ")
            if (value == null) sb.append("null") else appendString(value)
        }

        fun field(
            name: String,
            value: Int,
        ) {
            scopes.last().beforeEntry()
            appendString(name)
            sb.append(": ").append(value)
        }

        fun field(
            name: String,
            value: Boolean,
        ) {
            scopes.last().beforeEntry()
            appendString(name)
            sb.append(": ").append(value)
        }

        fun field(
            name: String,
            valueBlock: () -> Unit,
        ) {
            scopes.last().beforeEntry()
            appendString(name)
            sb.append(": ")
            valueBlock()
        }

        fun fieldAny(
            name: String,
            value: Any?,
        ) {
            scopes.last().beforeEntry()
            appendString(name)
            sb.append(": ")
            appendAny(value)
        }

        fun stringArrayField(
            name: String,
            items: List<String>,
        ) {
            arrayField(name, items) { appendString(it) }
        }

        fun <T> arrayField(
            name: String,
            items: List<T>,
            writeItem: (T) -> Unit,
        ) {
            scopes.last().beforeEntry()
            appendString(name)
            sb.append(": ")
            if (items.isEmpty()) {
                sb.append("[]")
                return
            }
            sb.append('[')
            indent += 2
            items.forEachIndexed { idx, item ->
                if (idx > 0) sb.append(',')
                sb.append('\n').appendIndent()
                writeItem(item)
            }
            indent -= 2
            sb.append('\n').appendIndent().append(']')
        }

        fun raw(literal: String) {
            sb.append(literal)
        }

        private fun appendAny(value: Any?) {
            when (value) {
                null -> sb.append("null")
                is Boolean -> sb.append(value)
                is Int, is Long, is Short, is Byte -> sb.append(value.toString())
                is Float -> if (value.isFinite()) sb.append(value.toString()) else appendString(value.toString())
                is Double -> if (value.isFinite()) sb.append(value.toString()) else appendString(value.toString())
                else -> appendString(value.toString())
            }
        }

        private fun appendString(value: String) {
            sb.append('"')
            for (ch in value) {
                when (ch) {
                    '"' -> {
                        sb.append("\\\"")
                    }

                    '\\' -> {
                        sb.append("\\\\")
                    }

                    '\b' -> {
                        sb.append("\\b")
                    }

                    '\u000C' -> {
                        sb.append("\\f")
                    }

                    '\n' -> {
                        sb.append("\\n")
                    }

                    '\r' -> {
                        sb.append("\\r")
                    }

                    '\t' -> {
                        sb.append("\\t")
                    }

                    else -> {
                        if (ch.code < 0x20) {
                            sb.append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                        } else {
                            sb.append(ch)
                        }
                    }
                }
            }
            sb.append('"')
        }

        private fun StringBuilder.appendIndent(): StringBuilder {
            repeat(indent) { append(' ') }
            return this
        }

        override fun toString(): String = sb.toString()
    }
}
