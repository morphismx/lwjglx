package net.morphismmc.lwjglx.tooling.support

import org.gradle.api.file.FileCollection
import org.gradle.process.ExecOperations
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Unified `JavaExec` bridge invoking `:patch-tool` `cli` SourceSet (`PatchToolCli`) using Picocli
 * `@argfile` expansion (avoiding Windows command-line length limits).
 */
object PatchToolCliRunner {
    const val MAIN_CLASS = "net.morphismmc.lwjglx.patchtool.cli.PatchToolCli"

    data class VerifyCtorsResult(
        val exitCode: Int,
        val stderr: String,
    ) {
        val succeeded: Boolean get() = exitCode == 0
    }

    fun bake(
        execOperations: ExecOperations,
        cliClasspath: FileCollection,
        specFile: File,
        outputDir: File,
        apiAnnotationDesc: String,
    ) {
        execOperations.javaexec {
            classpath(cliClasspath)
            mainClass.set(MAIN_CLASS)
            args(
                "bake",
                "--output-dir",
                outputDir.absolutePath,
                "--api-annotation-desc",
                apiAnnotationDesc,
                "--spec",
                specFile.absolutePath,
            )
        }
    }

    fun merge(
        execOperations: ExecOperations,
        cliClasspath: FileCollection,
        tempDir: File,
        bakedDir: File,
        outputDir: File,
        inputs: List<File>,
        supers: List<File> = emptyList(),
    ) {
        val argsFile =
            writeArgFile(tempDir, "merge-patches.args") {
                appendLine("--baked-dir ${quotePath(bakedDir)}")
                appendLine("--output-dir ${quotePath(outputDir)}")
                for (input in inputs.filter { it.exists() }.sortedBy { it.invariantSeparatorsPath }) {
                    appendLine("--input ${quotePath(input)}")
                }
                for (sup in supers.filter { it.exists() }.sortedBy { it.invariantSeparatorsPath }) {
                    appendLine("--super ${quotePath(sup)}")
                }
            }

        execOperations.javaexec {
            classpath(cliClasspath)
            mainClass.set(MAIN_CLASS)
            args("merge", "@${argsFile.absolutePath}")
        }
    }

    fun patchJars(
        execOperations: ExecOperations,
        cliClasspath: FileCollection,
        tempDir: File,
        bakedDir: File,
        outputDir: File,
        inputJars: List<File>,
        superPaths: List<File>,
        noticeFile: File?,
    ) {
        val argsFile =
            writeArgFile(tempDir, "patch-jars.args") {
                appendLine("--baked-dir ${quotePath(bakedDir)}")
                appendLine("--output-dir ${quotePath(outputDir)}")
                noticeFile?.takeIf { it.isFile }?.let {
                    appendLine("--notice ${quotePath(it)}")
                }
                for (jar in inputJars.filter { it.isFile && it.name.endsWith(".jar") }.sortedBy { it.name }) {
                    appendLine("--input-jar ${quotePath(jar)}")
                }
                for (sup in superPaths.filter { it.exists() }.sortedBy { it.absolutePath }) {
                    appendLine("--super ${quotePath(sup)}")
                }
            }

        execOperations.javaexec {
            classpath(cliClasspath)
            mainClass.set(MAIN_CLASS)
            args("patch-jars", "@${argsFile.absolutePath}")
        }
    }

    fun verifyCtors(
        execOperations: ExecOperations,
        cliClasspath: FileCollection,
        tempDir: File,
        patchFiles: List<File>,
    ): VerifyCtorsResult {
        if (patchFiles.isEmpty()) return VerifyCtorsResult(exitCode = 0, stderr = "")
        val argsFile =
            writeArgFile(tempDir, "verify-ctors.args") {
                for (file in patchFiles) {
                    appendLine("--patch ${quotePath(file)}")
                }
            }
        val stderrBuf = ByteArrayOutputStream()
        val result =
            execOperations.javaexec {
                classpath(cliClasspath)
                mainClass.set(MAIN_CLASS)
                args("verify-ctors", "@${argsFile.absolutePath}")
                errorOutput = stderrBuf
                isIgnoreExitValue = true
            }
        return VerifyCtorsResult(
            exitCode = result.exitValue,
            stderr = stderrBuf.toString(Charsets.UTF_8).trim(),
        )
    }

    private fun writeArgFile(
        tempDir: File,
        fileName: String,
        configure: StringBuilder.() -> Unit,
    ): File {
        val file = File(tempDir, fileName)
        file.parentFile.mkdirs()
        file.writeText(buildString(configure), Charsets.UTF_8)
        return file
    }

    private fun quotePath(file: File): String = "\"${file.absoluteFile.invariantSeparatorsPath}\""
}
