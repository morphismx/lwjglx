package net.morphismmc.lwjglx.tooling.verify

import net.morphismmc.lwjglx.tooling.LWJGL3TargetTask
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import java.io.File
import java.util.jar.JarFile

/**
 * Verifies that every LWJGL 3 jar on [lwjgl3ApiClasspath] is neither package-sealed (`Sealed: true`
 * in `MANIFEST.MF` main attributes or `org/lwjgl/` entries) nor digitally signed
 * (`.SF`, `.DSA`, `.RSA`, or `.EC` files in `META-INF`), ensuring split-package shims in
 * `org.lwjgl.**` are safe to load on the classpath.
 */
@CacheableTask
abstract class CheckSplitPackageTask :
    DefaultTask(),
    LWJGL3TargetTask {
    abstract override val lwjgl3ApiClasspath: ConfigurableFileCollection

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    @TaskAction
    fun check() {
        val jars = lwjgl3ApiClasspath.files.filter { it.isFile && it.name.endsWith(".jar") }.sortedBy { it.name }
        val violations = ArrayList<String>()
        val report = StringBuilder()
        report.appendLine("# LWJGL 3 Split-Package Eligibility Check")
        report.appendLine("Scanned jars: ${jars.size}")
        report.appendLine()

        for (jarFile in jars) {
            val jarViolations = inspectJar(jarFile)
            if (jarViolations.isEmpty()) {
                report.appendLine("[OK] ${jarFile.name}")
            } else {
                report.appendLine("[FAIL] ${jarFile.name}")
                for (v in jarViolations) {
                    report.appendLine("  - $v")
                    violations += "${jarFile.name}: $v"
                }
            }
        }

        val outFile = reportFile.get().asFile
        outFile.parentFile.mkdirs()
        outFile.writeText(report.toString(), Charsets.UTF_8)

        if (violations.isNotEmpty()) {
            throw GradleException(
                "LWJGL 3 split-package check failed (${violations.size} violation(s)):\n" +
                    violations.joinToString("\n") { "  - $it" },
            )
        }
        logger.lifecycle("Split-package check passed for {} LWJGL 3 jar(s). Report: {}", jars.size, outFile.path)
    }

    private fun inspectJar(file: File): List<String> {
        val issues = ArrayList<String>()
        JarFile(file, false).use { jar ->
            val manifest = jar.manifest
            if (manifest != null) {
                val mainSealed = manifest.mainAttributes.getValue("Sealed")
                if (mainSealed != null && mainSealed.equals("true", ignoreCase = true)) {
                    issues += "META-INF/MANIFEST.MF declares main attribute Sealed: $mainSealed"
                }
                for ((entryName, attrs) in manifest.entries) {
                    val entrySealed = attrs.getValue("Sealed")
                    if (entrySealed != null &&
                        entrySealed.equals("true", ignoreCase = true) &&
                        entryName.startsWith("org/lwjgl")
                    ) {
                        issues += "META-INF/MANIFEST.MF entry '$entryName' declares Sealed: $entrySealed"
                    }
                }
            }
            for (entry in jar.entries()) {
                if (entry.isDirectory) continue
                val upper = entry.name.uppercase()
                if (upper.startsWith("META-INF/") && upper.indexOf('/', "META-INF/".length) < 0) {
                    if (SIGNATURE_EXTENSIONS.any { upper.endsWith(it) }) {
                        issues += "Jar is digitally signed: ${entry.name}"
                    }
                }
            }
        }
        return issues
    }

    companion object {
        private val SIGNATURE_EXTENSIONS = listOf(".SF", ".DSA", ".RSA", ".EC")
    }
}
