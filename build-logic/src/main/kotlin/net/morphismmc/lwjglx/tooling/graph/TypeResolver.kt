package net.morphismmc.lwjglx.tooling.graph

import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import org.objectweb.asm.tree.ClassNode
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/**
 * Pure-ASM type hierarchy resolver for build-time stack-map frame computation and assignability
 * queries. Resolves classes from in-memory [ClassGraph]s, optional extra [ClassNode] maps, and
 * JDK platform classes via [ClassLoader.getPlatformClassLoader] resource streams without ever
 * calling `Class.forName`.
 */
class TypeResolver(
    private val graphs: List<ClassGraph>,
    private val extraNodes: Map<String, ClassNode> = emptyMap(),
) {
    constructor(vararg graphs: ClassGraph) : this(graphs.toList())

    private data class TypeInfo(
        val isInterface: Boolean,
        val superName: String?,
        val interfaces: List<String>,
    )

    private val infoCache = ConcurrentHashMap<String, TypeInfo>()
    private val supertypesCache = ConcurrentHashMap<String, Set<String>>()

    fun isInterface(internalName: String): Boolean = resolveInfo(internalName).isInterface

    fun superNameOf(internalName: String): String? = resolveInfo(internalName).superName

    /** Ordered transitive supertypes of [internalName]: superclass chain first, then interfaces. */
    fun supertypesOf(internalName: String): Set<String> =
        supertypesCache.computeIfAbsent(internalName) { name ->
            for (graph in graphs) {
                graph.flattened[name]?.supertypes?.let { return@computeIfAbsent it }
            }
            val out = LinkedHashSet<String>()

            fun walk(current: String) {
                val info = resolveInfo(current)
                info.superName?.let { sup ->
                    if (sup != name && out.add(sup)) {
                        walk(sup)
                    }
                }
                for (iface in info.interfaces) {
                    if (iface != name && out.add(iface)) {
                        walk(iface)
                    }
                }
            }
            walk(name)
            Collections.unmodifiableSet(out)
        }

    fun isAssignableFrom(
        superType: String,
        subType: String,
    ): Boolean = superType == subType || superType == JAVA_LANG_OBJECT || superType in supertypesOf(subType)

    /**
     * Least upper bound matching ASM [ClassWriter.getCommonSuperClass] semantics for StackMapTable
     * verification.
     */
    fun commonSuperClass(
        type1: String,
        type2: String,
    ): String {
        if (type1 == type2) return type1
        if (type1 == JAVA_LANG_OBJECT || type2 == JAVA_LANG_OBJECT) return JAVA_LANG_OBJECT
        if (isAssignableFrom(type1, type2)) return type1
        if (isAssignableFrom(type2, type1)) return type2
        if (isInterface(type1) || isInterface(type2)) return JAVA_LANG_OBJECT

        var current = superNameOf(type1)
        val seen = HashSet<String>()
        while (current != null && seen.add(current)) {
            if (isAssignableFrom(current, type2)) {
                return current
            }
            current = superNameOf(current)
        }
        return JAVA_LANG_OBJECT
    }

    /**
     * Returns an ASM [ClassWriter] configured with [ClassWriter.COMPUTE_FRAMES] whose
     * `getCommonSuperClass` resolves types purely via this [TypeResolver] without `Class.forName`.
     */
    fun frameComputingWriter(reader: ClassReader? = null): ClassWriter =
        if (reader != null) {
            object : ClassWriter(reader, COMPUTE_FRAMES) {
                override fun getCommonSuperClass(
                    type1: String,
                    type2: String,
                ): String = commonSuperClass(type1, type2)
            }
        } else {
            object : ClassWriter(COMPUTE_FRAMES) {
                override fun getCommonSuperClass(
                    type1: String,
                    type2: String,
                ): String = commonSuperClass(type1, type2)
            }
        }

    private fun resolveInfo(internalName: String): TypeInfo =
        infoCache.computeIfAbsent(internalName) { name ->
            if (name == JAVA_LANG_OBJECT) {
                return@computeIfAbsent TypeInfo(isInterface = false, superName = null, interfaces = emptyList())
            }
            extraNodes[name]?.let { return@computeIfAbsent toTypeInfo(it) }
            for (graph in graphs) {
                graph.nodes[name]?.let { return@computeIfAbsent toTypeInfo(it) }
            }
            readPlatformTypeInfo(name)
                ?: TypeInfo(isInterface = false, superName = JAVA_LANG_OBJECT, interfaces = emptyList())
        }

    private fun toTypeInfo(node: ClassNode): TypeInfo =
        TypeInfo(
            isInterface = (node.access and Opcodes.ACC_INTERFACE) != 0,
            superName = node.superName,
            interfaces = node.interfaces?.toList().orEmpty(),
        )

    private fun readPlatformTypeInfo(internalName: String): TypeInfo? {
        val resource = "$internalName.class"
        val stream = ClassLoader.getPlatformClassLoader().getResourceAsStream(resource) ?: return null
        val bytes = stream.use { it.readBytes() }
        val reader = ClassReader(bytes)
        return TypeInfo(
            isInterface = (reader.access and Opcodes.ACC_INTERFACE) != 0,
            superName = reader.superName,
            interfaces = reader.interfaces.toList(),
        )
    }

    companion object {
        const val JAVA_LANG_OBJECT = "java/lang/Object"
    }
}
