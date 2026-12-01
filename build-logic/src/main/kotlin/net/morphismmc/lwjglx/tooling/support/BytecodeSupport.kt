package net.morphismmc.lwjglx.tooling.support

import net.morphismmc.lwjglx.tooling.graph.ClassGraph
import org.objectweb.asm.ClassReader
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import org.objectweb.asm.commons.JSRInlinerAdapter
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.FieldNode
import org.objectweb.asm.tree.MethodNode
import java.io.File
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap

/**
 * Shared pure-ASM bytecode, platform-class lookup, and `.class` file helpers used across
 * `shim/`, `patch/`, `task/`, and `verify/`.
 */
object BytecodeSupport {
    const val JAVA_LANG_OBJECT = "java/lang/Object"
    const val ORG_LWJGL_PREFIX = "org/lwjgl/"

    private val platformPresenceCache = ConcurrentHashMap<String, Boolean>()
    private val platformNodeCache = ConcurrentHashMap<String, ClassNode>()
    private val missingPlatformNodes = ConcurrentHashMap.newKeySet<String>()
    private val bootModuleByPackage: Map<String, Module> by lazy {
        val map = HashMap<String, Module>()
        for (module in ModuleLayer.boot().modules()) {
            for (pkg in module.packages) {
                map[pkg] = module
            }
        }
        map
    }

    fun isPlatformClass(internalName: String): Boolean =
        platformPresenceCache.computeIfAbsent(internalName) { name ->
            ClassLoader.getPlatformClassLoader().getResource("$name.class") != null
        }

    /**
     * Checks whether a non-`org.lwjgl.*` external class can link cleanly on modern JVMs (Java 9+ JPMS)
     * without throwing `NoClassDefFoundError` or `IllegalAccessError`:
     * - Explicitly forbidden dead/non-portable prefixes (e.g. `sun/`, `com/sun/`, `com/apple/`,
     *   `org/objectweb/asm/`) are rejected.
     * - If the class's package belongs to a JDK boot module, the class resource must exist AND the
     *   owning module must unconditionally export that package to unnamed modules (`Module.isExported`).
     * - Other non-JDK external packages (e.g. optional JInput `net/java/games/input/`) are allowed.
     */
    fun isLinkableExternalClass(
        internalName: String,
        forbiddenPrefixes: List<String> = LWJGLMigrationRegistry.FORBIDDEN_VENDOR_EXTERNAL_PREFIXES,
    ): Boolean {
        if (forbiddenPrefixes.any { internalName.startsWith(it) }) return false
        val slash = internalName.lastIndexOf('/')
        val pkg = if (slash > 0) internalName.substring(0, slash).replace('/', '.') else ""
        val bootModule = bootModuleByPackage[pkg]
        if (bootModule != null) {
            return bootModule.isExported(pkg) && isPlatformClass(internalName)
        }
        return true
    }

    fun readPlatformClassNode(internalName: String): ClassNode? {
        platformNodeCache[internalName]?.let { return it }
        if (internalName in missingPlatformNodes) return null
        val stream = ClassLoader.getPlatformClassLoader().getResourceAsStream("$internalName.class")
        if (stream == null) {
            missingPlatformNodes += internalName
            return null
        }
        val bytes = stream.use { it.readBytes() }
        val node =
            ClassNode(Opcodes.ASM9).also {
                ClassReader(bytes).accept(it, ClassReader.SKIP_CODE or ClassReader.SKIP_DEBUG or ClassReader.SKIP_FRAMES)
            }
        return platformNodeCache.putIfAbsent(internalName, node) ?: node
    }

    /** Resolves the simplest accessible constructor descriptor on [superName] without `Class.forName`. */
    fun resolveSuperCall(
        superName: String,
        lwjgl2: ClassGraph,
        lwjgl3: ClassGraph,
    ): String {
        if (superName == JAVA_LANG_OBJECT) return "()V"
        val node = lwjgl3.nodes[superName] ?: lwjgl2.nodes[superName] ?: readPlatformClassNode(superName)
        val ctors =
            node
                ?.methods
                .orEmpty()
                .filter { it.name == "<init>" && (it.access and Opcodes.ACC_PRIVATE) == 0 }
        if (ctors.isEmpty()) return "()V"
        ctors.firstOrNull { it.desc == "()V" }?.let { return it.desc }
        return ctors.minBy { Type.getArgumentTypes(it.desc).size }.desc
    }

    fun pushDefaultValue(
        mv: MethodVisitor,
        type: Type,
    ) {
        when (type.sort) {
            Type.BOOLEAN, Type.BYTE, Type.CHAR, Type.SHORT, Type.INT -> mv.visitInsn(Opcodes.ICONST_0)
            Type.LONG -> mv.visitInsn(Opcodes.LCONST_0)
            Type.FLOAT -> mv.visitInsn(Opcodes.FCONST_0)
            Type.DOUBLE -> mv.visitInsn(Opcodes.DCONST_0)
            else -> mv.visitInsn(Opcodes.ACONST_NULL)
        }
    }

    fun inlineJsrIfNeeded(method: MethodNode): MethodNode {
        if (method.instructions == null || method.instructions.size() == 0) return method
        var hasJsr = false
        for (insn in method.instructions) {
            if (insn.opcode == Opcodes.JSR || insn.opcode == Opcodes.RET) {
                hasJsr = true
                break
            }
        }
        if (!hasJsr) return method
        val exceptions = method.exceptions?.toTypedArray()
        val out = MethodNode(Opcodes.ASM9, method.access, method.name, method.desc, method.signature, exceptions)
        method.accept(JSRInlinerAdapter(out, method.access, method.name, method.desc, method.signature, exceptions))
        return out
    }

    fun isSupportedCompileConstantDesc(desc: String): Boolean =
        desc == "Z" ||
            desc == "B" ||
            desc == "C" ||
            desc == "S" ||
            desc == "I" ||
            desc == "J" ||
            desc == "F" ||
            desc == "D" ||
            desc == "Ljava/lang/String;"

    fun isCompileConstantField(field: FieldNode): Boolean =
        (field.access and Opcodes.ACC_STATIC) != 0 &&
            (field.access and Opcodes.ACC_FINAL) != 0 &&
            field.value != null &&
            isSupportedCompileConstantDesc(field.desc)

    fun isPublicCompileConstantField(field: FieldNode): Boolean =
        (field.access and Opcodes.ACC_PUBLIC) != 0 &&
            (field.access and Opcodes.ACC_SYNTHETIC) == 0 &&
            isCompileConstantField(field)

    fun elementInternalName(type: Type): String? {
        var t = type
        while (t.sort == Type.ARRAY) t = t.elementType
        return if (t.sort == Type.OBJECT) t.internalName else null
    }

    fun rawToInternalName(raw: String): String? = if (raw.startsWith("[")) elementInternalName(Type.getType(raw)) else raw

    fun paramsPrefix(methodDesc: String): String = methodDesc.substring(0, methodDesc.indexOf(')') + 1)

    fun writeClassFile(
        rootDir: File,
        internalName: String,
        bytes: ByteArray,
    ) {
        val target = File(rootDir, "$internalName.class")
        target.parentFile.mkdirs()
        target.writeBytes(bytes)
    }

    fun collectClassFiles(roots: Iterable<File>): List<File> =
        roots
            .flatMap { root ->
                when {
                    root.isDirectory -> root.walkTopDown().filter { it.isFile && it.name.endsWith(".class") }.toList()
                    root.isFile && root.name.endsWith(".class") -> listOf(root)
                    else -> emptyList()
                }
            }.sortedBy { it.invariantSeparatorsPath }

    fun collectClassFilesByInternalName(roots: Iterable<File>): Map<String, File> {
        val out = TreeMap<String, File>()
        for (file in collectClassFiles(roots)) {
            val name = ClassReader(file.readBytes()).className
            out[name] = file
        }
        return out
    }
}
