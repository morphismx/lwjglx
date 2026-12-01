package net.morphismmc.lwjglx.tooling.support

import net.morphismmc.lwjglx.tooling.plan.CallGuard
import net.morphismmc.lwjglx.tooling.plan.CallPlan

/**
 * Typed data contract and zero-dependency JSON codec for `planned-conversions.json`, shared by
 * `:patch:generatePatches` (producer) and future `:patch:verifyConversions` (consumer).
 */
enum class ConversionStatus {
    PLANNED,
    MANUAL,
    AMBIGUOUS,
    UNPLANNABLE,
}

data class ConversionStepRecord(
    val conversion: String,
    val sourceIndices: List<Int>,
    val targetIndices: List<Int>,
    val nullable: Boolean,
    val elementWidth: Int,
    val targetNativeTypes: List<String?>,
)

data class ConversionEntry(
    val sourceOwner: String,
    val sourceName: String,
    val sourceDesc: String,
    val status: ConversionStatus,
    val targetOwner: String? = null,
    val targetName: String? = null,
    val targetDesc: String? = null,
    val insertedParams: Int? = null,
    val returnConversion: String? = null,
    val slotRanks: List<String> = emptyList(),
    val paramSteps: List<ConversionStepRecord> = emptyList(),
    val guards: List<String> = emptyList(),
    val reason: String? = null,
)

data class ConversionSummary(
    val total: Int,
    val planned: Int,
    val manual: Int,
    val ambiguous: Int,
    val unplannable: Int,
)

data class ConversionReport(
    val summary: ConversionSummary,
    val entries: List<ConversionEntry>,
) {
    companion object {
        fun of(entries: List<ConversionEntry>): ConversionReport =
            ConversionReport(
                summary =
                    ConversionSummary(
                        total = entries.size,
                        planned = entries.count { it.status == ConversionStatus.PLANNED },
                        manual = entries.count { it.status == ConversionStatus.MANUAL },
                        ambiguous = entries.count { it.status == ConversionStatus.AMBIGUOUS },
                        unplannable = entries.count { it.status == ConversionStatus.UNPLANNABLE },
                    ),
                entries = entries,
            )
    }
}

object PlannedConversionsCodec {
    fun plannedEntry(
        sourceOwner: String,
        sourceName: String,
        sourceDesc: String,
        plan: CallPlan,
    ): ConversionEntry =
        ConversionEntry(
            sourceOwner = sourceOwner,
            sourceName = sourceName,
            sourceDesc = sourceDesc,
            status = ConversionStatus.PLANNED,
            targetOwner = plan.target.owner,
            targetName = plan.target.name,
            targetDesc = plan.target.desc,
            insertedParams = plan.specificity.insertedParams,
            returnConversion = plan.returnPlan.kind,
            slotRanks = plan.specificity.slots.map { it.rank.name },
            paramSteps =
                plan.paramSteps.map { step ->
                    ConversionStepRecord(
                        conversion = step.kind,
                        sourceIndices = step.sourceIndices,
                        targetIndices = step.targetIndices,
                        nullable = step.nullable,
                        elementWidth = step.elementWidth,
                        targetNativeTypes = step.targetNativeTypes,
                    )
                },
            guards =
                plan.guards.map { guard ->
                    when (guard) {
                        is CallGuard.BufferBounds -> "BUFFER_BOUNDS(${guard.sourceParamIndex},${guard.minCount})"
                        is CallGuard.KeepBufferRef -> "KEEP_BUFFER_REF(${guard.sourceParamIndex},${guard.slot})"
                    }
                },
        )

    fun encode(report: ConversionReport): String =
        buildString {
            val s = report.summary
            appendLine("{")
            appendLine("  \"summary\": {")
            appendLine("    \"total\": ${s.total},")
            appendLine("    \"planned\": ${s.planned},")
            appendLine("    \"manual\": ${s.manual},")
            appendLine("    \"ambiguous\": ${s.ambiguous},")
            appendLine("    \"unplannable\": ${s.unplannable}")
            appendLine("  },")
            appendLine("  \"entries\": [")
            for ((idx, entry) in report.entries.withIndex()) {
                appendLine("    {")
                appendLine("      \"sourceOwner\": \"${escapeJson(entry.sourceOwner)}\",")
                appendLine("      \"sourceName\": \"${escapeJson(entry.sourceName)}\",")
                appendLine("      \"sourceDesc\": \"${escapeJson(entry.sourceDesc)}\",")
                append("      \"status\": \"${entry.status.name}\"")
                if (entry.status == ConversionStatus.PLANNED && entry.targetOwner != null) {
                    appendLine(",")
                    appendLine("      \"targetOwner\": \"${escapeJson(entry.targetOwner)}\",")
                    appendLine("      \"targetName\": \"${escapeJson(entry.targetName.orEmpty())}\",")
                    appendLine("      \"targetDesc\": \"${escapeJson(entry.targetDesc.orEmpty())}\",")
                    appendLine("      \"insertedParams\": ${entry.insertedParams ?: 0},")
                    appendLine("      \"returnConversion\": \"${escapeJson(entry.returnConversion.orEmpty())}\",")
                    appendLine(
                        "      \"slotRanks\": [${entry.slotRanks.joinToString(", ") { "\"${escapeJson(it)}\"" }}],",
                    )
                    append("      \"paramSteps\": [")
                    for ((si, step) in entry.paramSteps.withIndex()) {
                        if (si > 0) append(", ")
                        append("{\"conversion\":\"${escapeJson(step.conversion)}\",")
                        append("\"sourceIndices\":${step.sourceIndices},")
                        append("\"targetIndices\":${step.targetIndices},")
                        append("\"nullable\":${step.nullable},")
                        append("\"elementWidth\":${step.elementWidth},")
                        append("\"targetNativeTypes\":[")
                        append(
                            step.targetNativeTypes.joinToString(",") { native ->
                                native?.let { "\"${escapeJson(it)}\"" } ?: "null"
                            },
                        )
                        append("]}")
                    }
                    appendLine("],")
                    append("      \"guards\": [")
                    append(entry.guards.joinToString(", ") { "\"${escapeJson(it)}\"" })
                    appendLine("]")
                } else if (entry.reason != null) {
                    appendLine(",")
                    appendLine("      \"reason\": \"${escapeJson(entry.reason)}\"")
                } else {
                    appendLine()
                }
                append("    }")
                if (idx + 1 < report.entries.size) append(',')
                appendLine()
            }
            appendLine("  ]")
            appendLine("}")
        }

    @Suppress("UNCHECKED_CAST")
    fun decode(json: String): ConversionReport {
        val root = JsonParser(json).parseObject()
        val summaryMap = root["summary"] as Map<String, Any?>
        val summary =
            ConversionSummary(
                total = (summaryMap["total"] as Number).toInt(),
                planned = (summaryMap["planned"] as Number).toInt(),
                manual = (summaryMap["manual"] as Number).toInt(),
                ambiguous = (summaryMap["ambiguous"] as Number).toInt(),
                unplannable = (summaryMap["unplannable"] as Number).toInt(),
            )
        val rawEntries = root["entries"] as List<Map<String, Any?>>
        val entries =
            rawEntries.map { obj ->
                val rawSteps = obj["paramSteps"] as? List<Map<String, Any?>> ?: emptyList()
                val steps =
                    rawSteps.map { step ->
                        ConversionStepRecord(
                            conversion = step["conversion"] as String,
                            sourceIndices = (step["sourceIndices"] as List<Number>).map { it.toInt() },
                            targetIndices = (step["targetIndices"] as List<Number>).map { it.toInt() },
                            nullable = step["nullable"] as Boolean,
                            elementWidth = (step["elementWidth"] as Number).toInt(),
                            targetNativeTypes = (step["targetNativeTypes"] as List<String?>),
                        )
                    }
                ConversionEntry(
                    sourceOwner = obj["sourceOwner"] as String,
                    sourceName = obj["sourceName"] as String,
                    sourceDesc = obj["sourceDesc"] as String,
                    status = ConversionStatus.valueOf(obj["status"] as String),
                    targetOwner = obj["targetOwner"] as? String,
                    targetName = obj["targetName"] as? String,
                    targetDesc = obj["targetDesc"] as? String,
                    insertedParams = (obj["insertedParams"] as? Number)?.toInt(),
                    returnConversion = obj["returnConversion"] as? String,
                    slotRanks = (obj["slotRanks"] as? List<String>).orEmpty(),
                    paramSteps = steps,
                    guards = (obj["guards"] as? List<String>).orEmpty(),
                    reason = obj["reason"] as? String,
                )
            }
        return ConversionReport(summary = summary, entries = entries)
    }

    private fun escapeJson(raw: String): String =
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

    private class JsonParser(
        private val input: String,
    ) {
        private var pos = 0

        fun parseObject(): Map<String, Any?> {
            skipWhitespace()
            expect('{')
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek() == '}') {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                val key = parseString()
                skipWhitespace()
                expect(':')
                val value = parseValue()
                map[key] = value
                skipWhitespace()
                when (peek()) {
                    ',' -> {
                        pos++
                    }

                    '}' -> {
                        pos++
                        return map
                    }

                    else -> {
                        error("Expected ',' or '}' at position $pos")
                    }
                }
            }
        }

        private fun parseArray(): List<Any?> {
            expect('[')
            val list = ArrayList<Any?>()
            skipWhitespace()
            if (peek() == ']') {
                pos++
                return list
            }
            while (true) {
                list += parseValue()
                skipWhitespace()
                when (peek()) {
                    ',' -> {
                        pos++
                    }

                    ']' -> {
                        pos++
                        return list
                    }

                    else -> {
                        error("Expected ',' or ']' at position $pos")
                    }
                }
            }
        }

        private fun parseValue(): Any? {
            skipWhitespace()
            return when (val ch = peek()) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> error("Unexpected character '$ch' at position $pos")
            }
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < input.length) {
                val ch = input[pos++]
                if (ch == '"') return sb.toString()
                if (ch == '\\') {
                    check(pos < input.length) { "Unterminated escape sequence at end of JSON" }
                    when (val esc = input[pos++]) {
                        '"' -> {
                            sb.append('"')
                        }

                        '\\' -> {
                            sb.append('\\')
                        }

                        '/' -> {
                            sb.append('/')
                        }

                        'n' -> {
                            sb.append('\n')
                        }

                        'r' -> {
                            sb.append('\r')
                        }

                        't' -> {
                            sb.append('\t')
                        }

                        'b' -> {
                            sb.append('\b')
                        }

                        'f' -> {
                            sb.append('\u000C')
                        }

                        'u' -> {
                            val hex = input.substring(pos, pos + 4)
                            pos += 4
                            sb.append(hex.toInt(16).toChar())
                        }

                        else -> {
                            error("Invalid JSON escape '\\$esc' at position $pos")
                        }
                    }
                } else {
                    sb.append(ch)
                }
            }
            error("Unterminated JSON string")
        }

        private fun parseNumber(): Number {
            val start = pos
            if (pos < input.length && input[pos] == '-') pos++
            while (pos < input.length && input[pos] in '0'..'9') pos++
            val token = input.substring(start, pos)
            return token.toLong()
        }

        private fun <T> parseLiteral(
            expected: String,
            value: T,
        ): T {
            check(input.startsWith(expected, pos)) { "Expected '$expected' at position $pos" }
            pos += expected.length
            return value
        }

        private fun skipWhitespace() {
            while (pos < input.length && input[pos].isWhitespace()) pos++
        }

        private fun peek(): Char {
            check(pos < input.length) { "Unexpected end of JSON input" }
            return input[pos]
        }

        private fun expect(ch: Char) {
            check(pos < input.length && input[pos] == ch) { "Expected '$ch' at position $pos" }
            pos++
        }
    }
}
