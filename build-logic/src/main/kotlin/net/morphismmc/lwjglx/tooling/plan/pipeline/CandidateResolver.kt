package net.morphismmc.lwjglx.tooling.plan.pipeline

import net.morphismmc.lwjglx.tooling.graph.ClassGraph
import net.morphismmc.lwjglx.tooling.graph.ResolvedMethod
import net.morphismmc.lwjglx.tooling.plan.MethodRef
import net.morphismmc.lwjglx.tooling.plan.NioBuffer
import net.morphismmc.lwjglx.tooling.support.LWJGLMigrationRegistry
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type

/**
 * Deterministic candidate provenance ordering `(classTier ASC, isUnsafeN ASC, nameRank ASC)`
 * used for tie-breaking among semantically equivalent candidates.
 */
internal data class CandidateProvenance(
    val classTier: Int,
    val isUnsafeN: Boolean,
    val nameRank: Int,
) : Comparable<CandidateProvenance> {
    override fun compareTo(other: CandidateProvenance): Int =
        compareValuesBy(this, other, { it.classTier }, { it.isUnsafeN }, { it.nameRank })
}

/**
 * Ranked LWJGL 3 candidate method discovered by [CandidateResolver].
 */
internal data class CandidateTarget(
    val target: MethodRef,
    val targetIsInterface: Boolean,
    val provenance: CandidateProvenance,
)

/**
 * Pipeline Stage 1: discovers ranked LWJGL 3 candidate methods for a LWJGL 2 [MethodRef]
 * via cross-class aliases, reverse OpenGL/OpenAL type-suffix unfolding, and unsafe `n*` expansion
 * in strict provenance order `(classTier ASC, isUnsafeN ASC, nameRank ASC)`.
 */
internal class CandidateResolver(
    private val lwjgl3: ClassGraph,
) {
    fun resolve(
        source: MethodRef,
        targetClass: String,
        stripVendor: Boolean,
        extraTargetClasses: List<String>,
    ): Sequence<CandidateTarget> =
        sequence {
            val fallbackClasses =
                buildSet {
                    addAll(extraTargetClasses)
                    CROSS_CLASS_ALIASES[source.owner]?.let(::addAll)
                    remove(targetClass)
                }.toList()

            val tieredClasses =
                buildList {
                    add(0 to listOf(targetClass))
                    if (fallbackClasses.isNotEmpty()) {
                        add(1 to fallbackClasses)
                    }
                }

            val allowStripVendor = stripVendor || source.owner in CROSS_CLASS_ALIASES
            val nameCandidates = expandMethodNames(source.name, source.desc, stripVendor = allowStripVendor)
            val seenTargets = HashSet<String>()

            for ((classTier, classesInTier) in tieredClasses) {
                val resolvedClasses =
                    classesInTier.mapNotNull { candidateClass ->
                        val flat = lwjgl3.flattened[candidateClass] ?: return@mapNotNull null
                        val isInterface = ((lwjgl3.nodes[candidateClass]?.access ?: 0) and Opcodes.ACC_INTERFACE) != 0
                        Triple(candidateClass, flat, isInterface)
                    }
                if (resolvedClasses.isEmpty()) continue

                for (unsafePass in booleanArrayOf(false, true)) {
                    for ((nameRank, baseName) in nameCandidates.withIndex()) {
                        val baseIsUnsafe = TargetMetadataReader.isUnsafeNMethod(baseName)
                        val lookupName =
                            if (!unsafePass) {
                                if (baseIsUnsafe) continue
                                baseName
                            } else if (baseIsUnsafe) {
                                baseName
                            } else if (!baseName.startsWith("n")) {
                                "n$baseName"
                            } else {
                                continue
                            }

                        val provenance = CandidateProvenance(classTier, unsafePass, nameRank)
                        for ((_, flat, isInterface) in resolvedClasses) {
                            val overloads = flat.methodsByName[lookupName] ?: continue
                            for (resolved in overloads) {
                                if (!isCallableApiTarget(resolved)) continue
                                // Prevent trivial self-recursion when patching an existing same-signature method.
                                if (resolved.owner == source.owner &&
                                    resolved.name == source.name &&
                                    resolved.desc == source.desc
                                ) {
                                    continue
                                }
                                val targetKey = "${resolved.owner}.${resolved.name}${resolved.desc}"
                                if (!seenTargets.add(targetKey)) continue

                                yield(
                                    CandidateTarget(
                                        target = MethodRef(resolved.owner, resolved.name, resolved.desc, resolved.isStatic),
                                        targetIsInterface = isInterface,
                                        provenance = provenance,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        }

    private fun isCallableApiTarget(resolved: ResolvedMethod): Boolean {
        val acc = resolved.access
        if ((acc and (Opcodes.ACC_SYNTHETIC or Opcodes.ACC_BRIDGE)) != 0) return false
        return (acc and Opcodes.ACC_PUBLIC) != 0
    }

    companion object {
        /** Declarative cross-class and sibling-extension search fallbacks. */
        val CROSS_CLASS_ALIASES: Map<String, List<String>> get() = LWJGLMigrationRegistry.CROSS_CLASS_ALIASES

        /** 30 OpenGL/OpenAL vendor tags ordered by descending length for longest-suffix matching. */
        val VENDOR_TAGS: List<String> =
            listOf(
                "GREMEDY",
                "ALTERA",
                "INTEL",
                "APPLE",
                "MESA",
                "AMDX",
                "3DFX",
                "SGIX",
                "SGIS",
                "SUNX",
                "REND",
                "INGR",
                "QCOM",
                "OML",
                "KHR",
                "WIN",
                "PGI",
                "EXT",
                "ARB",
                "OES",
                "NVX",
                "SGI",
                "AMD",
                "ATI",
                "SUN",
                "IBM",
                "ARM",
                "HP",
                "S3",
                "NV",
            )

        private val INDEX_SUFFIXES = listOf("i64_v", "i_v", "i", "v", "_v")

        /** Splits a function name into `(stem, vendorTag)` using the longest matching trailing vendor tag. */
        fun splitVendor(name: String): Pair<String, String> {
            val minStemLen =
                when {
                    name.startsWith("alc") -> 4
                    name.startsWith("gl") || name.startsWith("al") -> 3
                    else -> 2
                }
            for (tag in VENDOR_TAGS) {
                if (name.length >= minStemLen + tag.length && name.endsWith(tag)) {
                    return name.substring(0, name.length - tag.length) to tag
                }
            }
            return name to ""
        }

        /**
         * Generates an ordered, deduplicated list of candidate LWJGL 3 method names for a LWJGL 2
         * method `(name, desc)`. When [stripVendor] is true (used for `FORWARD` shims and declarative
         * cross-class aliases), vendor-stripped variants are also appended.
         */
        fun expandMethodNames(
            name: String,
            desc: String,
            stripVendor: Boolean = false,
        ): List<String> =
            buildSet {
                add(name)

                val (stem, vendor) = splitVendor(name)
                if (stripVendor && vendor.isNotEmpty()) {
                    add(stem)
                }

                val argTypes = Type.getArgumentTypes(desc)
                val returnType = Type.getReturnType(desc)
                val hasTrailingU =
                    stem.endsWith("u") &&
                        stem.length > 3 &&
                        !stem.endsWith("glu") &&
                        !stem.endsWith("alu")
                val stemWithoutU = if (hasTrailingU) stem.dropLast(1) else null

                val lastBuffer = findRelevantBuffer(argTypes)
                val typeSuffixes =
                    if (lastBuffer != null) {
                        bufferTypeSuffixes(lastBuffer, hasTrailingU)
                    } else {
                        nonBufferTypeSuffixes(returnType, argTypes, hasTrailingU)
                    }

                val vendors =
                    if (stripVendor && vendor.isNotEmpty()) {
                        listOf(vendor, "")
                    } else {
                        listOf(vendor)
                    }

                // Step 2 + Step 3: insert type suffixes between stem and vendor.
                for (v in vendors) {
                    if (stemWithoutU != null) {
                        for (suffix in typeSuffixes) {
                            if (suffix.startsWith("u")) {
                                add("$stemWithoutU$suffix$v")
                            }
                        }
                    }
                    for (suffix in typeSuffixes) {
                        add("$stem$suffix$v")
                    }
                    if (stemWithoutU != null) {
                        for (suffix in typeSuffixes) {
                            if (!suffix.startsWith("u")) {
                                add("$stemWithoutU$suffix$v")
                            }
                        }
                    }
                }

                // Step 4: orthogonal indexed suffixes (`i64_v`, `i_v`, `i`, `v`, `_v`).
                for (v in vendors) {
                    for (idx in INDEX_SUFFIXES) {
                        add("$stem$idx$v")
                    }
                    if (stemWithoutU != null) {
                        for (idx in INDEX_SUFFIXES) {
                            add("$stemWithoutU$idx$v")
                        }
                    }
                    for (suffix in typeSuffixes) {
                        if (!suffix.endsWith("v")) {
                            add("$stem${suffix}_v$v")
                            if (stemWithoutU != null) {
                                add("$stemWithoutU${suffix}_v$v")
                            }
                        }
                    }
                }
            }.toList()

        private fun findRelevantBuffer(argTypes: Array<Type>): NioBuffer? {
            if (argTypes.isEmpty()) return null
            NioBuffer.fromType(argTypes.last())?.takeIf { it.isNumeric }?.let { return it }
            // Scan backwards in case trailing arguments are explicit size/offset/count parameters.
            for (i in argTypes.lastIndex - 1 downTo 0) {
                NioBuffer.fromType(argTypes[i])?.takeIf { it.isNumeric }?.let { return it }
            }
            return null
        }

        private fun bufferTypeSuffixes(
            buffer: NioBuffer,
            hasTrailingU: Boolean,
        ): List<String> =
            when (buffer) {
                NioBuffer.FLOAT -> {
                    listOf("fv", "f")
                }

                NioBuffer.DOUBLE -> {
                    listOf("dv", "d")
                }

                NioBuffer.INT -> {
                    if (hasTrailingU) listOf("uiv", "ui", "iv", "i") else listOf("iv", "i", "uiv", "ui")
                }

                NioBuffer.SHORT -> {
                    if (hasTrailingU) {
                        listOf("usv", "us", "sv", "s", "hv", "h")
                    } else {
                        listOf("sv", "s", "usv", "us", "hv", "h")
                    }
                }

                NioBuffer.BYTE -> {
                    if (hasTrailingU) listOf("ubv", "ub", "bv", "b", "v") else listOf("bv", "b", "ubv", "ub", "v")
                }

                NioBuffer.LONG -> {
                    if (hasTrailingU) {
                        listOf("ui64v", "ui64", "i64v", "i64", "v")
                    } else {
                        listOf("i64v", "i64", "ui64v", "ui64", "v")
                    }
                }

                NioBuffer.GENERIC, NioBuffer.CHAR -> {
                    emptyList()
                }
            }

        private fun nonBufferTypeSuffixes(
            returnType: Type,
            argTypes: Array<Type>,
            hasTrailingU: Boolean,
        ): List<String> =
            when (returnType.sort) {
                Type.INT -> {
                    if (hasTrailingU) listOf("ui", "uiv", "i", "iv") else listOf("i", "iv", "ui", "uiv")
                }

                Type.LONG -> {
                    if (hasTrailingU) {
                        listOf("ui64", "ui64v", "i64", "i64v")
                    } else {
                        listOf("i64", "i64v", "ui64", "ui64v")
                    }
                }

                Type.FLOAT -> {
                    listOf("f", "fv")
                }

                Type.DOUBLE -> {
                    listOf("d", "dv")
                }

                Type.BOOLEAN, Type.BYTE -> {
                    listOf("b", "bv", "ub", "ubv")
                }

                Type.SHORT -> {
                    listOf("s", "sv", "us", "usv")
                }

                Type.VOID -> {
                    when (argTypes.lastOrNull()?.sort) {
                        Type.INT -> {
                            if (hasTrailingU) listOf("ui", "i", "uiv", "iv") else listOf("i", "ui", "iv", "uiv")
                        }

                        Type.LONG -> {
                            if (hasTrailingU) {
                                listOf("ui64", "i64", "ui64v", "i64v")
                            } else {
                                listOf("i64", "ui64", "i64v", "ui64v")
                            }
                        }

                        Type.FLOAT -> {
                            listOf("f", "fv")
                        }

                        Type.DOUBLE -> {
                            listOf("d", "dv")
                        }

                        Type.SHORT -> {
                            if (hasTrailingU) listOf("us", "s", "usv", "sv") else listOf("s", "us", "sv", "usv")
                        }

                        Type.BYTE, Type.BOOLEAN -> {
                            listOf("b", "ub", "bv", "ubv")
                        }

                        else -> {
                            emptyList()
                        }
                    }
                }

                else -> {
                    emptyList()
                }
            }
    }
}
