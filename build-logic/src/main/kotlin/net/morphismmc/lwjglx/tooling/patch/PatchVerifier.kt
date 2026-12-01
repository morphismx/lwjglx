package net.morphismmc.lwjglx.tooling.patch

import net.morphismmc.lwjglx.tooling.generate.ApiAnnotationSupport
import net.morphismmc.lwjglx.tooling.graph.ClassGraph
import net.morphismmc.lwjglx.tooling.graph.MemberSig
import net.morphismmc.lwjglx.tooling.support.BytecodeSupport
import org.objectweb.asm.ClassReader
import org.objectweb.asm.Opcodes
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.MethodNode

data class PatchVerificationResult(
    val targetsVerified: Int,
    val patchClassesVerified: Int,
    val indexedPatchClassNames: Set<String>,
    val errors: List<String>,
)

/**
 * Pure Gradle-free semantic verifier enforcing `@Patch` class invariants (Rules 1–6) prior to
 * `:patch:bakePatches`.
 */
object PatchVerifier {
    fun verify(
        rawEntries: List<PatchIndex.RawPatchEntry>,
        patchClassBytes: Map<String, ByteArray>,
        lwjgl3: ClassGraph,
    ): PatchVerificationResult {
        val errors = ArrayList<String>()
        val indexedPatchClasses = LinkedHashSet<String>()

        for (entry in rawEntries) {
            val target = entry.targetInternalName
            val targetNode = lwjgl3.nodes[target]
            if (targetNode == null) {
                errors += "Indexed patch target does not exist in LWJGL 3: $target"
                continue
            }
            val targetFields = targetNode.fields.orEmpty().mapTo(HashSet()) { MemberSig(it.name, it.desc) }
            val targetMethods = targetNode.methods.orEmpty().mapTo(HashSet()) { MemberSig(it.name, it.desc) }

            val seenFields = HashSet<MemberSig>()
            val seenCtors = HashSet<String>()
            val seenPublicMethods = HashSet<MemberSig>()

            for (patchClassName in entry.orderedPatchClasses) {
                indexedPatchClasses += patchClassName
                val bytes = patchClassBytes[patchClassName]
                if (bytes == null) {
                    errors += "raw-patches.index references missing class file: $patchClassName (target=$target)"
                    continue
                }

                val node = ClassNode(Opcodes.ASM9)
                ClassReader(bytes).accept(node, 0)

                // Rule 1: classfile version == V1_8 (>= V1_7)
                if (node.version != Opcodes.V1_8) {
                    errors += "$patchClassName: classfile version must be V1_8 (52), found ${node.version}"
                }

                // Rule 2: @Patch(Target.class) matches & zero hand-written @LWJGL2Api
                val declaredTarget = PatchIndex.readPatchTarget(node)
                if (declaredTarget != target) {
                    errors += "$patchClassName: @Patch target mismatch (declared=$declaredTarget, indexed=$target)"
                }
                for (loc in ApiAnnotationSupport.findHandWrittenLwjgl2Api(node)) {
                    errors += "$patchClassName: hand-written @LWJGL2Api is forbidden in patch class: $loc"
                }

                // Rule 3: stateless ConstantValue fields only, no clash across patches or with target
                for (f in node.fields.orEmpty()) {
                    if (!BytecodeSupport.isCompileConstantField(f)) {
                        errors += "$patchClassName.${f.name}:${f.desc}: non-constant field is forbidden in @Patch class"
                        continue
                    }
                    val sig = MemberSig(f.name, f.desc)
                    if (!seenFields.add(sig)) {
                        errors += "$target: duplicate field $sig across patches (in $patchClassName)"
                    }
                    if (sig in targetFields) {
                        errors += "$target: field $sig in $patchClassName clashes with existing LWJGL 3 field"
                    }
                }

                // Rules 4, 5a, 6: <clinit>, native/abstract, constructors, methods & @Replace
                for (m in node.methods.orEmpty()) {
                    if (m.name == "<clinit>") {
                        if (!isEmptyClinit(m)) {
                            errors += "$patchClassName.<clinit>: non-empty static initializer is forbidden"
                        }
                        continue
                    }
                    if ((m.access and Opcodes.ACC_NATIVE) != 0) {
                        errors += "$patchClassName.${m.name}${m.desc}: native method is forbidden in @Patch class"
                    }
                    if ((m.access and Opcodes.ACC_ABSTRACT) != 0) {
                        errors += "$patchClassName.${m.name}${m.desc}: abstract method is forbidden in @Patch class"
                    }

                    if (m.name == "<init>") {
                        val hasPatchCtor = PatchIndex.isPatchConstructor(m)
                        if (ApiAnnotationSupport.isPublicOrProtectedApi(m.access) && !hasPatchCtor) {
                            errors += "$patchClassName.<init>${m.desc}: public/protected constructor must carry @PatchConstructor"
                        }
                        if (hasPatchCtor && !seenCtors.add(m.desc)) {
                            errors += "$target: duplicate @PatchConstructor <init>${m.desc} across patches (in $patchClassName)"
                        }
                        continue
                    }

                    val isPrivateOrSynthetic = (m.access and (Opcodes.ACC_PRIVATE or Opcodes.ACC_SYNTHETIC)) != 0
                    if (isPrivateOrSynthetic) continue

                    val sig = MemberSig(m.name, m.desc)
                    val isReplace = PatchIndex.isReplaceMethod(m)

                    if (!seenPublicMethods.add(sig)) {
                        errors += "$target: duplicate non-private method $sig across patches (in $patchClassName)"
                    }
                    if (isReplace) {
                        if (sig !in targetMethods) {
                            errors += "$target: @Replace method $sig in $patchClassName does not exist on LWJGL 3 target"
                        }
                    } else {
                        if (sig in targetMethods) {
                            errors +=
                                "$target: method $sig in $patchClassName clashes with LWJGL 3 target (add @Replace or make private)"
                        }
                    }
                }
            }
        }

        // Rule 2b: reject orphan non-inner .class files not listed in raw-patches.index.
        for (name in patchClassBytes.keys) {
            if ('$' !in name && name !in indexedPatchClasses) {
                errors += "Orphan patch class not registered in raw-patches.index (missing @Patch?): $name"
            }
        }

        return PatchVerificationResult(
            targetsVerified = rawEntries.size,
            patchClassesVerified = indexedPatchClasses.size,
            indexedPatchClassNames = indexedPatchClasses,
            errors = errors,
        )
    }

    fun renderReport(
        result: PatchVerificationResult,
        extraErrors: List<String> = emptyList(),
    ): String {
        val allErrors = result.errors + extraErrors
        return buildString {
            appendLine("# LWJGLX Patch Verification Report")
            appendLine("Targets verified: ${result.targetsVerified}")
            appendLine("Patch classes verified: ${result.patchClassesVerified}")
            appendLine("Violations: ${allErrors.size}")
            if (allErrors.isNotEmpty()) {
                appendLine()
                for (e in allErrors) appendLine("- $e")
            }
        }
    }

    private fun isEmptyClinit(m: MethodNode): Boolean {
        val realOpcodes = m.instructions.map { it.opcode }.filter { it >= 0 }
        return realOpcodes.isEmpty() || realOpcodes == listOf(Opcodes.RETURN)
    }
}
