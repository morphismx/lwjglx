package net.morphismmc.lwjglx.tooling.shim

import net.morphismmc.lwjglx.tooling.generate.ApiAnnotationSupport
import net.morphismmc.lwjglx.tooling.graph.ClassGraph
import net.morphismmc.lwjglx.tooling.graph.MemberSig
import net.morphismmc.lwjglx.tooling.support.BytecodeSupport
import net.morphismmc.lwjglx.tooling.support.JavaLiteralFormatter
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import org.objectweb.asm.tree.ClassNode
import java.util.TreeMap
import java.util.TreeSet

data class ShimFinalizationResult(
    val finalizedClasses: Map<String, ByteArray>,
    val publicCount: Int,
    val internalCount: Int,
    val errors: List<String>,
)

/**
 * Pure Gradle-free reverse API-consistency verifier and `@LWJGL2Api` bytecode stamper for
 * hand-written `:shim` classes.
 */
object ShimFinalizer {
    private val OBJECT_METHOD_SIGS: Set<MemberSig> =
        setOf(
            MemberSig("equals", "(Ljava/lang/Object;)Z"),
            MemberSig("hashCode", "()I"),
            MemberSig("toString", "()Ljava/lang/String;"),
            MemberSig("clone", "()Ljava/lang/Object;"),
            MemberSig("finalize", "()V"),
        )

    fun finalizeShims(
        compiledClassBytes: List<ByteArray>,
        lwjgl2: ClassGraph,
    ): ShimFinalizationResult {
        val finalizedClasses = TreeMap<String, ByteArray>()
        val errors = ArrayList<String>()
        var publicCount = 0
        var internalCount = 0

        for (rawBytes in compiledClassBytes) {
            val node = ClassNode(Opcodes.ASM9)
            ClassReader(rawBytes).accept(node, 0)

            // Gate 4: forbid hand-written @LWJGL2Api in source code.
            for (loc in ApiAnnotationSupport.findHandWrittenLwjgl2Api(node)) {
                errors += "Hand-written @LWJGL2Api is forbidden in :shim source: $loc"
            }

            // Package-private internal support classes and non-public inner classes pass through verbatim.
            if (node.name in ApiAnnotationSupport.EXEMPT_INTERNAL_SUPPORT_CLASSES ||
                !ApiAnnotationSupport.isPublicOrProtectedApi(node.access)
            ) {
                finalizedClasses[node.name] = rawBytes
                internalCount++
                continue
            }

            val baseline = lwjgl2.nodes[node.name]
            if (baseline == null) {
                errors += "Public shim class ${node.name} does not exist in LWJGL 2 baseline"
                continue
            }

            validatePublicShimClass(node, baseline, lwjgl2, errors)
            ApiAnnotationSupport.stampClassAndPublicMembers(node, lwjgl2)

            val cw = ClassWriter(0)
            node.accept(cw)
            finalizedClasses[node.name] = cw.toByteArray()
            publicCount++
        }

        return ShimFinalizationResult(
            finalizedClasses = finalizedClasses,
            publicCount = publicCount,
            internalCount = internalCount,
            errors = errors,
        )
    }

    private fun validatePublicShimClass(
        actual: ClassNode,
        baseline: ClassNode,
        lwjgl2: ClassGraph,
        errors: MutableList<String>,
    ) {
        val name = actual.name

        // Gate 1: strict superclass & interface match.
        val actualSuper = actual.superName ?: BytecodeSupport.JAVA_LANG_OBJECT
        val baseSuper = baseline.superName ?: BytecodeSupport.JAVA_LANG_OBJECT
        if (actualSuper != baseSuper) {
            errors += "$name: superclass mismatch (actual=$actualSuper, expected=$baseSuper)"
        }
        val actualIfaces = TreeSet(actual.interfaces.orEmpty())
        val baseIfaces = TreeSet(baseline.interfaces.orEmpty())
        if (actualIfaces != baseIfaces) {
            errors += "$name: interfaces mismatch (actual=$actualIfaces, expected=$baseIfaces)"
        }

        // Gate 2: bidirectional compile-time ConstantValue match.
        val actualFieldsBySig =
            actual.fields
                .orEmpty()
                .filter { ApiAnnotationSupport.isPublicOrProtectedApi(it.access) }
                .associateBy { MemberSig(it.name, it.desc) }

        val baseConstants =
            baseline.fields
                .orEmpty()
                .filter { ApiAnnotationSupport.isPublicOrProtectedApi(it.access) && BytecodeSupport.isCompileConstantField(it) }
                .sortedBy { it.name }

        for (expected in baseConstants) {
            val sig = MemberSig(expected.name, expected.desc)
            val found = actualFieldsBySig[sig]
            if (found == null) {
                errors +=
                    "$name: missing LWJGL 2 constant ${expected.name}:${expected.desc} — add: " +
                    JavaLiteralFormatter.formatPasteableConstantField(expected)
            } else if (found.value != expected.value) {
                errors +=
                    "$name: constant value mismatch on ${expected.name}:${expected.desc} " +
                    "(actual=${found.value}, expected=${expected.value})"
            }
        }

        // Gate 3: zero leaked extra public/protected members not present in LWJGL 2.
        val flat2 = lwjgl2.flattened[name]
        val baseFields = flat2?.fields?.keys.orEmpty()
        for (f in actual.fields.orEmpty()) {
            if (!ApiAnnotationSupport.isPublicOrProtectedApi(f.access)) continue
            val sig = MemberSig(f.name, f.desc)
            if (sig !in baseFields) {
                errors += "$name: extra public/protected field not in LWJGL 2: ${f.name}:${f.desc}"
            }
        }

        val baseCtors =
            baseline.methods
                .orEmpty()
                .filter { it.name == "<init>" && ApiAnnotationSupport.isPublicOrProtectedApi(it.access) }
                .mapTo(HashSet()) { it.desc }
        val baseMethods = flat2?.exactMethods?.keys.orEmpty()

        for (m in actual.methods.orEmpty()) {
            if (m.name == "<clinit>" || !ApiAnnotationSupport.isPublicOrProtectedApi(m.access)) continue
            if ((m.access and Opcodes.ACC_BRIDGE) != 0) continue
            if (m.name == "<init>") {
                if (m.desc !in baseCtors) {
                    errors += "$name: extra public/protected constructor not in LWJGL 2: <init>${m.desc}"
                }
            } else {
                val sig = MemberSig(m.name, m.desc)
                if (sig !in baseMethods && sig !in OBJECT_METHOD_SIGS) {
                    errors += "$name: extra public/protected method not in LWJGL 2: ${m.name}${m.desc}"
                }
            }
        }
    }
}
