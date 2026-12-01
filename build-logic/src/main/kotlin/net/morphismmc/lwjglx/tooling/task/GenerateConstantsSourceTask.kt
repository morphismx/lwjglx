package net.morphismmc.lwjglx.tooling.task

import net.morphismmc.lwjglx.tooling.LWJGL2BaselineInputs
import net.morphismmc.lwjglx.tooling.LWJGL2BaselineTask
import net.morphismmc.lwjglx.tooling.LWJGLClassGraphs
import net.morphismmc.lwjglx.tooling.support.BytecodeSupport
import net.morphismmc.lwjglx.tooling.support.JavaLiteralFormatter
import net.morphismmc.lwjglx.tooling.support.LWJGLMigrationRegistry
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.services.ServiceReference
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Nested
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.objectweb.asm.tree.FieldNode
import java.io.File

/**
 * Generates read-only LWJGL 2 lookup constant classes under `net.morphismmc.lwjglx.generated.*`
 * for internal consumption by `:core` (preventing any reverse dependency from `:core` onto `:shim`).
 */
@CacheableTask
abstract class GenerateConstantsSourceTask :
    DefaultTask(),
    LWJGL2BaselineTask {
    @get:Nested
    abstract override val lwjgl2Baseline: LWJGL2BaselineInputs

    @get:ServiceReference(LWJGLClassGraphs.SERVICE_NAME)
    abstract val classGraphs: Property<LWJGLClassGraphs>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val outRoot = outputDir.get().asFile
        outRoot.deleteRecursively()
        val pkgDir = File(outRoot, TARGET_PACKAGE.replace('.', '/'))
        pkgDir.mkdirs()

        File(pkgDir, "package-info.java").writeText(
            buildString {
                appendLine("@NullMarked")
                appendLine("package $TARGET_PACKAGE;")
                appendLine()
                appendLine("import org.jspecify.annotations.NullMarked;")
            },
            Charsets.UTF_8,
        )

        val lwjgl2 = classGraphs.get().lwjgl2
        val sources = LWJGLMigrationRegistry.CONSTANT_SOURCE_CLASSES
        var totalConstants = 0
        for ((lwjgl2Internal, targetSimpleName) in sources) {
            val node = lwjgl2.nodes[lwjgl2Internal] ?: continue
            val constants =
                node.fields
                    .orEmpty()
                    .filter { BytecodeSupport.isPublicCompileConstantField(it) }
                    .sortedBy { it.name }
            totalConstants += constants.size
            val source = renderConstantClass(targetSimpleName, lwjgl2Internal, constants)
            File(pkgDir, "$targetSimpleName.java").writeText(source, Charsets.UTF_8)
        }

        logger.lifecycle(
            "Generated {} constant holder class(es) ({} constants) in {}",
            sources.size,
            totalConstants,
            pkgDir.path,
        )
    }

    private fun renderConstantClass(
        simpleName: String,
        sourceInternalName: String,
        constants: List<FieldNode>,
    ): String =
        buildString {
            appendLine("package $TARGET_PACKAGE;")
            appendLine()
            appendLine("/** Generated read-only LWJGL 2 constants mirrored from {@code ${sourceInternalName.replace('/', '.')}}. */")
            appendLine("public final class $simpleName {")
            for (f in constants) {
                val (javaType, literal) = JavaLiteralFormatter.formatConstant(f.desc, f.value) ?: continue
                appendLine("    public static final $javaType ${f.name} = $literal;")
            }
            appendLine()
            appendLine("    private $simpleName() {}")
            appendLine("}")
        }

    companion object {
        const val TARGET_PACKAGE = "net.morphismmc.lwjglx.generated"
    }
}
