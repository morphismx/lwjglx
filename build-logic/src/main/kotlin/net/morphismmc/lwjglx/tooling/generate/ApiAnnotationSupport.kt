package net.morphismmc.lwjglx.tooling.generate

import net.morphismmc.lwjglx.tooling.graph.ClassGraph
import org.objectweb.asm.Opcodes
import org.objectweb.asm.tree.AnnotationNode
import org.objectweb.asm.tree.ClassNode
import java.util.TreeSet

/**
 * Shared helpers for `@LWJGL2Api` (`RetentionPolicy.CLASS`) provenance stamping and hand-written
 * annotation guard enforcement across `:shim:generateShims`, `:shim:finalizeShims`,
 * `:patch:verifyPatches`, and `:patch:bakePatches`.
 */
object ApiAnnotationSupport {
    const val LWJGL2_API_DESC = "Lnet/morphismmc/lwjglx/LWJGL2Api;"

    /** Package-private LWJGL 2 internal support classes exempt from `@LWJGL2Api` stamping. */
    val EXEMPT_INTERNAL_SUPPORT_CLASSES: Set<String> =
        setOf(
            "org/lwjgl/opengl/APIUtil",
            "org/lwjgl/opengl/StateTracker",
            "org/lwjgl/opengl/References",
        )

    fun isPublicOrProtectedApi(access: Int): Boolean =
        (access and (Opcodes.ACC_PUBLIC or Opcodes.ACC_PROTECTED)) != 0 &&
            (access and Opcodes.ACC_SYNTHETIC) == 0

    fun hasLwjgl2ApiAnnotation(
        visible: List<AnnotationNode>?,
        invisible: List<AnnotationNode>?,
    ): Boolean =
        visible?.any { it.desc == LWJGL2_API_DESC } == true ||
            invisible?.any { it.desc == LWJGL2_API_DESC } == true

    /** Checks whether a class or any of its fields/methods carries a pre-existing `@LWJGL2Api`. */
    fun findHandWrittenLwjgl2Api(node: ClassNode): List<String> {
        val found = ArrayList<String>()
        if (hasLwjgl2ApiAnnotation(node.visibleAnnotations, node.invisibleAnnotations)) {
            found += node.name
        }
        node.fields?.forEach { f ->
            if (hasLwjgl2ApiAnnotation(f.visibleAnnotations, f.invisibleAnnotations)) {
                found += "${node.name}.${f.name}:${f.desc}"
            }
        }
        node.methods?.forEach { m ->
            if (hasLwjgl2ApiAnnotation(m.visibleAnnotations, m.invisibleAnnotations)) {
                found += "${node.name}.${m.name}${m.desc}"
            }
        }
        return found
    }

    fun addLwjgl2ApiIfAbsent(
        annotations: MutableList<AnnotationNode>?,
        versions: List<String>,
    ): MutableList<AnnotationNode> {
        val list = annotations ?: ArrayList()
        if (versions.isEmpty() || list.any { it.desc == LWJGL2_API_DESC }) {
            return list
        }
        val sortedUnique = ArrayList(TreeSet(versions))
        val ann = AnnotationNode(LWJGL2_API_DESC)
        ann.values = ArrayList<Any>(listOf("value", sortedUnique))
        list.add(ann)
        return list
    }

    /**
     * Stamps `@LWJGL2Api` onto [node] and all its public/protected non-synthetic members using
     * dual-version [lwjgl2] baseline `origins`. Skips exempt internal support classes and
     * non-public classes.
     */
    fun stampClassAndPublicMembers(
        node: ClassNode,
        lwjgl2: ClassGraph,
    ) {
        if (node.name in EXEMPT_INTERNAL_SUPPORT_CLASSES) return
        if (!isPublicOrProtectedApi(node.access)) return

        val classVersions = lwjgl2.originsOfClass(node.name)
        if (classVersions.isNotEmpty()) {
            node.invisibleAnnotations = addLwjgl2ApiIfAbsent(node.invisibleAnnotations, classVersions)
        }

        node.fields?.forEach { f ->
            if (isPublicOrProtectedApi(f.access)) {
                val versions = lwjgl2.originsOfField(node.name, f.name, f.desc)
                if (versions.isNotEmpty()) {
                    f.invisibleAnnotations = addLwjgl2ApiIfAbsent(f.invisibleAnnotations, versions)
                }
            }
        }

        node.methods?.forEach { m ->
            if (m.name != "<clinit>" && isPublicOrProtectedApi(m.access)) {
                val versions = lwjgl2.originsOfMethod(node.name, m.name, m.desc)
                if (versions.isNotEmpty()) {
                    m.invisibleAnnotations = addLwjgl2ApiIfAbsent(m.invisibleAnnotations, versions)
                }
            }
        }
    }
}
