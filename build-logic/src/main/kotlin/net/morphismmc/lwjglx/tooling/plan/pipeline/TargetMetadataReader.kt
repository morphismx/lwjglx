package net.morphismmc.lwjglx.tooling.plan.pipeline

import net.morphismmc.lwjglx.tooling.graph.ClassGraph
import net.morphismmc.lwjglx.tooling.graph.MemberSig
import net.morphismmc.lwjglx.tooling.plan.MethodRef
import net.morphismmc.lwjglx.tooling.plan.NativeBuffer
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import org.objectweb.asm.TypeReference
import org.objectweb.asm.tree.AnnotationNode
import org.objectweb.asm.tree.MethodNode
import org.objectweb.asm.tree.TypeAnnotationNode
import java.util.concurrent.ConcurrentHashMap

internal data class ParamMeta(
    val index: Int,
    val type: Type,
    val name: String?,
    val cType: CType?,
    val nullable: Boolean,
) {
    val nativeType: String? get() = cType?.raw
}

internal data class MethodMeta(
    val method: MethodRef,
    val returnType: Type,
    val returnCType: CType?,
    val returnNullable: Boolean,
    val params: List<ParamMeta>,
) {
    val owner: String get() = method.owner
    val name: String get() = method.name
    val desc: String get() = method.desc
    val isStatic: Boolean get() = method.isStatic
    val returnNativeType: String? get() = returnCType?.raw
}

/**
 * Pipeline Stage 2: lazily indexes `@NativeType`, `@Nullable`, and `MethodParameters`/`LocalVariableTable`
 * parameter names per LWJGL 3 target class, inheriting missing metadata onto unsafe `n*` methods from
 * paired safe overloads without re-scanning class bytecode.
 */
internal class TargetMetadataReader(
    private val graph: ClassGraph,
) {
    private class ClassMetaIndex(
        val rawBySig: Map<MemberSig, MethodMeta>,
        val rawByName: Map<String, List<MethodMeta>>,
    ) {
        val resolvedCache = ConcurrentHashMap<MemberSig, MethodMeta>()
    }

    private val classIndexCache = ConcurrentHashMap<String, ClassMetaIndex>()

    fun read(target: MethodRef): MethodMeta? {
        val index = classIndexCache[target.owner] ?: loadClassIndex(target.owner) ?: return null
        val sig = MemberSig(target.name, target.desc)
        index.resolvedCache[sig]?.let { return it }

        val raw = index.rawBySig[sig] ?: return null
        val computed =
            if (!isUnsafeNMethod(raw.name) || !needsInheritance(raw)) {
                raw
            } else {
                inheritFromSafeCompanions(index, raw)
            }
        return index.resolvedCache.putIfAbsent(sig, computed) ?: computed
    }

    private fun loadClassIndex(owner: String): ClassMetaIndex? {
        val fullClass = graph.fullNode(owner) ?: return null
        val rawBySig = HashMap<MemberSig, MethodMeta>()
        val rawByName = HashMap<String, MutableList<MethodMeta>>()
        for (method in fullClass.methods.orEmpty()) {
            val raw = extractRaw(fullClass.name, method)
            rawBySig[MemberSig(method.name, method.desc)] = raw
            rawByName.getOrPut(method.name) { ArrayList() } += raw
        }
        val built = ClassMetaIndex(rawBySig, rawByName)
        return classIndexCache.putIfAbsent(owner, built) ?: built
    }

    private fun needsInheritance(raw: MethodMeta): Boolean =
        raw.params.any { it.cType == null } || (raw.returnType != Type.VOID_TYPE && raw.returnCType == null)

    private fun extractRaw(
        owner: String,
        method: MethodNode,
    ): MethodMeta {
        val isStatic = (method.access and Opcodes.ACC_STATIC) != 0
        val argTypes = Type.getArgumentTypes(method.desc)
        val returnType = Type.getReturnType(method.desc)

        val returnNative = findNativeType(method.visibleAnnotations) ?: findNativeType(method.invisibleAnnotations)
        val returnNullable =
            hasNullableAnnotation(method.visibleAnnotations) ||
                hasNullableAnnotation(method.invisibleAnnotations) ||
                hasReturnTypeNullable(method.visibleTypeAnnotations) ||
                hasReturnTypeNullable(method.invisibleTypeAnnotations)

        val lvtNames = extractParamNames(method, argTypes, isStatic)

        val params =
            argTypes.indices.map { idx ->
                val vis = method.visibleParameterAnnotations?.getOrNull(idx)
                val inv = method.invisibleParameterAnnotations?.getOrNull(idx)
                val nativeType = findNativeType(vis) ?: findNativeType(inv)
                val nullable =
                    hasNullableAnnotation(vis) ||
                        hasNullableAnnotation(inv) ||
                        hasParamTypeNullable(method.visibleTypeAnnotations, idx) ||
                        hasParamTypeNullable(method.invisibleTypeAnnotations, idx)
                ParamMeta(
                    index = idx,
                    type = argTypes[idx],
                    name = lvtNames[idx],
                    cType = nativeType?.let(CType::parse),
                    nullable = nullable,
                )
            }

        return MethodMeta(
            method = MethodRef(owner, method.name, method.desc, isStatic),
            returnType = returnType,
            returnCType = returnNative?.let(CType::parse),
            returnNullable = returnNullable,
            params = params,
        )
    }

    private fun inheritFromSafeCompanions(
        index: ClassMetaIndex,
        raw: MethodMeta,
    ): MethodMeta {
        val safeName = raw.name.substring(1)
        val companions = index.rawByName[safeName].orEmpty().filter { it.isStatic == raw.isStatic }

        if (companions.isEmpty()) return raw

        val paramByName = HashMap<String, MutableList<ParamMeta>>()
        for (comp in companions) {
            for (p in comp.params) {
                if (p.name != null) {
                    paramByName.getOrPut(p.name) { ArrayList() } += p
                }
            }
        }

        val sameArityCompanions =
            companions.filter { comp ->
                comp.params.size == raw.params.size &&
                    comp.params.indices.all { i -> areCompanionTypesCompatible(raw.params[i].type, comp.params[i].type) }
            }

        val mergedReturnCType =
            raw.returnCType
                ?: companions.firstNotNullOfOrNull { it.returnCType }
        val mergedReturnNullable = raw.returnNullable || companions.any { it.returnNullable }

        val mergedParams =
            raw.params.map { param ->
                var name = param.name
                var cType = param.cType
                var nullable = param.nullable

                // 1. Exact LVT parameter name match across paired safe overloads.
                if (name != null) {
                    val namedMatches = paramByName[name].orEmpty()
                    if (cType == null) {
                        cType = pickConsistentCType(namedMatches, param.type)
                    }
                    if (!nullable) {
                        nullable = namedMatches.any { it.nullable }
                    }
                }

                // 2. Same-arity positional fallback (critical for `native` ngl* methods with no LVT).
                if ((cType == null || name == null || !nullable) && sameArityCompanions.isNotEmpty()) {
                    val posMatches = sameArityCompanions.map { it.params[param.index] }
                    if (name == null) {
                        name = posMatches.firstNotNullOfOrNull { it.name }
                    }
                    if (cType == null) {
                        cType = pickConsistentCType(posMatches, param.type)
                    }
                    if (!nullable) {
                        nullable = posMatches.any { it.nullable }
                    }
                }

                // 3. Extra size/count parameter adjacent to a pointer param in n*
                //    (leading e.g. `nglBufferData(target, size, data, usage)` or
                //    trailing e.g. `nglProgramBinary(program, format, binary, length)`).
                val adjacentToPointer =
                    (param.index + 1 < raw.params.size && raw.params[param.index + 1].type == Type.LONG_TYPE) ||
                        (param.index > 0 && raw.params[param.index - 1].type == Type.LONG_TYPE)
                if (cType == null &&
                    (param.type == Type.INT_TYPE || param.type == Type.LONG_TYPE) &&
                    adjacentToPointer
                ) {
                    val lower = name?.lowercase()
                    if (lower != null) {
                        cType =
                            when (param.type) {
                                Type.LONG_TYPE if lower in LONG_SIZE_NAMES -> {
                                    CType.parse("GLsizeiptr")
                                }

                                Type.INT_TYPE if lower in INT_SIZE_NAMES -> {
                                    CType.parse(if (raw.name.startsWith("nal")) "ALsizei" else "GLsizei")
                                }

                                else -> {
                                    null
                                }
                            }
                    }
                }

                ParamMeta(
                    index = param.index,
                    type = param.type,
                    name = name,
                    cType = cType,
                    nullable = nullable,
                )
            }

        return raw.copy(
            returnCType = mergedReturnCType,
            returnNullable = mergedReturnNullable,
            params = mergedParams,
        )
    }

    private fun pickConsistentCType(
        matches: List<ParamMeta>,
        targetType: Type,
    ): CType? {
        val candidates =
            matches.mapNotNull { m ->
                val ct = m.cType ?: return@mapNotNull null
                if (targetType == Type.LONG_TYPE) {
                    // For a `long` address/size parameter, prefer pointer or 64-bit scalar types.
                    if (ct.isPointer || ct.isHandleType || ct.elementBytes == Long.SIZE_BYTES || ct.isByteSizeScalar) ct else null
                } else {
                    ct
                }
            }
        val distinct = candidates.distinctBy { it.raw }
        if (distinct.isEmpty()) return null
        // Prefer `void const *` / `void *` if multiple typed buffer overloads disagree on pointee type (e.g. glTexImage2D).
        if (distinct.size == 1) return distinct.single()
        distinct.firstOrNull { it.isPointer && it.kind == CType.Kind.VOID }?.let { return it }
        // If all share the same pointer depth and either base type+kind or sized element width, pick the first;
        // otherwise prefer none to avoid unsafe casts.
        val depths = distinct.map { it.pointerDepth }.distinct()
        if (depths.size != 1) return null
        if (distinct.map { it.baseType to it.kind }.distinct().size == 1) return distinct.first()
        val widths = distinct.map { it.elementBytes }.distinct()
        return if (widths.size == 1 && widths.single() != null) distinct.first() else null
    }

    private fun areCompanionTypesCompatible(
        nType: Type,
        safeType: Type,
    ): Boolean {
        if (nType == safeType) return true
        if (nType == Type.LONG_TYPE && safeType.sort == Type.OBJECT) {
            return NativeBuffer.fromType(safeType) != null ||
                safeType.internalName == "java/lang/CharSequence" ||
                safeType.internalName == "java/lang/String"
        }
        return nType == Type.LONG_TYPE && safeType.sort == Type.ARRAY
    }

    private fun extractParamNames(
        method: MethodNode,
        argTypes: Array<Type>,
        isStatic: Boolean,
    ): Array<String?> {
        val names = arrayOfNulls<String>(argTypes.size)
        // Prefer MethodParameters attribute if present.
        method.parameters?.let { params ->
            for (i in 0 until minOf(params.size, names.size)) {
                if (!params[i].name.isNullOrEmpty()) {
                    names[i] = params[i].name
                }
            }
        }
        // Supplement from LocalVariableTable using JVM slot positions.
        val lvs = method.localVariables
        if (!lvs.isNullOrEmpty()) {
            var slot = if (isStatic) 0 else 1
            for (i in argTypes.indices) {
                if (names[i] == null) {
                    val lv = lvs.firstOrNull { it.index == slot }
                    if (lv != null && lv.name.isNotEmpty()) {
                        names[i] = lv.name
                    }
                }
                slot += argTypes[i].size
            }
        }
        return names
    }

    private fun findNativeType(annotations: List<AnnotationNode>?): String? {
        if (annotations == null) return null
        for (ann in annotations) {
            if (ann.desc == NATIVE_TYPE_DESC && ann.values != null) {
                var i = 0
                while (i + 1 < ann.values.size) {
                    if (ann.values[i] == "value") {
                        return ann.values[i + 1] as? String
                    }
                    i += 2
                }
            }
        }
        return null
    }

    private fun hasNullableAnnotation(annotations: List<AnnotationNode>?): Boolean = annotations?.any { isNullableDesc(it.desc) } == true

    private fun hasReturnTypeNullable(annotations: List<TypeAnnotationNode>?): Boolean =
        annotations?.any { ta ->
            isNullableDesc(ta.desc) && TypeReference(ta.typeRef).sort == TypeReference.METHOD_RETURN
        } == true

    private fun hasParamTypeNullable(
        annotations: List<TypeAnnotationNode>?,
        paramIndex: Int,
    ): Boolean =
        annotations?.any { ta ->
            if (!isNullableDesc(ta.desc)) return@any false
            val ref = TypeReference(ta.typeRef)
            ref.sort == TypeReference.METHOD_FORMAL_PARAMETER && ref.formalParameterIndex == paramIndex
        } == true

    private fun isNullableDesc(desc: String): Boolean =
        desc == "Lorg/jspecify/annotations/Nullable;" ||
            desc == "Ljavax/annotation/Nullable;" ||
            desc == "Lorg/jetbrains/annotations/Nullable;"

    companion object {
        const val NATIVE_TYPE_DESC = "Lorg/lwjgl/system/NativeType;"
        private val LONG_SIZE_NAMES = setOf("size", "length", "bytes", "datasize")
        private val INT_SIZE_NAMES = setOf("size", "length", "bytes", "bufsize", "imagesize")

        fun isUnsafeNMethod(name: String): Boolean =
            name.length > 2 &&
                name[0] == 'n' &&
                (name.startsWith("ngl") || name.startsWith("nal") || name.startsWith("ncl"))
    }
}
