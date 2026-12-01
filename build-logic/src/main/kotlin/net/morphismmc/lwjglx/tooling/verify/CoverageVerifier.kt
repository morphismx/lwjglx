package net.morphismmc.lwjglx.tooling.verify

import net.morphismmc.lwjglx.tooling.diff.ClassGraphDiffer
import net.morphismmc.lwjglx.tooling.graph.ClassGraph
import net.morphismmc.lwjglx.tooling.graph.EffectiveGraph
import net.morphismmc.lwjglx.tooling.graph.MemberSig
import net.morphismmc.lwjglx.tooling.graph.TypeResolver
import net.morphismmc.lwjglx.tooling.support.BytecodeSupport
import org.objectweb.asm.Opcodes
import org.objectweb.asm.tree.FieldInsnNode
import org.objectweb.asm.tree.MethodInsnNode
import java.util.TreeSet

data class CoverageVerificationResult(
    val apiClassesChecked: Int,
    val ownedClassesLinked: Int,
    val actualGaps: Set<String>,
    val unexpectedGaps: Set<String>,
    val staleKnownGaps: Set<String>,
    val reflectiveChecked: Int,
    val reflectiveErrors: List<String>,
) {
    val passed: Boolean get() = unexpectedGaps.isEmpty() && staleKnownGaps.isEmpty() && reflectiveErrors.isEmpty()
}

/**
 * Pure Gradle-free full-graph coverage and linkability verifier:
 * 1. Verifies 100% LWJGL 2 public API surface compatibility against [EffectiveGraph] via [ClassGraphDiffer].
 * 2. Verifies internal bytecode linkability of all `PATCH` / `SHIM_MANUAL` / `SHIM_GENERATED` classes.
 * 3. Verifies all registered reflective targets in `scope/reflective-members.txt` exist and are non-stub.
 * 4. Asserts exact set equality `actualGaps == knownGaps` (`scope/known-gaps.txt`).
 */
object CoverageVerifier {
    fun verify(
        lwjgl2: ClassGraph,
        effective: EffectiveGraph,
        knownGaps: Set<String>,
        reflectiveEntries: Set<String>,
    ): CoverageVerificationResult {
        val actualGaps = TreeSet<String>()
        val effGraph = effective.graph
        val typeResolver = TypeResolver(effGraph)

        // 1. Public API surface diff (LWJGL 2 baseline -> Effective runtime graph).
        val diff = ClassGraphDiffer.diff(lwjgl2, effGraph, BytecodeSupport.ORG_LWJGL_PREFIX)
        for (rc in diff.removedClasses) {
            actualGaps += "API_CLASS ${rc.name}"
        }
        for (cc in diff.changedClasses) {
            cc.kindChange?.let { kc ->
                actualGaps += "API_KIND ${cc.name} (${kc.before} -> ${kc.after})"
            }
            for (mc in cc.modifierChanges) {
                actualGaps += "API_CLASS_MOD ${cc.name} ($mc)"
            }
            for (sup in cc.removedSupertypes) {
                actualGaps += "API_SUPERTYPE ${cc.name} -> $sup"
            }
            for (ctor in cc.removedConstructors) {
                actualGaps += "API_CTOR ${cc.name}.<init>${ctor.desc}"
            }
            for (m in cc.removedMethods) {
                if (!m.owner.startsWith(BytecodeSupport.ORG_LWJGL_PREFIX) &&
                    VerificationSupport.isExternalSupertypeReachable(cc.name, m.owner, effGraph, lwjgl2)
                ) {
                    continue
                }
                actualGaps += "API_METHOD ${cc.name}.${m.name}${m.desc}"
            }
            for (m in cc.signatureChangedMethods) {
                if (!m.before.owner.startsWith(BytecodeSupport.ORG_LWJGL_PREFIX) &&
                    VerificationSupport.isExternalSupertypeReachable(cc.name, m.before.owner, effGraph, lwjgl2)
                ) {
                    continue
                }
                actualGaps += "API_METHOD ${cc.name}.${m.before.name}${m.before.desc}"
            }
            for (m in cc.modifierChangedMethods) {
                actualGaps += "API_METHOD_MOD ${cc.name}.${m.before.name}${m.before.desc}"
            }
            for (f in cc.removedFields) {
                if (!f.owner.startsWith(BytecodeSupport.ORG_LWJGL_PREFIX) &&
                    VerificationSupport.isExternalSupertypeReachable(cc.name, f.owner, effGraph, lwjgl2)
                ) {
                    continue
                }
                actualGaps += "API_FIELD ${cc.name}.${f.name}:${f.desc}"
            }
            for (f in cc.typeChangedFields) {
                val afterDesc = f.after.joinToString(",") { it.desc }
                actualGaps += "API_FIELD_TYPE ${cc.name}.${f.before.name}:${f.before.desc}->$afterDesc"
            }
            for (f in cc.changedFields) {
                actualGaps += "API_FIELD_CHANGE ${cc.name}.${f.before.name}:${f.before.desc}"
            }
        }

        // 2. Internal bytecode linkability of all owned classes (PATCH / SHIM_MANUAL / SHIM_GENERATED).
        val platformMethodCache = HashMap<String, Boolean>()

        fun isInheritedExternalOrPlatformMethod(
            owner: String,
            name: String,
            desc: String,
        ): Boolean {
            val key = "$owner#$name#$desc"
            return platformMethodCache.computeIfAbsent(key) {
                VerificationSupport.isExternalOrPlatformMethod(owner, name, desc, typeResolver, lwjgl2)
            }
        }

        val ownedClasses =
            effGraph.nodes.keys
                .filter {
                    it.startsWith(BytecodeSupport.ORG_LWJGL_PREFIX) &&
                        VerificationSupport.isOwnedRuntimeBucket(effective.bucketOf(it))
                }.sorted()

        for (cls in ownedClasses) {
            for (ref in effGraph.outgoingRefs[cls].orEmpty()) {
                if (ref.startsWith(BytecodeSupport.ORG_LWJGL_PREFIX)) {
                    if (ref !in effGraph.nodes) {
                        actualGaps += "LINK_CLASS $cls -> $ref"
                    }
                } else if (!ref.startsWith("net/morphismmc/lwjglx/") && !BytecodeSupport.isLinkableExternalClass(ref)) {
                    actualGaps += "LINK_EXT $cls -> $ref"
                }
            }

            val full = effGraph.fullNode(cls) ?: continue
            for (m in full.methods.orEmpty()) {
                for (insn in m.instructions) {
                    when (insn) {
                        is MethodInsnNode -> {
                            val owner = BytecodeSupport.rawToInternalName(insn.owner) ?: continue
                            if (!owner.startsWith(BytecodeSupport.ORG_LWJGL_PREFIX)) continue
                            if (owner !in effGraph.nodes) {
                                actualGaps += "LINK_CLASS $cls -> $owner"
                                continue
                            }
                            val exists =
                                VerificationSupport.hasDeclaredOrFlattenedMethod(effGraph, owner, insn.name, insn.desc) ||
                                    isInheritedExternalOrPlatformMethod(owner, insn.name, insn.desc)
                            if (!exists) {
                                actualGaps += "LINK_METHOD $cls -> $owner.${insn.name}${insn.desc}"
                            }
                        }

                        is FieldInsnNode -> {
                            val owner = insn.owner
                            if (!owner.startsWith(BytecodeSupport.ORG_LWJGL_PREFIX)) continue
                            if (owner !in effGraph.nodes) {
                                actualGaps += "LINK_CLASS $cls -> $owner"
                                continue
                            }
                            if (!VerificationSupport.hasDeclaredOrFlattenedField(effGraph, owner, insn.name, insn.desc)) {
                                actualGaps += "LINK_FIELD $cls -> $owner.${insn.name}:${insn.desc}"
                            }
                        }
                    }
                }
            }
        }

        // 3. Reflective member contracts (`scope/reflective-members.txt`).
        val reflectiveErrors = ArrayList<String>()
        for (entry in reflectiveEntries) {
            val parts = entry.split(Regex("\\s+"), limit = 2)
            if (parts.size != 2) {
                reflectiveErrors += "Malformed reflective entry (expected 'CLASS|FIELD|METHOD <spec>'): $entry"
                continue
            }
            val kind = parts[0]
            val spec = parts[1].trim()
            when (kind) {
                "CLASS" -> {
                    val owner = spec.replace('.', '/')
                    if (owner !in effGraph.nodes) {
                        reflectiveErrors += "Missing reflective class: $owner"
                    }
                }

                "FIELD" -> {
                    val colon = spec.indexOf(':')
                    val sep = spec.lastIndexOf('.', if (colon >= 0) colon else spec.length - 1)
                    if (colon <= 0 || sep <= 0) {
                        reflectiveErrors += "Malformed reflective FIELD spec (expected owner.name:desc): $entry"
                        continue
                    }
                    val owner = spec.substring(0, sep)
                    val name = spec.substring(sep + 1, colon)
                    val desc = spec.substring(colon + 1)
                    if (!VerificationSupport.hasDeclaredOrFlattenedField(effGraph, owner, name, desc)) {
                        reflectiveErrors += "Missing reflective field: $owner.$name:$desc"
                    }
                }

                "METHOD" -> {
                    val paren = spec.indexOf('(')
                    val sep = spec.lastIndexOf('.', if (paren >= 0) paren else spec.length - 1)
                    if (paren <= 0 || sep <= 0) {
                        reflectiveErrors += "Malformed reflective METHOD spec (expected owner.name(args)ret): $entry"
                        continue
                    }
                    val owner = spec.substring(0, sep)
                    val name = spec.substring(sep + 1, paren)
                    val desc = spec.substring(paren)
                    val fullOwner = effGraph.fullNode(owner)
                    val declared = fullOwner?.methods.orEmpty().firstOrNull { it.name == name && it.desc == desc }
                    val resolved =
                        if (declared != null) {
                            declared
                        } else {
                            val hit = effGraph.flattened[owner]?.exactMethods?.get(MemberSig(name, desc))
                            hit?.let {
                                effGraph.fullNode(it.owner)?.methods.orEmpty().firstOrNull { m ->
                                    m.name == name && m.desc == desc
                                }
                            }
                        }
                    if (resolved == null) {
                        reflectiveErrors += "Missing reflective method: $owner.$name$desc"
                    } else if (VerificationSupport.isThrowsOnlyMethod(resolved) && (resolved.access and Opcodes.ACC_ABSTRACT) == 0) {
                        reflectiveErrors += "Reflective method is a throws-only stub: $owner.$name$desc"
                    }
                }

                else -> {
                    reflectiveErrors += "Unknown reflective entry kind '$kind': $entry"
                }
            }
        }

        val unexpectedGaps = TreeSet(actualGaps - knownGaps)
        val staleKnownGaps = TreeSet(knownGaps - actualGaps)

        return CoverageVerificationResult(
            apiClassesChecked = diff.summary.lwjgl2ClassCount,
            ownedClassesLinked = ownedClasses.size,
            actualGaps = actualGaps,
            unexpectedGaps = unexpectedGaps,
            staleKnownGaps = staleKnownGaps,
            reflectiveChecked = reflectiveEntries.size,
            reflectiveErrors = reflectiveErrors,
        )
    }

    fun renderReport(result: CoverageVerificationResult): String =
        buildString {
            appendLine("# LWJGLX Full-Graph Coverage & Linkability Verification")
            appendLine("LWJGL 2 API classes verified: ${result.apiClassesChecked}")
            appendLine("Owned runtime classes link-checked: ${result.ownedClassesLinked}")
            appendLine("Reflective contracts verified: ${result.reflectiveChecked}")
            appendLine("Actual gaps: ${result.actualGaps.size}")
            appendLine("Unexpected gaps: ${result.unexpectedGaps.size}")
            appendLine("Stale known-gaps entries: ${result.staleKnownGaps.size}")
            appendLine("Reflective contract violations: ${result.reflectiveErrors.size}")
            appendLine()
            if (result.passed) {
                appendLine("[OK] 100% effective coverage, bytecode linkability, and reflective contracts verified.")
            } else {
                if (result.unexpectedGaps.isNotEmpty()) {
                    appendLine("## Unexpected Gaps (${result.unexpectedGaps.size})")
                    for (g in result.unexpectedGaps) appendLine("- $g")
                    appendLine()
                }
                if (result.staleKnownGaps.isNotEmpty()) {
                    appendLine("## Stale Entries in scope/known-gaps.txt (${result.staleKnownGaps.size})")
                    for (g in result.staleKnownGaps) appendLine("- $g")
                    appendLine()
                }
                if (result.reflectiveErrors.isNotEmpty()) {
                    appendLine("## Reflective Contract Violations (${result.reflectiveErrors.size})")
                    for (e in result.reflectiveErrors) appendLine("- $e")
                    appendLine()
                }
            }
            if (result.actualGaps.isNotEmpty()) {
                appendLine("## All Actual Gaps (${result.actualGaps.size})")
                for (g in result.actualGaps) appendLine("- $g")
            }
        }
}
