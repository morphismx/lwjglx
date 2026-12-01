package net.morphismmc.lwjglx.tooling.shim

import net.morphismmc.lwjglx.tooling.generate.ApiAnnotationSupport
import net.morphismmc.lwjglx.tooling.graph.ClassGraph
import net.morphismmc.lwjglx.tooling.graph.MemberSig
import net.morphismmc.lwjglx.tooling.graph.TypeResolver
import net.morphismmc.lwjglx.tooling.support.BytecodeSupport
import org.objectweb.asm.ClassReader
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.FieldInsnNode
import org.objectweb.asm.tree.MethodInsnNode
import org.objectweb.asm.tree.MethodNode
import java.util.TreeSet

/**
 * Tier 3 `VENDOR` shim analyzer & emitter: guarantees pure JVMS linkage safety (no primary
 * `native` methods, all referenced classes exist and are module-exported, all referenced members
 * exist and are visible under `MANUAL`/`STUB`/`PATCH` public/protected contracts), lets `MANUAL`
 * classes block dependency propagation into LWJGL 2 internals, prunes unreachable non-public
 * helpers against public/API roots, and emits Java 8 (`V1_8`), JSR-inlined bytecode.
 */
object VendorClosure {
    fun computeClosure(
        removedAll: List<String>,
        manualClasses: Set<String>,
        forwardClasses: Set<String>,
        rebindClasses: Set<String>,
        lwjgl2: ClassGraph,
        lwjgl3: ClassGraph,
        typeResolver: TypeResolver = TypeResolver(lwjgl2, lwjgl3),
    ): Set<String> {
        val candidates = LinkedHashSet<String>()
        for (name in removedAll) {
            if (name in manualClasses ||
                name in forwardClasses ||
                name in rebindClasses ||
                name == RebindEngine.CONTEXT_CAPABILITIES
            ) {
                continue
            }
            val node = lwjgl2.nodes[name] ?: continue
            val hasPrimaryNative =
                node.methods.orEmpty().any { m ->
                    (m.access and Opcodes.ACC_NATIVE) != 0 && !lwjgl2.isSecondaryOnlyMethod(name, m.name, m.desc)
                }
            if (hasPrimaryNative) continue
            if (hasUnlinkableStaticRef(name, lwjgl2, lwjgl3)) continue
            candidates += name
        }

        val platformMethodCache = HashMap<String, Boolean>()

        fun isInheritedPlatformMethod(
            owner: String,
            memberName: String,
            memberDesc: String,
        ): Boolean {
            val key = "$owner#$memberName#$memberDesc"
            return platformMethodCache.computeIfAbsent(key) {
                val visited = HashSet<String>()
                val queue = ArrayDeque<String>()
                for (sup in typeResolver.supertypesOf(owner)) {
                    if (!sup.startsWith(BytecodeSupport.ORG_LWJGL_PREFIX) && visited.add(sup)) queue.add(sup)
                }
                if (visited.add(BytecodeSupport.JAVA_LANG_OBJECT)) queue.add(BytecodeSupport.JAVA_LANG_OBJECT)
                while (queue.isNotEmpty()) {
                    val sup = queue.removeFirst()
                    val pNode = BytecodeSupport.readPlatformClassNode(sup) ?: continue
                    val match =
                        pNode.methods.orEmpty().any { m ->
                            m.name == memberName &&
                                m.desc == memberDesc &&
                                ApiAnnotationSupport.isPublicOrProtectedApi(m.access)
                        }
                    if (match) return@computeIfAbsent true
                    pNode.superName?.let { if (visited.add(it)) queue.add(it) }
                    pNode.interfaces?.forEach { if (visited.add(it)) queue.add(it) }
                }
                false
            }
        }

        fun isPublicStubTarget(target: String): Boolean {
            val targetNode = lwjgl2.nodes[target] ?: return false
            return ApiAnnotationSupport.isPublicOrProtectedApi(targetNode.access)
        }

        fun existsAtRuntime(target: String): Boolean {
            if (!target.startsWith(BytecodeSupport.ORG_LWJGL_PREFIX)) return true
            return target in lwjgl3.nodes ||
                target in candidates ||
                target in manualClasses ||
                target in forwardClasses ||
                target in rebindClasses ||
                target == RebindEngine.CONTEXT_CAPABILITIES ||
                isPublicStubTarget(target)
        }

        fun memberLinks(
            owner: String,
            memberName: String,
            memberDesc: String,
            isField: Boolean,
        ): Boolean {
            if (owner in candidates || owner in rebindClasses) {
                // Full original LWJGL 2 bytecode is emitted intact.
                return true
            }
            if (owner == RebindEngine.CONTEXT_CAPABILITIES) {
                if (!isField) {
                    return (memberName == "<init>" && (memberDesc == "()V" || memberDesc == "(Z)V")) ||
                        isInheritedPlatformMethod(owner, memberName, memberDesc)
                }
                val f2 = lwjgl2.flattened[owner]?.fields?.get(MemberSig(memberName, memberDesc))
                return f2 != null && ApiAnnotationSupport.isPublicOrProtectedApi(f2.access)
            }
            if (owner in lwjgl3.nodes) {
                if (memberName == "<init>" || memberName == "<clinit>") {
                    val cn3 = lwjgl3.nodes[owner] ?: return false
                    if (cn3.methods.orEmpty().any { it.name == memberName && it.desc == memberDesc }) return true
                    val cn2 = lwjgl2.nodes[owner] ?: return false
                    return cn2.methods.orEmpty().any {
                        it.name == memberName &&
                            it.desc == memberDesc &&
                            ApiAnnotationSupport.isPublicOrProtectedApi(it.access)
                    }
                }
                val sig = MemberSig(memberName, memberDesc)
                val flat3 = lwjgl3.flattened[owner]
                if (isField) {
                    if (flat3 != null && sig in flat3.fields) return true
                    val f2 = lwjgl2.flattened[owner]?.fields?.get(sig)
                    return f2 != null && ApiAnnotationSupport.isPublicOrProtectedApi(f2.access)
                } else {
                    if (flat3 != null && sig in flat3.exactMethods) return true
                    val m2 = lwjgl2.flattened[owner]?.exactMethods?.get(sig)
                    return (m2 != null && ApiAnnotationSupport.isPublicOrProtectedApi(m2.access)) ||
                        isInheritedPlatformMethod(owner, memberName, memberDesc)
                }
            }
            // MANUAL, FORWARD, and public STUB classes only guarantee their public/protected LWJGL 2
            // API contract (blocking propagation into LWJGL 2 private/package-private internals).
            if (owner in manualClasses || owner in forwardClasses || isPublicStubTarget(owner)) {
                if (memberName == "<init>") {
                    val cn2 = lwjgl2.nodes[owner] ?: return false
                    return cn2.methods.orEmpty().any {
                        it.name == "<init>" &&
                            it.desc == memberDesc &&
                            ApiAnnotationSupport.isPublicOrProtectedApi(it.access)
                    }
                }
                val flat2 = lwjgl2.flattened[owner] ?: return false
                val sig = MemberSig(memberName, memberDesc)
                return if (isField) {
                    val f2 = flat2.fields[sig]
                    f2 != null && ApiAnnotationSupport.isPublicOrProtectedApi(f2.access)
                } else {
                    val m2 = flat2.exactMethods[sig]
                    (m2 != null && ApiAnnotationSupport.isPublicOrProtectedApi(m2.access)) ||
                        isInheritedPlatformMethod(owner, memberName, memberDesc)
                }
            }
            return false
        }

        fun linksCleanly(name: String): Boolean {
            val dollar = name.lastIndexOf('$')
            if (dollar > 0) {
                val outer = name.substring(0, dollar)
                if (!existsAtRuntime(outer)) return false
            }

            for (ref in lwjgl2.outgoingRefs[name].orEmpty()) {
                if (!existsAtRuntime(ref)) return false
            }

            val full = lwjgl2.fullNode(name) ?: return true
            for (m in full.methods.orEmpty()) {
                if (lwjgl2.isSecondaryOnlyMethod(name, m.name, m.desc)) continue
                for (insn in m.instructions) {
                    when (insn) {
                        is MethodInsnNode -> {
                            val owner = BytecodeSupport.rawToInternalName(insn.owner) ?: continue
                            if (!owner.startsWith(BytecodeSupport.ORG_LWJGL_PREFIX) || owner == name) continue
                            if (!memberLinks(owner, insn.name, insn.desc, isField = false)) return false
                        }

                        is FieldInsnNode -> {
                            val owner = insn.owner
                            if (!owner.startsWith(BytecodeSupport.ORG_LWJGL_PREFIX) || owner == name) continue
                            if (!memberLinks(owner, insn.name, insn.desc, isField = true)) return false
                        }
                    }
                }
            }
            return true
        }

        var changed = true
        while (changed) {
            changed = false
            val iter = candidates.iterator()
            while (iter.hasNext()) {
                val name = iter.next()
                if (!linksCleanly(name)) {
                    iter.remove()
                    changed = true
                }
            }
        }

        return pruneUnreachableNonPublic(
            candidates = candidates,
            manualClasses = manualClasses,
            forwardClasses = forwardClasses,
            rebindClasses = rebindClasses,
            lwjgl2 = lwjgl2,
        )
    }

    /**
     * Collects `org.lwjgl.*` types referenced by the API signatures (`superName`, `interfaces`,
     * and `public`/`protected` fields & methods) of public/protected `MANUAL` classes (walking
     * transitively across package-private `MANUAL` supertypes such as `DrawableGL`).
     */
    fun collectManualSignatureTypes(
        manualClasses: Set<String>,
        lwjgl2: ClassGraph,
    ): Set<String> {
        val discovered = LinkedHashSet<String>()
        val visitedManual = HashSet<String>()
        val queue = ArrayDeque<String>()

        for (name in manualClasses) {
            val node = lwjgl2.nodes[name] ?: continue
            if (ApiAnnotationSupport.isPublicOrProtectedApi(node.access) && visitedManual.add(name)) {
                queue.add(name)
            }
        }

        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            val node = lwjgl2.nodes[current] ?: continue
            for (sigType in signatureTypesOf(node)) {
                if (!sigType.startsWith(BytecodeSupport.ORG_LWJGL_PREFIX)) continue
                discovered += sigType
                if (sigType in manualClasses && visitedManual.add(sigType)) {
                    queue.add(sigType)
                }
            }
        }
        return discovered
    }

    fun emitClass(
        name: String,
        lwjgl2: ClassGraph,
        typeResolver: TypeResolver,
    ): ByteArray {
        val raw = checkNotNull(lwjgl2.rawBytes(name))
        val node = ClassNode(Opcodes.ASM9)
        ClassReader(raw).accept(node, 0)
        node.version = maxOf(node.version, Opcodes.V1_8)

        val inlinedMethods = ArrayList<MethodNode>(node.methods.size)
        val existingMethodSigs = HashSet<MemberSig>()
        for (m in node.methods) {
            inlinedMethods += BytecodeSupport.inlineJsrIfNeeded(m)
            existingMethodSigs += MemberSig(m.name, m.desc)
        }

        // Preserve secondary-baseline-only (e.g. LWJGL 2.9.1) public/protected constants and pure methods.
        val existingFieldSigs = node.fields.orEmpty().mapTo(HashSet()) { MemberSig(it.name, it.desc) }
        lwjgl2.nodes[name]?.fields.orEmpty().forEach { f ->
            val sig = MemberSig(f.name, f.desc)
            if (sig !in existingFieldSigs &&
                lwjgl2.isSecondaryOnlyField(name, f.name, f.desc) &&
                ApiAnnotationSupport.isPublicOrProtectedApi(f.access) &&
                f.value != null &&
                (f.access and (Opcodes.ACC_STATIC or Opcodes.ACC_FINAL)) == (Opcodes.ACC_STATIC or Opcodes.ACC_FINAL)
            ) {
                node.fields.add(
                    org.objectweb.asm.tree
                        .FieldNode(Opcodes.ASM9, f.access, f.name, f.desc, f.signature, f.value),
                )
                existingFieldSigs += sig
            }
        }
        lwjgl2.fullSecondaryNode(name)?.methods.orEmpty().forEach { m ->
            val sig = MemberSig(m.name, m.desc)
            if (sig !in existingMethodSigs &&
                m.name != "<clinit>" &&
                (m.access and Opcodes.ACC_NATIVE) == 0 &&
                lwjgl2.isSecondaryOnlyMethod(name, m.name, m.desc) &&
                ApiAnnotationSupport.isPublicOrProtectedApi(m.access)
            ) {
                inlinedMethods += BytecodeSupport.inlineJsrIfNeeded(m)
                existingMethodSigs += sig
            }
        }
        node.methods = inlinedMethods

        ApiAnnotationSupport.stampClassAndPublicMembers(node, lwjgl2)
        val cw = typeResolver.frameComputingWriter()
        node.accept(cw)
        return cw.toByteArray()
    }

    private fun pruneUnreachableNonPublic(
        candidates: Set<String>,
        manualClasses: Set<String>,
        forwardClasses: Set<String>,
        rebindClasses: Set<String>,
        lwjgl2: ClassGraph,
    ): Set<String> {
        val keep = TreeSet<String>()
        val queue = ArrayDeque<String>()

        fun enqueue(name: String) {
            if (name in candidates && keep.add(name)) {
                queue.add(name)
            }
        }

        for (name in candidates) {
            val node = lwjgl2.nodes[name] ?: continue
            if (ApiAnnotationSupport.isPublicOrProtectedApi(node.access)) {
                enqueue(name)
            }
        }
        for (sigType in collectManualSignatureTypes(manualClasses, lwjgl2)) {
            enqueue(sigType)
        }
        for (root in forwardClasses) {
            lwjgl2.outgoingRefs[root].orEmpty().forEach(::enqueue)
        }
        for (root in rebindClasses) {
            lwjgl2.outgoingRefs[root].orEmpty().forEach(::enqueue)
        }

        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            val dollar = current.lastIndexOf('$')
            if (dollar > 0) {
                enqueue(current.substring(0, dollar))
            }
            lwjgl2.outgoingRefs[current].orEmpty().forEach(::enqueue)
        }

        return keep
    }

    private fun signatureTypesOf(node: ClassNode): Set<String> {
        val out = LinkedHashSet<String>()
        node.superName?.let { out += it }
        node.interfaces?.let { out += it }
        node.fields?.forEach { f ->
            if (ApiAnnotationSupport.isPublicOrProtectedApi(f.access)) {
                BytecodeSupport.elementInternalName(Type.getType(f.desc))?.let { out += it }
            }
        }
        node.methods?.forEach { m ->
            if (ApiAnnotationSupport.isPublicOrProtectedApi(m.access)) {
                Type.getArgumentTypes(m.desc).forEach { arg ->
                    BytecodeSupport.elementInternalName(arg)?.let { out += it }
                }
                BytecodeSupport.elementInternalName(Type.getReturnType(m.desc))?.let { out += it }
                m.exceptions?.let { out += it }
            }
        }
        return out
    }

    private fun hasUnlinkableStaticRef(
        name: String,
        lwjgl2: ClassGraph,
        lwjgl3: ClassGraph,
    ): Boolean {
        for (ref in lwjgl2.outgoingRefs[name].orEmpty()) {
            if (ref.startsWith(BytecodeSupport.ORG_LWJGL_PREFIX)) {
                if (ref !in lwjgl2.nodes && ref !in lwjgl3.nodes) return true
            } else if (!BytecodeSupport.isLinkableExternalClass(ref)) {
                return true
            }
        }
        return false
    }
}
