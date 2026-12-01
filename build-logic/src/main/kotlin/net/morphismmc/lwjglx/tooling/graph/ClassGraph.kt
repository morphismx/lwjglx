package net.morphismmc.lwjglx.tooling.graph

import org.objectweb.asm.ClassReader
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.FieldNode
import org.objectweb.asm.tree.MethodNode
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections
import java.util.TreeMap
import java.util.TreeSet
import java.util.concurrent.ConcurrentHashMap
import java.util.jar.JarFile

/** Member identity: JVM name + erased descriptor, e.g. `size()I`. */
data class MemberSig(
    val name: String,
    val desc: String,
)

/** One version-labeled classpath baseline (e.g. LWJGL `2.9.4-nightly-20150209` or `2.9.1`). */
data class LabeledBaseline(
    val version: String,
    val entries: Collection<Path>,
)

/** A method resolved through the hierarchy; [owner] is the declaring class. */
class ResolvedMethod internal constructor(
    val owner: String,
    val node: MethodNode,
) {
    val name: String get() = node.name
    val desc: String get() = node.desc
    val sig: MemberSig get() = MemberSig(name, desc)
    val access: Int get() = node.access
    val isPrivate: Boolean get() = node.access and Opcodes.ACC_PRIVATE != 0
    val isStatic: Boolean get() = node.access and Opcodes.ACC_STATIC != 0

    override fun toString(): String = "$owner.$name$desc"
}

/** A field resolved through the hierarchy; [owner] is the declaring class. */
class ResolvedField internal constructor(
    val owner: String,
    val node: FieldNode,
) {
    val name: String get() = node.name
    val desc: String get() = node.desc
    val sig: MemberSig get() = MemberSig(name, desc)
    val access: Int get() = node.access
    val isPrivate: Boolean get() = node.access and Opcodes.ACC_PRIVATE != 0
    val isStatic: Boolean get() = node.access and Opcodes.ACC_STATIC != 0

    override fun toString(): String = "$owner.$name:$desc"
}

/**
 * Hierarchy-flattened view of one class, computed top-down so lookups are O(1).
 */
class FlattenedClass internal constructor(
    val name: String,
    /** Ordered transitive closure of `superName` + `interfaces` (superclass chain first). */
    val supertypes: Set<String>,
    /** Exact-signature lookup; subclass overrides parent; no `<init>`/`<clinit>`/ancestor-private. */
    val exactMethods: Map<MemberSig, ResolvedMethod>,
    /** Overload candidates by JVM name. */
    val methodsByName: Map<String, List<ResolvedMethod>>,
    /** JVMS §5.4.3.2 order: self -> direct superinterfaces (recursive, declared order) -> superclass. */
    val fields: Map<MemberSig, ResolvedField>,
)

/**
 * Immutable in-memory view of a classpath (or merged multi-version baseline): raw class bytes,
 * lightweight ASM tree nodes, lazy full nodes with instructions & LVT, dependency edges,
 * flattened hierarchies, and per-class/per-member version provenance.
 */
class ClassGraph private constructor(
    private val rawBytes: Map<String, ByteArray>,
    private val secondaryRawBytes: Map<String, ByteArray>,
    val nodes: Map<String, ClassNode>,
    /** name -> internal names of classes it references (Constant Pool + member descriptors). */
    val outgoingRefs: Map<String, Set<String>>,
    /** name -> classes that reference it. */
    val incomingRefs: Map<String, Set<String>>,
    val flattened: Map<String, FlattenedClass>,
    val primaryVersion: String?,
    val classOrigins: Map<String, List<String>>,
    private val declaredMethodOrigins: Map<String, Map<MemberSig, List<String>>>,
    private val declaredFieldOrigins: Map<String, Map<MemberSig, List<String>>>,
    val secondaryOnlyClasses: Set<String>,
    private val secondaryOnlyMethods: Map<String, Set<MemberSig>>,
    private val secondaryOnlyFields: Map<String, Set<MemberSig>>,
) {
    private val fullNodeCache = ConcurrentHashMap<String, ClassNode>()
    private val secondaryFullNodeCache = ConcurrentHashMap<String, ClassNode>()
    private val resolver: TypeResolver by lazy { TypeResolver(this) }

    /** Defensive copy; `null` when [name] is not in the graph. */
    fun rawBytes(name: String): ByteArray? = rawBytes[name]?.clone()

    /**
     * Lazy full [ClassNode] parsed with instructions, debug info, and `LocalVariableTable`
     * intact; `null` when [name] is not in the graph.
     */
    fun fullNode(name: String): ClassNode? {
        val bytes = rawBytes[name] ?: return null
        return fullNodeCache.computeIfAbsent(name) {
            ClassNode().also { node -> ClassReader(bytes).accept(node, 0) }
        }
    }

    /** Lazy full [ClassNode] from secondary baseline bytes when present (for secondary-only members). */
    fun fullSecondaryNode(name: String): ClassNode? {
        val bytes = secondaryRawBytes[name] ?: return null
        return secondaryFullNodeCache.computeIfAbsent(name) {
            ClassNode().also { node -> ClassReader(bytes).accept(node, 0) }
        }
    }

    /** Sorted, deduplicated baseline version strings containing [internalName]. */
    fun originsOfClass(internalName: String): List<String> = classOrigins[internalName].orEmpty()

    /** Sorted, deduplicated baseline version strings declaring or inheriting [name]+[desc] on [owner]. */
    fun originsOfMethod(
        owner: String,
        name: String,
        desc: String,
    ): List<String> {
        val sig = MemberSig(name, desc)
        declaredMethodOrigins[owner]?.get(sig)?.let { return it }
        val resolved = flattened[owner]?.exactMethods?.get(sig) ?: return originsOfClass(owner)
        val ownerVersions = classOrigins[owner].orEmpty().toSet()
        val declVersions = declaredMethodOrigins[resolved.owner]?.get(sig).orEmpty()
        if (ownerVersions.isEmpty()) return declVersions
        val intersection = declVersions.filter { it in ownerVersions }
        return if (intersection.isNotEmpty()) intersection else declVersions
    }

    /** Sorted, deduplicated baseline version strings declaring or inheriting [name]:[desc] on [owner]. */
    fun originsOfField(
        owner: String,
        name: String,
        desc: String,
    ): List<String> {
        val sig = MemberSig(name, desc)
        declaredFieldOrigins[owner]?.get(sig)?.let { return it }
        val resolved = flattened[owner]?.fields?.get(sig) ?: return originsOfClass(owner)
        val ownerVersions = classOrigins[owner].orEmpty().toSet()
        val declVersions = declaredFieldOrigins[resolved.owner]?.get(sig).orEmpty()
        if (ownerVersions.isEmpty()) return declVersions
        val intersection = declVersions.filter { it in ownerVersions }
        return if (intersection.isNotEmpty()) intersection else declVersions
    }

    /** Whether [internalName] exists only in a secondary baseline (not in the primary baseline). */
    fun isSecondaryOnly(internalName: String): Boolean = internalName in secondaryOnlyClasses

    /** Whether method [name]+[desc] on [owner] exists only in a secondary baseline. */
    fun isSecondaryOnlyMethod(
        owner: String,
        name: String,
        desc: String,
    ): Boolean = owner in secondaryOnlyClasses || MemberSig(name, desc) in secondaryOnlyMethods[owner].orEmpty()

    /** Whether field [name]:[desc] on [owner] exists only in a secondary baseline. */
    fun isSecondaryOnlyField(
        owner: String,
        name: String,
        desc: String,
    ): Boolean = owner in secondaryOnlyClasses || MemberSig(name, desc) in secondaryOnlyFields[owner].orEmpty()

    fun isAssignableFrom(
        superType: String,
        subType: String,
    ): Boolean = resolver.isAssignableFrom(superType, subType)

    /** Least upper bound using pure-ASM [TypeResolver]; `java/lang/Object` as last resort. */
    fun commonSuperClass(
        type1: String,
        type2: String,
    ): String = resolver.commonSuperClass(type1, type2)

    companion object {
        private const val CONSTANT_CLASS = 7
        private const val MAX_MULTI_RELEASE = 21
        private val VERSIONED_ENTRY = Regex("""META-INF/versions/(\d+)/(.+)""")

        private class RawScan(
            val rawBytes: Map<String, ByteArray>,
            val nodes: Map<String, ClassNode>,
            val outgoingRefs: Map<String, Set<String>>,
        )

        fun read(
            entries: Collection<Path>,
            version: String? = null,
        ): ClassGraph {
            if (version != null) {
                return readMerged(listOf(LabeledBaseline(version, entries)))
            }
            val scan = scanEntries(entries)
            val incoming = buildIncoming(scan.outgoingRefs)
            return ClassGraph(
                rawBytes = Collections.unmodifiableMap(scan.rawBytes),
                secondaryRawBytes = emptyMap(),
                nodes = Collections.unmodifiableMap(scan.nodes),
                outgoingRefs = Collections.unmodifiableMap(scan.outgoingRefs),
                incomingRefs = Collections.unmodifiableMap(incoming),
                flattened = Collections.unmodifiableMap(flatten(scan.nodes)),
                primaryVersion = null,
                classOrigins = emptyMap(),
                declaredMethodOrigins = emptyMap(),
                declaredFieldOrigins = emptyMap(),
                secondaryOnlyClasses = emptySet(),
                secondaryOnlyMethods = emptyMap(),
                secondaryOnlyFields = emptyMap(),
            )
        }

        /**
         * Reads and merges one or more version-labeled baselines. The first baseline is primary
         * (its class bytes, hierarchy, and member definitions win on overlap); subsequent baselines
         * contribute additional classes and members tagged with `origins` and `isSecondaryOnly`.
         */
        fun readMerged(baselines: List<LabeledBaseline>): ClassGraph {
            require(baselines.isNotEmpty()) { "At least one baseline is required" }

            val primary = baselines.first()
            val primaryScan = scanEntries(primary.entries)

            val mergedRawBytes = LinkedHashMap<String, ByteArray>(primaryScan.rawBytes)
            val secondaryRawBytes = LinkedHashMap<String, ByteArray>()
            val mergedNodes = LinkedHashMap<String, ClassNode>()
            val mergedOutgoing = LinkedHashMap<String, Set<String>>(primaryScan.outgoingRefs)

            val classOriginSets = LinkedHashMap<String, TreeSet<String>>()
            val methodOriginSets = LinkedHashMap<String, MutableMap<MemberSig, TreeSet<String>>>()
            val fieldOriginSets = LinkedHashMap<String, MutableMap<MemberSig, TreeSet<String>>>()

            val secondaryOnlyClasses = LinkedHashSet<String>()
            val secondaryOnlyMethods = LinkedHashMap<String, MutableSet<MemberSig>>()
            val secondaryOnlyFields = LinkedHashMap<String, MutableSet<MemberSig>>()

            for ((name, node) in primaryScan.nodes) {
                val copy = shallowCloneClassNode(node)
                mergedNodes[name] = copy
                classOriginSets.getOrPut(name) { TreeSet() } += primary.version
                val mMap = methodOriginSets.getOrPut(name) { LinkedHashMap() }
                copy.methods?.forEach { m -> mMap.getOrPut(MemberSig(m.name, m.desc)) { TreeSet() } += primary.version }
                val fMap = fieldOriginSets.getOrPut(name) { LinkedHashMap() }
                copy.fields?.forEach { f -> fMap.getOrPut(MemberSig(f.name, f.desc)) { TreeSet() } += primary.version }
            }

            for ((version, entries) in baselines.drop(1)) {
                val secScan = scanEntries(entries)
                for ((name, secNode) in secScan.nodes) {
                    val secBytes = secScan.rawBytes.getValue(name)
                    secondaryRawBytes.putIfAbsent(name, secBytes)
                    classOriginSets.getOrPut(name) { TreeSet() } += version

                    val existing = mergedNodes[name]
                    if (existing == null) {
                        mergedRawBytes[name] = secBytes
                        val copy = shallowCloneClassNode(secNode)
                        mergedNodes[name] = copy
                        mergedOutgoing[name] = secScan.outgoingRefs.getValue(name)
                        secondaryOnlyClasses += name

                        val mMap = methodOriginSets.getOrPut(name) { LinkedHashMap() }
                        copy.methods?.forEach { m ->
                            mMap.getOrPut(MemberSig(m.name, m.desc)) { TreeSet() } += version
                        }
                        val fMap = fieldOriginSets.getOrPut(name) { LinkedHashMap() }
                        copy.fields?.forEach { f ->
                            fMap.getOrPut(MemberSig(f.name, f.desc)) { TreeSet() } += version
                        }
                    } else {
                        val mMap = methodOriginSets.getOrPut(name) { LinkedHashMap() }
                        val existingMethodSigs =
                            existing.methods.mapTo(HashSet()) { MemberSig(it.name, it.desc) }
                        secNode.methods?.forEach { m ->
                            val sig = MemberSig(m.name, m.desc)
                            mMap.getOrPut(sig) { TreeSet() } += version
                            if (sig !in existingMethodSigs) {
                                existing.methods.add(m)
                                existingMethodSigs += sig
                                if (name !in secondaryOnlyClasses) {
                                    secondaryOnlyMethods.getOrPut(name) { LinkedHashSet() } += sig
                                }
                            }
                        }

                        val fMap = fieldOriginSets.getOrPut(name) { LinkedHashMap() }
                        val existingFieldSigs =
                            existing.fields.mapTo(HashSet()) { MemberSig(it.name, it.desc) }
                        secNode.fields?.forEach { f ->
                            val sig = MemberSig(f.name, f.desc)
                            fMap.getOrPut(sig) { TreeSet() } += version
                            if (sig !in existingFieldSigs) {
                                existing.fields.add(f)
                                existingFieldSigs += sig
                                if (name !in secondaryOnlyClasses) {
                                    secondaryOnlyFields.getOrPut(name) { LinkedHashSet() } += sig
                                }
                            }
                        }
                    }
                }
            }

            val incoming = buildIncoming(mergedOutgoing)

            return ClassGraph(
                rawBytes = Collections.unmodifiableMap(mergedRawBytes),
                secondaryRawBytes = Collections.unmodifiableMap(secondaryRawBytes),
                nodes = Collections.unmodifiableMap(mergedNodes),
                outgoingRefs = Collections.unmodifiableMap(mergedOutgoing),
                incomingRefs = Collections.unmodifiableMap(incoming),
                flattened = Collections.unmodifiableMap(flatten(mergedNodes)),
                primaryVersion = primary.version,
                classOrigins = Collections.unmodifiableMap(classOriginSets.mapValues { it.value.toList() }),
                declaredMethodOrigins =
                    Collections.unmodifiableMap(
                        methodOriginSets.mapValues { (_, m) ->
                            Collections.unmodifiableMap(m.mapValues { it.value.toList() })
                        },
                    ),
                declaredFieldOrigins =
                    Collections.unmodifiableMap(
                        fieldOriginSets.mapValues { (_, f) ->
                            Collections.unmodifiableMap(f.mapValues { it.value.toList() })
                        },
                    ),
                secondaryOnlyClasses = Collections.unmodifiableSet(secondaryOnlyClasses),
                secondaryOnlyMethods =
                    Collections.unmodifiableMap(
                        secondaryOnlyMethods.mapValues { Collections.unmodifiableSet(it.value) },
                    ),
                secondaryOnlyFields =
                    Collections.unmodifiableMap(
                        secondaryOnlyFields.mapValues { Collections.unmodifiableSet(it.value) },
                    ),
            )
        }

        private fun scanEntries(entries: Collection<Path>): RawScan {
            val rawBytes = LinkedHashMap<String, ByteArray>()
            val nodes = LinkedHashMap<String, ClassNode>()
            val outgoing = LinkedHashMap<String, Set<String>>()

            for (entry in entries) {
                if (!Files.exists(entry)) continue
                for (bytes in classBytes(entry)) {
                    val reader = ClassReader(bytes)
                    val name = reader.className ?: continue
                    if (!rawBytes.containsKey(name)) {
                        rawBytes[name] = bytes
                        val node = ClassNode()
                        reader.accept(node, ClassReader.SKIP_CODE or ClassReader.SKIP_DEBUG)
                        nodes[name] = node
                        outgoing[name] = Collections.unmodifiableSet(scanRefs(node, reader))
                    }
                }
            }
            return RawScan(rawBytes, nodes, outgoing)
        }

        private fun shallowCloneClassNode(src: ClassNode): ClassNode =
            ClassNode().apply {
                version = src.version
                access = src.access
                name = src.name
                signature = src.signature
                superName = src.superName
                interfaces = ArrayList(src.interfaces.orEmpty())
                sourceFile = src.sourceFile
                sourceDebug = src.sourceDebug
                outerClass = src.outerClass
                outerMethod = src.outerMethod
                outerMethodDesc = src.outerMethodDesc
                visibleAnnotations = src.visibleAnnotations?.let(::ArrayList)
                invisibleAnnotations = src.invisibleAnnotations?.let(::ArrayList)
                visibleTypeAnnotations = src.visibleTypeAnnotations?.let(::ArrayList)
                invisibleTypeAnnotations = src.invisibleTypeAnnotations?.let(::ArrayList)
                innerClasses = ArrayList(src.innerClasses.orEmpty())
                nestHostClass = src.nestHostClass
                nestMembers = src.nestMembers?.let(::ArrayList)
                fields = ArrayList(src.fields.orEmpty())
                methods = ArrayList(src.methods.orEmpty())
            }

        private fun buildIncoming(outgoing: Map<String, Set<String>>): Map<String, Set<String>> {
            val incoming = HashMap<String, MutableSet<String>>()
            for ((src, targets) in outgoing) {
                for (target in targets) {
                    incoming.getOrPut(target) { LinkedHashSet() } += src
                }
            }
            return incoming.mapValues { Collections.unmodifiableSet(it.value) }
        }

        /** Constant-Pool scan: CONSTANT_Class_info entries plus member-descriptor supplements. */
        private fun scanRefs(
            node: ClassNode,
            reader: ClassReader,
        ): MutableSet<String> {
            val refs = LinkedHashSet<String>()
            val buf = CharArray(reader.maxStringLength)
            for (i in 1 until reader.itemCount) {
                val offset = reader.getItem(i)
                if (offset <= 0) continue
                if (reader.readByte(offset - 1) == CONSTANT_CLASS) {
                    addTypeName(reader.readUTF8(offset, buf), refs)
                }
            }
            addTypeName(node.superName, refs)
            node.interfaces?.forEach { addTypeName(it, refs) }
            node.fields?.forEach { addType(Type.getType(it.desc), refs) }
            node.methods?.forEach { m ->
                Type.getArgumentTypes(m.desc).forEach { addType(it, refs) }
                addType(Type.getReturnType(m.desc), refs)
            }
            refs.remove(node.name)
            return refs
        }

        private fun addTypeName(
            raw: String?,
            refs: MutableSet<String>,
        ) {
            if (raw.isNullOrEmpty()) return
            if (raw[0] == '[') addType(Type.getType(raw), refs) else refs += raw
        }

        private fun addType(
            type: Type,
            refs: MutableSet<String>,
        ) {
            var t = type
            while (t.sort == Type.ARRAY) t = t.elementType
            if (t.sort == Type.OBJECT) refs += t.internalName
        }

        /** Class-file payloads of one classpath entry, multi-release overrides applied. */
        private fun classBytes(entry: Path): List<ByteArray> =
            if (Files.isDirectory(entry)) directoryClassBytes(entry) else jarClassBytes(entry)

        private fun directoryClassBytes(root: Path): List<ByteArray> {
            val best = TreeMap<String, Pair<Int, ByteArray>>()
            for (file in root.toFile().walkTopDown()) {
                if (!file.isFile || !file.name.endsWith(".class")) continue
                val rel = root.relativize(file.toPath()).toString().replace(File.separatorChar, '/')
                val (logical, version) = logicalPath(rel) ?: continue
                if (!logical.endsWith(".class") || isSkipped(logical)) continue
                val prev = best[logical]
                if (prev == null || prev.first < version) best[logical] = version to file.readBytes()
            }
            return best.values.map { it.second }
        }

        private fun jarClassBytes(jarPath: Path): List<ByteArray> {
            val best = TreeMap<String, Pair<Int, ByteArray>>()
            JarFile(jarPath.toFile()).use { jar ->
                for (e in jar.entries()) {
                    if (e.isDirectory || !e.name.endsWith(".class")) continue
                    val (logical, version) = logicalPath(e.name) ?: continue
                    if (!logical.endsWith(".class") || isSkipped(logical)) continue
                    val prev = best[logical]
                    if (prev == null || prev.first < version) {
                        best[logical] = version to jar.getInputStream(e).readBytes()
                    }
                }
            }
            return best.values.map { it.second }
        }

        /** `(entry path, release version)`; `null` = versioned entry above Java 21. */
        private fun logicalPath(path: String): Pair<String, Int>? {
            val m = VERSIONED_ENTRY.matchEntire(path) ?: return path to 0
            val version = m.groupValues[1].toInt()
            return if (version > MAX_MULTI_RELEASE) null else m.groupValues[2] to version
        }

        private fun isSkipped(logicalPath: String): Boolean = logicalPath.substringAfterLast('/') == "module-info.class"

        /** Top-down hierarchy flattening in topological order (supertypes first). */
        private fun flatten(nodes: Map<String, ClassNode>): Map<String, FlattenedClass> {
            val done = LinkedHashMap<String, FlattenedClass>(nodes.size)
            val visiting = HashSet<String>()

            fun visit(name: String) {
                if (name in done || name in visiting) return
                val node = nodes[name] ?: return
                visiting += name
                node.superName?.let(::visit)
                node.interfaces?.forEach(::visit)
                visiting -= name
                done[name] = flattenNode(name, node, done)
            }
            nodes.keys.forEach(::visit)
            return done
        }

        private fun flattenNode(
            name: String,
            node: ClassNode,
            done: Map<String, FlattenedClass>,
        ): FlattenedClass {
            val supertypes = LinkedHashSet<String>()

            fun absorb(superName: String) {
                if (superName == name || !supertypes.add(superName)) return
                done[superName]?.supertypes?.forEach(::absorb)
            }
            node.superName?.let(::absorb)
            node.interfaces?.forEach(::absorb)

            val methods = LinkedHashMap<MemberSig, ResolvedMethod>()

            fun merge(
                inherited: Map<MemberSig, ResolvedMethod>?,
                keepExisting: Boolean,
            ) {
                inherited?.forEach { (sig, m) ->
                    if (m.isPrivate) return@forEach
                    if (keepExisting) methods.putIfAbsent(sig, m) else methods[sig] = m
                }
            }
            merge(node.superName?.let(done::get)?.exactMethods, keepExisting = false)
            node.interfaces?.forEach { merge(done[it]?.exactMethods, keepExisting = true) }
            node.methods?.forEach { m ->
                if (m.name != "<init>" && m.name != "<clinit>") {
                    methods[MemberSig(m.name, m.desc)] = ResolvedMethod(name, m)
                }
            }
            val byName =
                methods.values
                    .asSequence()
                    .distinct()
                    .groupBy { it.name }

            val fields = LinkedHashMap<MemberSig, ResolvedField>()
            node.fields?.forEach { f -> fields[MemberSig(f.name, f.desc)] = ResolvedField(name, f) }
            node.interfaces?.forEach { i ->
                done[i]?.fields?.forEach { (sig, f) -> fields.putIfAbsent(sig, f) }
            }
            node.superName?.let { s ->
                done[s]?.fields?.forEach { (sig, f) ->
                    if (!f.isPrivate) fields.putIfAbsent(sig, f)
                }
            }

            return FlattenedClass(
                name = name,
                supertypes = Collections.unmodifiableSet(supertypes),
                exactMethods = Collections.unmodifiableMap(methods),
                methodsByName = Collections.unmodifiableMap(byName),
                fields = Collections.unmodifiableMap(fields),
            )
        }
    }
}
