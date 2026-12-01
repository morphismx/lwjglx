package net.morphismmc.lwjglx.tooling.verify

import java.io.File
import java.util.TreeSet

data class AnnotationPolicyResult(
    val filesScanned: Int,
    val nullMarkedPackagesChecked: Int,
    val violations: List<String>,
)

/**
 * Pure Gradle-free static checker enforcing JSpecify/JetBrains annotation separation,
 * `@NullMarked package-info.java` coverage on owned production modules, and absence of
 * `package-info.java` under split `org.lwjgl.*` source roots.
 */
object AnnotationPolicyChecker {
    private val FORBIDDEN_JETBRAINS_NULLABILITY =
        Regex("""\borg\.jetbrains\.annotations\.(Nullable|NotNull)\b""")
    private val FORBIDDEN_JETBRAINS_WILDCARD =
        Regex("""\bimport\s+org\.jetbrains\.annotations\.\*\s*;""")
    private val NULL_MARKED_IMPORT =
        Regex("""\bimport\s+org\.jspecify\.annotations\.NullMarked\s*;""")
    private val NULL_MARKED_ANNOTATION =
        Regex("""@(?:org\.jspecify\.annotations\.)?NullMarked\b""")

    fun check(
        allJavaFiles: Collection<File>,
        nullMarkedSourceRoots: Collection<File>,
        lwjglSourceRoots: Collection<File>,
        rootDir: File,
    ): AnnotationPolicyResult {
        val violations = ArrayList<String>()
        val sortedFiles = allJavaFiles.filter { it.isFile && it.name.endsWith(".java") }.sortedBy { it.invariantSeparatorsPath }

        for (file in sortedFiles) {
            val rel = relativePath(rootDir, file)
            val lines = file.readLines(Charsets.UTF_8)
            for ((index, rawLine) in lines.withIndex()) {
                val line = stripLineComment(rawLine)
                if (FORBIDDEN_JETBRAINS_NULLABILITY.containsMatchIn(line)) {
                    violations += "$rel:${index + 1}: Forbidden JetBrains nullability annotation (use org.jspecify.annotations.*)"
                }
                if (FORBIDDEN_JETBRAINS_WILDCARD.containsMatchIn(line)) {
                    violations += "$rel:${index + 1}: Forbidden wildcard import 'org.jetbrains.annotations.*'"
                }
            }
        }

        val checkedPackages = TreeSet<String>()
        for (sourceRoot in nullMarkedSourceRoots.filter { it.isDirectory }.sortedBy { it.invariantSeparatorsPath }) {
            val packageDirs =
                sourceRoot
                    .walkTopDown()
                    .filter { it.isFile && it.name.endsWith(".java") }
                    .mapNotNull { it.parentFile }
                    .toCollection(LinkedHashSet())
            for (pkgDir in packageDirs.sortedBy { it.invariantSeparatorsPath }) {
                val relDir = relativePath(rootDir, pkgDir)
                checkedPackages += relDir
                val pkgInfo = File(pkgDir, "package-info.java")
                if (!pkgInfo.isFile) {
                    violations += "$relDir: Missing @NullMarked package-info.java"
                } else {
                    val content = pkgInfo.readText(Charsets.UTF_8)
                    val hasAnnotation = NULL_MARKED_ANNOTATION.containsMatchIn(content)
                    val isQualifiedOrImported =
                        content.contains("@org.jspecify.annotations.NullMarked") ||
                            NULL_MARKED_IMPORT.containsMatchIn(content)
                    if (!hasAnnotation || !isQualifiedOrImported) {
                        violations +=
                            "${relativePath(
                                rootDir,
                                pkgInfo,
                            )}: package-info.java must be annotated with org.jspecify.annotations.NullMarked"
                    }
                }
            }
        }

        for (sourceRoot in lwjglSourceRoots.filter { it.isDirectory }.sortedBy { it.invariantSeparatorsPath }) {
            val lwjglDir = File(sourceRoot, "org/lwjgl")
            if (!lwjglDir.isDirectory) continue
            for (pkgInfo in lwjglDir.walkTopDown().filter { it.isFile && it.name == "package-info.java" }) {
                violations += "${relativePath(rootDir, pkgInfo)}: package-info.java is forbidden under org/lwjgl/**"
            }
        }

        return AnnotationPolicyResult(
            filesScanned = sortedFiles.size,
            nullMarkedPackagesChecked = checkedPackages.size,
            violations = violations,
        )
    }

    fun renderReport(result: AnnotationPolicyResult): String =
        buildString {
            appendLine("# LWJGLX Annotation Policy Check")
            appendLine("Java files scanned: ${result.filesScanned}")
            appendLine("@NullMarked production packages checked: ${result.nullMarkedPackagesChecked}")
            appendLine("Violations: ${result.violations.size}")
            appendLine()
            if (result.violations.isEmpty()) {
                appendLine("[OK] All annotation isolation and @NullMarked rules passed.")
            } else {
                appendLine("[FAIL] Violations:")
                for (v in result.violations) {
                    appendLine("  - $v")
                }
            }
        }

    private fun relativePath(
        rootDir: File,
        file: File,
    ): String =
        try {
            file.relativeTo(rootDir).invariantSeparatorsPath
        } catch (_: IllegalArgumentException) {
            file.invariantSeparatorsPath
        }

    private fun stripLineComment(line: String): String {
        val idx = line.indexOf("//")
        return if (idx >= 0) line.substring(0, idx) else line
    }
}
