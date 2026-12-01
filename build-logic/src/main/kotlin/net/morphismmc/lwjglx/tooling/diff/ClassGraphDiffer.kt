package net.morphismmc.lwjglx.tooling.diff

import net.morphismmc.lwjglx.tooling.graph.ClassGraph
import net.morphismmc.lwjglx.tooling.graph.ResolvedField
import net.morphismmc.lwjglx.tooling.graph.ResolvedMethod
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.MethodNode
import java.util.TreeMap

/**
 * Compares a baseline [ClassGraph] (LWJGL 2) against a target [ClassGraph] (LWJGL 3) from a
 * migration perspective, relying on flattened class hierarchies to avoid false positives when
 * methods or fields are pulled up into shared superclasses or interfaces.
 */
object ClassGraphDiffer {
    private const val JAVA_LANG_OBJECT = "java/lang/Object"

    fun diff(
        baseline: ClassGraph,
        target: ClassGraph,
        packagePrefix: String = "org/lwjgl/",
    ): ApiDiffReport {
        val normalizedPrefix = normalizePrefix(packagePrefix)
        val baselineClasses = selectApiClasses(baseline, normalizedPrefix)
        val targetClasses = selectApiClasses(target, normalizedPrefix)

        val removedClasses = ArrayList<RemovedClass>()
        val changedClasses = ArrayList<ChangedClass>()
        val unchangedClasses = ArrayList<String>()
        val addedClassesByPackage = TreeMap<String, Int>()

        for ((name, node) in baselineClasses) {
            if (name !in targetClasses) {
                removedClasses += buildRemovedClass(name, node, baseline)
            } else {
                val targetNode = targetClasses.getValue(name)
                val changed = diffSharedClass(name, node, targetNode, baseline, target)
                if (changed.hasChanges()) {
                    changedClasses += changed
                } else {
                    unchangedClasses += name
                }
            }
        }

        var addedClassCount = 0
        for (name in targetClasses.keys) {
            if (name !in baselineClasses) {
                addedClassCount++
                val pkg = packageNameOf(name)
                addedClassesByPackage[pkg] = (addedClassesByPackage[pkg] ?: 0) + 1
            }
        }

        val summary =
            ApiDiffSummary(
                lwjgl2ClassCount = baselineClasses.size,
                lwjgl3ClassCount = targetClasses.size,
                removedClassCount = removedClasses.size,
                changedClassCount = changedClasses.size,
                unchangedClassCount = unchangedClasses.size,
                addedClassCount = addedClassCount,
                removedConstructorCount = changedClasses.sumOf { it.removedConstructors.size },
                removedMethodCount = changedClasses.sumOf { it.removedMethods.size },
                signatureChangedMethodCount = changedClasses.sumOf { it.signatureChangedMethods.size },
                modifierChangedMethodCount = changedClasses.sumOf { it.modifierChangedMethods.size },
                removedFieldCount = changedClasses.sumOf { it.removedFields.size },
                typeChangedFieldCount = changedClasses.sumOf { it.typeChangedFields.size },
                changedFieldCount = changedClasses.sumOf { it.changedFields.size },
            )

        return ApiDiffReport(
            packagePrefix = normalizedPrefix,
            summary = summary,
            removedClasses = removedClasses,
            changedClasses = changedClasses,
            unchangedClasses = unchangedClasses,
            addedClassesByPackage = addedClassesByPackage,
        )
    }

    private fun normalizePrefix(raw: String): String {
        val trimmed = raw.trim().replace('.', '/')
        if (trimmed.isEmpty()) return ""
        return if (trimmed.endsWith('/')) trimmed else "$trimmed/"
    }

    private fun selectApiClasses(
        graph: ClassGraph,
        prefix: String,
    ): Map<String, ClassNode> =
        graph.nodes.entries
            .asSequence()
            .filter { (name, node) ->
                (prefix.isEmpty() || name.startsWith(prefix)) && isApiClass(node.access)
            }.sortedBy { it.key }
            .associate { it.key to it.value }

    private fun isApiClass(access: Int): Boolean =
        (access and (Opcodes.ACC_PUBLIC or Opcodes.ACC_PROTECTED)) != 0 &&
            (access and Opcodes.ACC_SYNTHETIC) == 0

    private fun isApiMember(
        classAccess: Int,
        memberAccess: Int,
    ): Boolean {
        if ((memberAccess and (Opcodes.ACC_SYNTHETIC or Opcodes.ACC_BRIDGE)) != 0) return false
        if ((memberAccess and Opcodes.ACC_PUBLIC) != 0) return true
        return (memberAccess and Opcodes.ACC_PROTECTED) != 0 && (classAccess and Opcodes.ACC_FINAL) == 0
    }

    private fun buildRemovedClass(
        name: String,
        node: ClassNode,
        baseline: ClassGraph,
    ): RemovedClass {
        val flat = baseline.flattened[name]
        val ctorCount = node.methods?.count { it.name == "<init>" && isApiMember(node.access, it.access) } ?: 0
        val methodCount = flat?.exactMethods?.values?.count { isApiMember(node.access, it.access) } ?: 0
        val fieldCount = flat?.fields?.values?.count { isApiMember(node.access, it.access) } ?: 0
        return RemovedClass(
            name = name,
            kind = classKind(node.access),
            superName = node.superName,
            interfaces = node.interfaces?.toList().orEmpty(),
            publicConstructorCount = ctorCount,
            publicMethodCount = methodCount,
            publicFieldCount = fieldCount,
            incomingRefCount = baseline.incomingRefs[name]?.size ?: 0,
        )
    }

    private fun diffSharedClass(
        name: String,
        baselineNode: ClassNode,
        targetNode: ClassNode,
        baseline: ClassGraph,
        target: ClassGraph,
    ): ChangedClass {
        val kind2 = classKind(baselineNode.access)
        val kind3 = classKind(targetNode.access)
        val kindChange = if (kind2 != kind3) ValueChange(kind2, kind3) else null

        val modifierChanges = collectClassModifierChanges(baselineNode.access, targetNode.access, kind2, kind3)

        val supertypes2 = baseline.flattened[name]?.supertypes.orEmpty()
        val supertypes3 = target.flattened[name]?.supertypes.orEmpty()
        val removedSupertypes =
            (supertypes2 - supertypes3)
                .filter { it != JAVA_LANG_OBJECT }
                .sorted()

        val simpleName = simpleClassName(name)
        val ctors2 = declaredConstructors(baselineNode, simpleName)
        val ctors3 = declaredConstructors(targetNode, simpleName)
        val ctorDescs3 = ctors3.mapTo(HashSet()) { it.desc }
        val removedConstructors = ctors2.filter { it.desc !in ctorDescs3 }
        val remainingConstructors = if (removedConstructors.isNotEmpty()) ctors3 else emptyList()

        val methods2 = apiMethods(name, baselineNode.access, baseline)
        val methods3 = apiMethods(name, targetNode.access, target)
        val targetExact = methods3.associateBy { it.sig }
        val targetByName = methods3.groupBy { it.name }
        val targetClassIsFinal = (targetNode.access and Opcodes.ACC_FINAL) != 0

        val removedMethods = ArrayList<MethodEntry>()
        val signatureChangedMethods = ArrayList<SignatureChangedMethod>()
        val modifierChangedMethods = ArrayList<ModifierChangedMethod>()

        for (m2 in methods2.sortedWith(compareBy({ it.name }, { it.desc }))) {
            val m3 = targetExact[m2.sig]
            if (m3 != null) {
                val changes = collectMethodModifierChanges(m2.access, m3.access, m3.isStatic, targetClassIsFinal)
                if (changes.isNotEmpty()) {
                    modifierChangedMethods +=
                        ModifierChangedMethod(
                            before = toMethodEntry(m2),
                            after = toMethodEntry(m3),
                            changes = changes,
                        )
                }
            } else {
                val overloads = targetByName[m2.name]
                if (!overloads.isNullOrEmpty()) {
                    signatureChangedMethods +=
                        SignatureChangedMethod(
                            before = toMethodEntry(m2),
                            candidateOverloads = overloads.sortedBy { it.desc }.map(::toMethodEntry),
                        )
                } else {
                    removedMethods += toMethodEntry(m2)
                }
            }
        }

        val fields2 = apiFields(name, baselineNode.access, baseline)
        val fields3 = apiFields(name, targetNode.access, target)
        val targetFieldsBySig = fields3.associateBy { it.sig }
        val targetFieldsByName = fields3.groupBy { it.name }

        val removedFields = ArrayList<FieldEntry>()
        val typeChangedFields = ArrayList<TypeChangedField>()
        val changedFields = ArrayList<ChangedField>()

        for (f2 in fields2.sortedWith(compareBy({ it.name }, { it.desc }))) {
            val f3 = targetFieldsBySig[f2.sig]
            if (f3 != null) {
                val changes = collectFieldChanges(f2, f3)
                if (changes.isNotEmpty()) {
                    changedFields +=
                        ChangedField(
                            before = toFieldEntry(f2),
                            after = toFieldEntry(f3),
                            changes = changes,
                        )
                }
            } else {
                val sameName = targetFieldsByName[f2.name]
                if (!sameName.isNullOrEmpty()) {
                    typeChangedFields +=
                        TypeChangedField(
                            before = toFieldEntry(f2),
                            after = sameName.sortedBy { it.desc }.map(::toFieldEntry),
                        )
                } else {
                    removedFields += toFieldEntry(f2)
                }
            }
        }

        return ChangedClass(
            name = name,
            kindChange = kindChange,
            modifierChanges = modifierChanges,
            removedSupertypes = removedSupertypes,
            removedConstructors = removedConstructors,
            remainingConstructors = remainingConstructors,
            removedMethods = removedMethods,
            signatureChangedMethods = signatureChangedMethods,
            modifierChangedMethods = modifierChangedMethods,
            removedFields = removedFields,
            typeChangedFields = typeChangedFields,
            changedFields = changedFields,
        )
    }

    private fun declaredConstructors(
        node: ClassNode,
        simpleName: String,
    ): List<MethodEntry> =
        node.methods
            .orEmpty()
            .asSequence()
            .filter { it.name == "<init>" && isApiMember(node.access, it.access) }
            .sortedBy { it.desc }
            .map { m -> toConstructorEntry(node.name, simpleName, m) }
            .toList()

    private fun apiMethods(
        className: String,
        classAccess: Int,
        graph: ClassGraph,
    ): List<ResolvedMethod> =
        graph.flattened[className]
            ?.exactMethods
            ?.values
            ?.filter { isApiMember(classAccess, it.access) }
            .orEmpty()

    private fun apiFields(
        className: String,
        classAccess: Int,
        graph: ClassGraph,
    ): List<ResolvedField> =
        graph.flattened[className]
            ?.fields
            ?.values
            ?.filter { isApiMember(classAccess, it.access) }
            .orEmpty()

    private fun collectClassModifierChanges(
        access2: Int,
        access3: Int,
        kind2: ClassKind,
        kind3: ClassKind,
    ): List<String> {
        val changes = ArrayList<String>()
        if (visibilityOf(access2) == "public" && visibilityOf(access3) == "protected") {
            changes += "public -> protected"
        }
        val isRegularClassPair =
            (kind2 == ClassKind.CLASS || kind2 == ClassKind.ABSTRACT_CLASS) &&
                (kind3 == ClassKind.CLASS || kind3 == ClassKind.ABSTRACT_CLASS)
        if (isRegularClassPair) {
            if ((access2 and Opcodes.ACC_FINAL) == 0 && (access3 and Opcodes.ACC_FINAL) != 0) {
                changes += "non-final -> final"
            }
            if ((access2 and Opcodes.ACC_ABSTRACT) == 0 && (access3 and Opcodes.ACC_ABSTRACT) != 0) {
                changes += "non-abstract -> abstract"
            }
        }
        return changes
    }

    private fun collectMethodModifierChanges(
        access2: Int,
        access3: Int,
        targetIsStatic: Boolean,
        targetClassIsFinal: Boolean,
    ): List<String> {
        val changes = ArrayList<String>()
        val static2 = (access2 and Opcodes.ACC_STATIC) != 0
        if (static2 != targetIsStatic) {
            changes += if (static2) "static -> instance" else "instance -> static"
        }
        if (visibilityOf(access2) == "public" && visibilityOf(access3) == "protected") {
            changes += "public -> protected"
        }
        if ((access2 and Opcodes.ACC_ABSTRACT) == 0 && (access3 and Opcodes.ACC_ABSTRACT) != 0) {
            changes += "non-abstract -> abstract"
        }
        if (!targetIsStatic &&
            !targetClassIsFinal &&
            (access2 and Opcodes.ACC_FINAL) == 0 &&
            (access3 and Opcodes.ACC_FINAL) != 0
        ) {
            changes += "non-final -> final"
        }
        return changes
    }

    private fun collectFieldChanges(
        before: ResolvedField,
        after: ResolvedField,
    ): List<String> {
        val changes = ArrayList<String>()
        if (before.isStatic != after.isStatic) {
            changes += if (before.isStatic) "static -> instance" else "instance -> static"
        }
        if (visibilityOf(before.access) == "public" && visibilityOf(after.access) == "protected") {
            changes += "public -> protected"
        }
        if ((before.access and Opcodes.ACC_FINAL) == 0 && (after.access and Opcodes.ACC_FINAL) != 0) {
            changes += "non-final -> final"
        }
        val val2 = before.node.value
        val val3 = after.node.value
        if (val2 != null && val2 != val3) {
            changes += "constant: ${formatConstant(val2)} -> ${formatConstant(val3)}"
        }
        return changes
    }

    private fun classKind(access: Int): ClassKind =
        when {
            (access and Opcodes.ACC_ANNOTATION) != 0 -> ClassKind.ANNOTATION
            (access and Opcodes.ACC_ENUM) != 0 -> ClassKind.ENUM
            (access and Opcodes.ACC_INTERFACE) != 0 -> ClassKind.INTERFACE
            (access and Opcodes.ACC_ABSTRACT) != 0 -> ClassKind.ABSTRACT_CLASS
            else -> ClassKind.CLASS
        }

    private fun visibilityOf(access: Int): String =
        when {
            (access and Opcodes.ACC_PUBLIC) != 0 -> "public"
            (access and Opcodes.ACC_PROTECTED) != 0 -> "protected"
            (access and Opcodes.ACC_PRIVATE) != 0 -> "private"
            else -> "package-private"
        }

    private fun toConstructorEntry(
        owner: String,
        simpleName: String,
        method: MethodNode,
    ): MethodEntry =
        MethodEntry(
            name = method.name,
            desc = method.desc,
            readable = formatMethod(simpleName, method.desc, isConstructor = true),
            isStatic = false,
            visibility = visibilityOf(method.access),
            owner = owner,
        )

    private fun toMethodEntry(method: ResolvedMethod): MethodEntry =
        MethodEntry(
            name = method.name,
            desc = method.desc,
            readable = formatMethod(method.name, method.desc, isConstructor = false),
            isStatic = method.isStatic,
            visibility = visibilityOf(method.access),
            owner = method.owner,
        )

    private fun toFieldEntry(field: ResolvedField): FieldEntry =
        FieldEntry(
            name = field.name,
            desc = field.desc,
            readableType = formatType(Type.getType(field.desc)),
            isStatic = field.isStatic,
            isFinal = (field.access and Opcodes.ACC_FINAL) != 0,
            visibility = visibilityOf(field.access),
            owner = field.owner,
            constantValue = field.node.value,
        )

    private fun formatMethod(
        name: String,
        desc: String,
        isConstructor: Boolean,
    ): String {
        val args = Type.getArgumentTypes(desc).joinToString(", ") { formatType(it) }
        return if (isConstructor) {
            "$name($args)"
        } else {
            val ret = formatType(Type.getReturnType(desc))
            "$ret $name($args)"
        }
    }

    private fun formatType(type: Type): String =
        when (type.sort) {
            Type.VOID -> {
                "void"
            }

            Type.BOOLEAN -> {
                "boolean"
            }

            Type.CHAR -> {
                "char"
            }

            Type.BYTE -> {
                "byte"
            }

            Type.SHORT -> {
                "short"
            }

            Type.INT -> {
                "int"
            }

            Type.FLOAT -> {
                "float"
            }

            Type.LONG -> {
                "long"
            }

            Type.DOUBLE -> {
                "double"
            }

            Type.ARRAY -> {
                "${formatType(type.elementType)}[]"
            }

            Type.OBJECT -> {
                val internal = type.internalName
                if (internal.startsWith("java/lang/") || internal.startsWith("java/nio/")) {
                    internal.substringAfterLast('/')
                } else {
                    internal.replace('/', '.')
                }
            }

            else -> {
                type.descriptor
            }
        }

    private fun formatConstant(value: Any?): String =
        when (value) {
            null -> "<non-constant>"
            is Int -> "$value (0x${value.toUInt().toString(16).uppercase()})"
            is Long -> "${value}L (0x${value.toULong().toString(16).uppercase()})"
            is String -> "\"$value\""
            else -> value.toString()
        }

    private fun simpleClassName(internalName: String): String = internalName.substringAfterLast('/')

    private fun packageNameOf(internalName: String): String =
        internalName.substringBeforeLast('/', missingDelimiterValue = "(default)").replace('/', '.')
}
