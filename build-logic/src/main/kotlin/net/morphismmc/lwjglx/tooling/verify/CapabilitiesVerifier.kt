package net.morphismmc.lwjglx.tooling.verify

import net.morphismmc.lwjglx.tooling.graph.EffectiveGraph
import net.morphismmc.lwjglx.tooling.shim.RebindEngine
import org.objectweb.asm.Opcodes
import org.objectweb.asm.tree.AbstractInsnNode
import org.objectweb.asm.tree.FieldInsnNode
import org.objectweb.asm.tree.LdcInsnNode
import java.util.TreeSet

data class CapabilitiesAnalysis(
    val totalFlags: Int,
    val driverQueriedFlags: Set<String>,
    val alwaysFalseFlags: Set<String>,
    val stubGlExtensions: Set<String>,
    val rebindPointersRead: Set<String>,
    val rebindPointersAssigned: Set<String>,
    val violations: List<String>,
) {
    val passed: Boolean get() = violations.isEmpty()
}

/**
 * Pure Gradle-free bytecode verifier enforcing the Capability Honesty invariant on
 * `org.lwjgl.opengl.ContextCapabilities.<init>()V`:
 * 1. No `alwaysFalse` flag or stubbed OpenGL extension class may appear as an `LDC "GL_*"` driver query.
 * 2. Every `GL_*` flag corresponding to a stubbed OpenGL extension class must be hardcoded `false`.
 * 3. Every `ContextCapabilities.<fn>:J` pointer field read by surviving `REBIND` classes must exist and
 *    be populated in `ContextCapabilities.<init>()V`.
 */
object CapabilitiesVerifier {
    private const val CONTEXT_CAPABILITIES = RebindEngine.CONTEXT_CAPABILITIES
    private const val OPENGL_PREFIX = "org/lwjgl/opengl/"

    fun verify(effective: EffectiveGraph): CapabilitiesAnalysis {
        val violations = ArrayList<String>()
        val graph = effective.graph
        val capsFull = graph.fullNode(CONTEXT_CAPABILITIES)
        if (capsFull == null) {
            return CapabilitiesAnalysis(
                totalFlags = 0,
                driverQueriedFlags = emptySet(),
                alwaysFalseFlags = emptySet(),
                stubGlExtensions = emptySet(),
                rebindPointersRead = emptySet(),
                rebindPointersAssigned = emptySet(),
                violations = listOf("Missing $CONTEXT_CAPABILITIES in EffectiveGraph"),
            )
        }

        val ctor = capsFull.methods.orEmpty().firstOrNull { it.name == "<init>" && it.desc == "()V" }
        if (ctor == null) {
            return CapabilitiesAnalysis(
                totalFlags = 0,
                driverQueriedFlags = emptySet(),
                alwaysFalseFlags = emptySet(),
                stubGlExtensions = emptySet(),
                rebindPointersRead = emptySet(),
                rebindPointersAssigned = emptySet(),
                violations = listOf("Missing $CONTEXT_CAPABILITIES.<init>()V"),
            )
        }

        val boolFlags =
            capsFull.fields
                .orEmpty()
                .filter { it.desc == "Z" && (it.access and Opcodes.ACC_PUBLIC) != 0 }
                .mapTo(TreeSet()) { it.name }

        val declaredPtrFields =
            capsFull.fields
                .orEmpty()
                .filter { it.desc == "J" }
                .mapTo(TreeSet()) { it.name }

        val driverQueriedFlags = TreeSet<String>()
        val putTrueOrDynamicFlags = HashSet<String>()
        val putConstFalseFlags = HashSet<String>()
        val assignedPtrFields = TreeSet<String>()

        var prevMeaningful: AbstractInsnNode? = null
        for (insn in ctor.instructions) {
            if (insn.opcode < 0) continue // Skip labels, line numbers, frames
            when (insn) {
                is LdcInsnNode -> {
                    val s = insn.cst as? String
                    if (s != null && s.startsWith("GL_")) {
                        driverQueriedFlags += s
                    }
                }

                is FieldInsnNode -> {
                    if (insn.opcode == Opcodes.PUTFIELD && insn.owner == CONTEXT_CAPABILITIES) {
                        if (insn.desc == "Z") {
                            if (prevMeaningful?.opcode == Opcodes.ICONST_0) {
                                putConstFalseFlags += insn.name
                            } else {
                                putTrueOrDynamicFlags += insn.name
                            }
                        } else if (insn.desc == "J") {
                            assignedPtrFields += insn.name
                        }
                    }
                }
            }
            prevMeaningful = insn
        }

        val alwaysFalseFlags = TreeSet(boolFlags.filter { it in putConstFalseFlags && it !in putTrueOrDynamicFlags })

        // Violation 1: Any always-false flag queried via LDC "GL_*".
        for (flag in alwaysFalseFlags) {
            if (flag in driverQueriedFlags) {
                violations += "Always-false capability flag '$flag' must not be queried via LDC from driver extensions"
            }
        }

        // Violation 2: Stubbed OpenGL extension classes must never be queried or dynamically enabled.
        val stubClasses = VerificationSupport.detectGeneratedStubClasses(effective)
        val stubGlClasses = TreeSet(stubClasses.filter { it.startsWith(OPENGL_PREFIX) })
        val stubNormalized = stubGlClasses.mapTo(HashSet()) { it.removePrefix(OPENGL_PREFIX).lowercase() }

        for (flag in boolFlags) {
            val norm = flag.removePrefix("GL_").replace("_", "").lowercase()
            if (norm in stubNormalized) {
                if (flag in driverQueriedFlags) {
                    violations += "Stubbed GL extension flag '$flag' illegally queried via LDC in ContextCapabilities.<init>"
                }
                if (flag !in alwaysFalseFlags) {
                    violations += "Stubbed GL extension flag '$flag' is not hardcoded false in ContextCapabilities.<init>"
                }
            }
        }

        // Violation 3: Every REBIND pointer field read from ContextCapabilities must exist and be assigned.
        val rebindPointersRead = TreeSet<String>()
        for (cls in effective.generatedShimClasses) {
            if (!cls.startsWith(OPENGL_PREFIX) || cls == CONTEXT_CAPABILITIES) continue
            val full = graph.fullNode(cls) ?: continue
            for (m in full.methods.orEmpty()) {
                for (insn in m.instructions) {
                    if (insn is FieldInsnNode &&
                        insn.opcode == Opcodes.GETFIELD &&
                        insn.owner == CONTEXT_CAPABILITIES &&
                        insn.desc == "J"
                    ) {
                        rebindPointersRead += insn.name
                    }
                }
            }
        }

        for (ptr in rebindPointersRead) {
            if (ptr !in declaredPtrFields) {
                violations += "REBIND reads missing ContextCapabilities pointer field '$ptr:J'"
            } else if (ptr !in assignedPtrFields) {
                violations += "ContextCapabilities pointer field '$ptr:J' is never assigned in <init>()V"
            }
        }

        return CapabilitiesAnalysis(
            totalFlags = boolFlags.size,
            driverQueriedFlags = driverQueriedFlags,
            alwaysFalseFlags = alwaysFalseFlags,
            stubGlExtensions = stubGlClasses,
            rebindPointersRead = rebindPointersRead,
            rebindPointersAssigned = assignedPtrFields,
            violations = violations,
        )
    }

    fun renderReport(result: CapabilitiesAnalysis): String =
        buildString {
            appendLine("# LWJGLX ContextCapabilities Honesty Verification")
            appendLine("Public boolean capability flags: ${result.totalFlags}")
            appendLine("Driver-queried GL_* flags (LDC): ${result.driverQueriedFlags.size}")
            appendLine("Always-false capability flags: ${result.alwaysFalseFlags.size}")
            appendLine("Stubbed OpenGL extension classes: ${result.stubGlExtensions.size}")
            appendLine(
                "REBIND function pointers read / assigned: ${result.rebindPointersRead.size} / ${result.rebindPointersAssigned.size}",
            )
            appendLine("Violations: ${result.violations.size}")
            appendLine()
            if (result.passed) {
                appendLine("[OK] Capability Honesty invariant holds across all ${result.totalFlags} flags.")
            } else {
                appendLine("[FAIL] Violations:")
                for (v in result.violations) appendLine("  - $v")
            }
        }
}
