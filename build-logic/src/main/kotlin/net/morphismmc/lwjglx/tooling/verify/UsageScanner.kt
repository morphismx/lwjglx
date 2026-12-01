package net.morphismmc.lwjglx.tooling.verify

import net.morphismmc.lwjglx.tooling.graph.ClassGraph
import net.morphismmc.lwjglx.tooling.graph.EffectiveGraph
import net.morphismmc.lwjglx.tooling.graph.MemberSig
import net.morphismmc.lwjglx.tooling.graph.TypeResolver
import net.morphismmc.lwjglx.tooling.support.BytecodeSupport
import org.objectweb.asm.ClassReader
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import org.objectweb.asm.tree.AnnotationNode
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.FieldInsnNode
import org.objectweb.asm.tree.MethodInsnNode
import java.io.File
import java.util.TreeMap
import java.util.jar.JarFile

enum class UsageStatus {
    SUPPORTED,
    STUB,
    GAP,
}

data class UsageRecord(
    val kind: String,
    val target: String,
    val status: UsageStatus,
    val count: Int,
)

data class UsageScanResult(
    val jarsScanned: List<String>,
    val classesScanned: Int,
    val records: List<UsageRecord>,
) {
    fun countByStatus(status: UsageStatus): Int = records.count { it.status == status }
}

/**
 * Pure Gradle-free external mod JAR scanner measuring constant-pool class references, bytecode
 * method/field invocations, and `@Mixin` targets under `org.lwjgl.*` against [EffectiveGraph].
 */
object UsageScanner {
    private const val CONSTANT_CLASS = 7
    private const val MIXIN_DESC = "Lorg/spongepowered/asm/mixin/Mixin;"

    fun scan(
        jarFiles: Collection<File>,
        effective: EffectiveGraph,
        lwjgl3Baseline: ClassGraph? = null,
        externalGraph: ClassGraph? = null,
    ): UsageScanResult {
        val effGraph = effective.graph
        val typeResolver = TypeResolver(effGraph)
        val stubClasses = VerificationSupport.detectGeneratedStubClasses(effective)
        val stubMethods = StubVerifier.verify(effective, emptySet(), lwjgl3Baseline).actualStubs

        val classCounts = TreeMap<String, Int>()
        val methodCounts = TreeMap<String, Int>()
        val fieldCounts = TreeMap<String, Int>()
        val mixinCounts = TreeMap<String, Int>()
        val scannedJars = ArrayList<String>()
        var classesScanned = 0

        for (file in jarFiles.filter { it.isFile }.sortedBy { it.invariantSeparatorsPath }) {
            scannedJars += file.name
            JarFile(file, false).use { jar ->
                for (entry in jar.entries()) {
                    if (entry.isDirectory || !entry.name.endsWith(".class") || entry.name.endsWith("module-info.class")) continue
                    val bytes = jar.getInputStream(entry).readBytes()
                    val reader = ClassReader(bytes)
                    classesScanned++
                    scanConstantPoolClasses(reader, classCounts)

                    val node = ClassNode(Opcodes.ASM9)
                    reader.accept(node, ClassReader.SKIP_DEBUG or ClassReader.SKIP_FRAMES)
                    scanMixinAnnotations(node.visibleAnnotations, mixinCounts)
                    scanMixinAnnotations(node.invisibleAnnotations, mixinCounts)

                    for (m in node.methods.orEmpty()) {
                        for (insn in m.instructions) {
                            when (insn) {
                                is MethodInsnNode -> {
                                    val owner = BytecodeSupport.rawToInternalName(insn.owner) ?: continue
                                    if (owner.startsWith(BytecodeSupport.ORG_LWJGL_PREFIX)) {
                                        val key = "$owner.${insn.name}${insn.desc}"
                                        methodCounts[key] = (methodCounts[key] ?: 0) + 1
                                    }
                                }

                                is FieldInsnNode -> {
                                    if (insn.owner.startsWith(BytecodeSupport.ORG_LWJGL_PREFIX)) {
                                        val key = "${insn.owner}.${insn.name}:${insn.desc}"
                                        fieldCounts[key] = (fieldCounts[key] ?: 0) + 1
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        val records = ArrayList<UsageRecord>()
        for ((cls, count) in classCounts) {
            val status =
                when {
                    cls !in effGraph.nodes -> UsageStatus.GAP
                    cls in stubClasses -> UsageStatus.STUB
                    else -> UsageStatus.SUPPORTED
                }
            records += UsageRecord("CLASS", cls, status, count)
        }
        for ((target, count) in mixinCounts) {
            val status =
                when {
                    target !in effGraph.nodes -> UsageStatus.GAP
                    target in stubClasses -> UsageStatus.STUB
                    else -> UsageStatus.SUPPORTED
                }
            records += UsageRecord("MIXIN", target, status, count)
        }
        for ((key, count) in methodCounts) {
            val dot = key.indexOf('.')
            val paren = key.indexOf('(', dot + 1)
            val owner = key.substring(0, dot)
            val name = key.substring(dot + 1, paren)
            val desc = key.substring(paren)
            val exists =
                owner in effGraph.nodes &&
                    (
                        VerificationSupport.hasDeclaredOrFlattenedMethod(effGraph, owner, name, desc) ||
                            VerificationSupport.isExternalOrPlatformMethod(owner, name, desc, typeResolver, externalGraph)
                    )
            val resolvedOwner =
                effGraph.flattened[owner]
                    ?.exactMethods
                    ?.get(MemberSig(name, desc))
                    ?.owner ?: owner
            val status =
                when {
                    !exists -> UsageStatus.GAP
                    "$owner.$name$desc" in stubMethods || "$resolvedOwner.$name$desc" in stubMethods -> UsageStatus.STUB
                    else -> UsageStatus.SUPPORTED
                }
            records += UsageRecord("METHOD", key, status, count)
        }
        for ((key, count) in fieldCounts) {
            val dot = key.indexOf('.')
            val colon = key.indexOf(':', dot + 1)
            val owner = key.substring(0, dot)
            val name = key.substring(dot + 1, colon)
            val desc = key.substring(colon + 1)
            val exists = owner in effGraph.nodes && VerificationSupport.hasDeclaredOrFlattenedField(effGraph, owner, name, desc)
            val status =
                when {
                    !exists -> UsageStatus.GAP
                    owner in stubClasses -> UsageStatus.STUB
                    else -> UsageStatus.SUPPORTED
                }
            records += UsageRecord("FIELD", key, status, count)
        }

        val sorted =
            records.sortedWith(
                compareBy<UsageRecord> { statusPriority(it.status) }
                    .thenByDescending { it.count }
                    .thenBy { it.kind }
                    .thenBy { it.target },
            )

        return UsageScanResult(
            jarsScanned = scannedJars,
            classesScanned = classesScanned,
            records = sorted,
        )
    }

    fun renderMarkdown(result: UsageScanResult): String =
        buildString {
            appendLine("# LWJGLX External Usage Scan Report")
            appendLine()
            appendLine("- Jars scanned (${result.jarsScanned.size}): ${result.jarsScanned.joinToString(", ") { "`$it`" }}")
            appendLine("- Classes scanned: **${result.classesScanned}**")
            appendLine("- Unique LWJGL references: **${result.records.size}**")
            appendLine("  - `SUPPORTED`: **${result.countByStatus(UsageStatus.SUPPORTED)}**")
            appendLine("  - `STUB`: **${result.countByStatus(UsageStatus.STUB)}**")
            appendLine("  - `GAP`: **${result.countByStatus(UsageStatus.GAP)}**")
            appendLine()

            appendSection(this, "GAP References", result.records.filter { it.status == UsageStatus.GAP })
            appendSection(this, "STUB References", result.records.filter { it.status == UsageStatus.STUB })
            appendSection(this, "SUPPORTED References", result.records.filter { it.status == UsageStatus.SUPPORTED })
        }

    private fun appendSection(
        sb: StringBuilder,
        title: String,
        items: List<UsageRecord>,
    ) {
        sb.appendLine("## $title (${items.size})")
        sb.appendLine()
        if (items.isEmpty()) {
            sb.appendLine("_None._")
            sb.appendLine()
            return
        }
        sb.appendLine("| Kind | Target | Hits |")
        sb.appendLine("| :--- | :--- | ---: |")
        for (item in items) {
            sb.appendLine("| `${item.kind}` | `${item.target}` | ${item.count} |")
        }
        sb.appendLine()
    }

    private fun statusPriority(status: UsageStatus): Int =
        when (status) {
            UsageStatus.GAP -> 0
            UsageStatus.STUB -> 1
            UsageStatus.SUPPORTED -> 2
        }

    private fun scanConstantPoolClasses(
        reader: ClassReader,
        counts: MutableMap<String, Int>,
    ) {
        val buf = CharArray(reader.maxStringLength)
        for (i in 1 until reader.itemCount) {
            val offset = reader.getItem(i)
            if (offset <= 0) continue
            if (reader.readByte(offset - 1) == CONSTANT_CLASS) {
                val raw = reader.readUTF8(offset, buf)
                val internal = BytecodeSupport.rawToInternalName(raw) ?: continue
                if (internal.startsWith(BytecodeSupport.ORG_LWJGL_PREFIX)) {
                    counts[internal] = (counts[internal] ?: 0) + 1
                }
            }
        }
    }

    private fun scanMixinAnnotations(
        annotations: List<AnnotationNode>?,
        counts: MutableMap<String, Int>,
    ) {
        if (annotations == null) return
        for (ann in annotations) {
            if (ann.desc != MIXIN_DESC || ann.values == null) continue
            var i = 0
            while (i + 1 < ann.values.size) {
                val key = ann.values[i] as? String
                val value = ann.values[i + 1]
                if (key == "value" && value is List<*>) {
                    for (item in value) {
                        val internal = (item as? Type)?.let { BytecodeSupport.elementInternalName(it) } ?: continue
                        if (internal.startsWith(BytecodeSupport.ORG_LWJGL_PREFIX)) {
                            counts[internal] = (counts[internal] ?: 0) + 1
                        }
                    }
                } else if (key == "targets" && value is List<*>) {
                    for (item in value) {
                        val raw = (item as? String)?.trim()?.replace('.', '/') ?: continue
                        val internal = raw.removePrefix("L").removeSuffix(";")
                        if (internal.startsWith(BytecodeSupport.ORG_LWJGL_PREFIX)) {
                            counts[internal] = (counts[internal] ?: 0) + 1
                        }
                    }
                }
                i += 2
            }
        }
    }
}
