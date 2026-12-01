package net.morphismmc.lwjglx.tooling.patch

import net.morphismmc.lwjglx.tooling.generate.ApiAnnotationSupport
import net.morphismmc.lwjglx.tooling.graph.ClassGraph
import org.objectweb.asm.ClassReader
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import org.objectweb.asm.tree.AnnotationNode
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.MethodNode
import java.io.File
import java.util.TreeMap

/**
 * Shared `@Patch` metadata constants, `raw-patches.index` codec, and `bake-patches.spec` builder
 * decoupling patch generation, verification, and baking tasks.
 */
object PatchIndex {
    const val PATCH_ANN_DESC = "Lnet/morphismmc/lwjglx/patchtool/Patch;"
    const val REPLACE_ANN_DESC = "Lnet/morphismmc/lwjglx/patchtool/Replace;"
    const val PATCH_CTOR_ANN_DESC = "Lnet/morphismmc/lwjglx/patchtool/PatchConstructor;"

    data class RawPatchEntry(
        val targetInternalName: String,
        val restoredSuperName: String?,
        val orderedPatchClasses: List<String>,
    )

    fun renderRawIndex(entries: Collection<RawPatchEntry>): String =
        buildString {
            appendLine("# targetInternalName<TAB>restoredSuperName<TAB>comma-separated ordered patch internal names (MANUAL first)")
            for (entry in entries.sortedBy { it.targetInternalName }) {
                append(entry.targetInternalName)
                append('\t')
                append(entry.restoredSuperName.orEmpty())
                append('\t')
                appendLine(entry.orderedPatchClasses.joinToString(","))
            }
        }

    fun parseRawIndex(text: String): List<RawPatchEntry> {
        val out = ArrayList<RawPatchEntry>()
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val parts = line.split('\t')
            require(parts.size >= 3) { "Malformed raw-patches.index line: $line" }
            val target = parts[0].trim()
            val restored = parts[1].trim().ifEmpty { null }
            val patches = parts[2].split(',').map { it.trim() }.filter { it.isNotEmpty() }
            out += RawPatchEntry(target, restored, patches)
        }
        return out
    }

    fun readPatchTarget(node: ClassNode): String? = findPatchTarget(node.invisibleAnnotations) ?: findPatchTarget(node.visibleAnnotations)

    fun isReplaceMethod(method: MethodNode): Boolean =
        hasAnnotation(method.invisibleAnnotations, REPLACE_ANN_DESC) ||
            hasAnnotation(method.visibleAnnotations, REPLACE_ANN_DESC)

    fun isPatchConstructor(method: MethodNode): Boolean =
        hasAnnotation(method.invisibleAnnotations, PATCH_CTOR_ANN_DESC) ||
            hasAnnotation(method.visibleAnnotations, PATCH_CTOR_ANN_DESC)

    fun hasAnnotation(
        annotations: List<AnnotationNode>?,
        desc: String,
    ): Boolean = annotations?.any { it.desc == desc } == true

    /**
     * Renders a `bake-patches.spec` file for `PatchToolCli bake`, pairing each target's ordered
     * patch `.class` files with dual-version `@LWJGL2Api` member provenance from [lwjgl2].
     */
    fun renderBakeSpec(
        rawEntries: List<RawPatchEntry>,
        classFilesByName: Map<String, File>,
        lwjgl2: ClassGraph,
    ): String =
        buildString {
            for (entry in rawEntries) {
                val target = entry.targetInternalName
                appendLine("TARGET\t$target\t${entry.restoredSuperName.orEmpty()}")

                val memberVersions = TreeMap<String, List<String>>()
                for (patchClass in entry.orderedPatchClasses) {
                    val file =
                        classFilesByName[patchClass]
                            ?: error("Missing patch class file for baking: $patchClass (target=$target)")
                    appendLine("PATCH\t${file.absolutePath}")

                    val node = ClassNode(Opcodes.ASM9)
                    ClassReader(file.readBytes()).accept(node, ClassReader.SKIP_CODE or ClassReader.SKIP_DEBUG)

                    node.fields?.forEach { f ->
                        if (ApiAnnotationSupport.isPublicOrProtectedApi(f.access)) {
                            val versions = lwjgl2.originsOfField(target, f.name, f.desc)
                            if (versions.isNotEmpty()) {
                                memberVersions["${f.name}:${f.desc}"] = versions
                            }
                        }
                    }
                    node.methods?.forEach { m ->
                        if (m.name != "<clinit>" && ApiAnnotationSupport.isPublicOrProtectedApi(m.access)) {
                            val versions = lwjgl2.originsOfMethod(target, m.name, m.desc)
                            if (versions.isNotEmpty()) {
                                memberVersions["${m.name}${m.desc}"] = versions
                            }
                        }
                    }
                }

                for ((memberKey, versions) in memberVersions) {
                    appendLine("VERSION\t$memberKey\t${versions.joinToString(",")}")
                }
                appendLine("END")
            }
        }

    private fun findPatchTarget(annotations: List<AnnotationNode>?): String? {
        if (annotations == null) return null
        for (ann in annotations) {
            if (ann.desc != PATCH_ANN_DESC || ann.values == null) continue
            var i = 0
            while (i + 1 < ann.values.size) {
                if (ann.values[i] == "value") {
                    val v = ann.values[i + 1]
                    if (v is Type) return v.internalName
                    if (v is String) return v.replace('.', '/')
                }
                i += 2
            }
        }
        return null
    }
}
