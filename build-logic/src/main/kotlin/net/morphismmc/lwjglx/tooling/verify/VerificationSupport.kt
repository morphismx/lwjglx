package net.morphismmc.lwjglx.tooling.verify

import net.morphismmc.lwjglx.tooling.generate.ApiAnnotationSupport
import net.morphismmc.lwjglx.tooling.graph.ClassGraph
import net.morphismmc.lwjglx.tooling.graph.EffectiveClassBucket
import net.morphismmc.lwjglx.tooling.graph.EffectiveGraph
import net.morphismmc.lwjglx.tooling.support.BytecodeSupport
import org.objectweb.asm.Opcodes
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.MethodNode
import java.io.File
import java.util.TreeSet

/**
 * Shared pure-ASM analysis utilities for Phase 5 verification and diagnostic tasks.
 */
object VerificationSupport {
    fun parseScopeEntries(file: File): Set<String> {
        if (!file.isFile) return emptySet()
        val out = TreeSet<String>()
        for (raw in file.readLines(Charsets.UTF_8)) {
            val line = raw.substringBefore('#').trim()
            if (line.isNotEmpty()) {
                out += line
            }
        }
        return out
    }

    /**
     * Returns `true` iff [method] has bytecode instructions, contains at least one `ATHROW`,
     * and contains no normal return instruction (`RETURN`/`IRETURN`/`LRETURN`/`FRETURN`/`DRETURN`/`ARETURN`).
     */
    fun isThrowsOnlyMethod(method: MethodNode): Boolean {
        if ((method.access and (Opcodes.ACC_ABSTRACT or Opcodes.ACC_NATIVE)) != 0) return false
        val insns = method.instructions ?: return false
        if (insns.size() == 0) return false
        var sawThrow = false
        for (insn in insns) {
            when (insn.opcode) {
                Opcodes.RETURN,
                Opcodes.IRETURN,
                Opcodes.LRETURN,
                Opcodes.FRETURN,
                Opcodes.DRETURN,
                Opcodes.ARETURN,
                -> return false

                Opcodes.ATHROW -> sawThrow = true
            }
        }
        return sawThrow
    }

    fun isApiMember(
        classAccess: Int,
        memberAccess: Int,
    ): Boolean {
        if ((memberAccess and (Opcodes.ACC_SYNTHETIC or Opcodes.ACC_BRIDGE)) != 0) return false
        if ((memberAccess and Opcodes.ACC_PUBLIC) != 0) return true
        return (memberAccess and Opcodes.ACC_PROTECTED) != 0 && (classAccess and Opcodes.ACC_FINAL) == 0
    }

    /**
     * Identifies generated `org.lwjgl.*` classes that are effectively `STUB` classes (non-interface,
     * non-annotation, at least one concrete public/protected method or ctor, and every such method is
     * throws-only).
     */
    fun detectGeneratedStubClasses(effective: EffectiveGraph): Set<String> {
        val out = TreeSet<String>()
        for (name in effective.generatedShimClasses) {
            if (!name.startsWith(BytecodeSupport.ORG_LWJGL_PREFIX)) continue
            val full = effective.graph.fullNode(name) ?: continue
            if (isStubClass(full)) {
                out += name
            }
        }
        return out
    }

    fun isStubClass(full: ClassNode): Boolean {
        if ((full.access and (Opcodes.ACC_INTERFACE or Opcodes.ACC_ANNOTATION)) != 0) return false
        val concreteApiMethods =
            full.methods.orEmpty().filter { m ->
                m.name != "<clinit>" &&
                    (m.access and Opcodes.ACC_ABSTRACT) == 0 &&
                    ApiAnnotationSupport.isPublicOrProtectedApi(m.access)
            }
        return concreteApiMethods.isNotEmpty() && concreteApiMethods.all(::isThrowsOnlyMethod)
    }

    fun isOwnedRuntimeBucket(bucket: EffectiveClassBucket?): Boolean =
        bucket == EffectiveClassBucket.PATCH ||
            bucket == EffectiveClassBucket.SHIM_MANUAL ||
            bucket == EffectiveClassBucket.SHIM_GENERATED

    fun hasDeclaredOrFlattenedMethod(
        graph: ClassGraph,
        owner: String,
        name: String,
        desc: String,
    ): Boolean {
        if (name == "<init>" || name == "<clinit>") {
            return graph.nodes[owner]
                ?.methods
                .orEmpty()
                .any { it.name == name && it.desc == desc }
        }
        if (graph.nodes[owner]
                ?.methods
                .orEmpty()
                .any { it.name == name && it.desc == desc }
        ) {
            return true
        }
        return graph.flattened[owner]?.exactMethods?.containsKey(
            net.morphismmc.lwjglx.tooling.graph
                .MemberSig(name, desc),
        ) == true
    }

    fun hasDeclaredOrFlattenedField(
        graph: ClassGraph,
        owner: String,
        name: String,
        desc: String,
    ): Boolean {
        if (graph.nodes[owner]
                ?.fields
                .orEmpty()
                .any { it.name == name && it.desc == desc }
        ) {
            return true
        }
        return graph.flattened[owner]?.fields?.containsKey(
            net.morphismmc.lwjglx.tooling.graph
                .MemberSig(name, desc),
        ) == true
    }

    /**
     * Checks whether [owner] inherits method [name]+[desc] from any non-`org.lwjgl.*` ancestor
     * by walking both JDK platform supertype chains and optional external library nodes (e.g. `jinput`).
     */
    fun isExternalOrPlatformMethod(
        owner: String,
        name: String,
        desc: String,
        typeResolver: net.morphismmc.lwjglx.tooling.graph.TypeResolver,
        externalGraph: ClassGraph? = null,
    ): Boolean {
        val visited = HashSet<String>()
        val queue = ArrayDeque<String>()
        for (sup in typeResolver.supertypesOf(owner)) {
            if (!sup.startsWith(BytecodeSupport.ORG_LWJGL_PREFIX) && visited.add(sup)) {
                queue.add(sup)
            }
        }
        if (visited.add(BytecodeSupport.JAVA_LANG_OBJECT)) {
            queue.add(BytecodeSupport.JAVA_LANG_OBJECT)
        }
        while (queue.isNotEmpty()) {
            val sup = queue.removeFirst()
            val node = BytecodeSupport.readPlatformClassNode(sup) ?: externalGraph?.nodes?.get(sup) ?: continue
            if (node.methods.orEmpty().any { it.name == name && it.desc == desc }) {
                return true
            }
            node.superName?.let { if (visited.add(it)) queue.add(it) }
            node.interfaces?.forEach { if (visited.add(it)) queue.add(it) }
        }
        return false
    }

    /**
     * Returns `true` iff [owner] in [effGraph] still inherits from non-`org.lwjgl.*` type
     * [targetExternalOwner] directly or transitively through [externalGraph] / JDK platform classes.
     */
    fun isExternalSupertypeReachable(
        owner: String,
        targetExternalOwner: String,
        effGraph: ClassGraph,
        externalGraph: ClassGraph?,
    ): Boolean {
        val visited = HashSet<String>()
        val queue = ArrayDeque<String>()
        effGraph.flattened[owner]?.supertypes.orEmpty().forEach { sup ->
            if (!sup.startsWith(BytecodeSupport.ORG_LWJGL_PREFIX) && visited.add(sup)) {
                queue.add(sup)
            }
        }
        while (queue.isNotEmpty()) {
            val sup = queue.removeFirst()
            if (sup == targetExternalOwner) return true
            val node = BytecodeSupport.readPlatformClassNode(sup) ?: externalGraph?.nodes?.get(sup) ?: continue
            node.superName?.let { if (visited.add(it)) queue.add(it) }
            node.interfaces?.forEach { if (visited.add(it)) queue.add(it) }
        }
        return false
    }
}
