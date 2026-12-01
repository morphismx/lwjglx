package net.morphismmc.lwjglx.tooling.diff

enum class ClassKind {
    CLASS,
    ABSTRACT_CLASS,
    INTERFACE,
    ENUM,
    ANNOTATION,
}

data class ValueChange<T>(
    val before: T,
    val after: T,
)

data class MethodEntry(
    val name: String,
    val desc: String,
    val readable: String,
    val isStatic: Boolean,
    val visibility: String,
    val owner: String,
)

data class SignatureChangedMethod(
    val before: MethodEntry,
    val candidateOverloads: List<MethodEntry>,
)

data class ModifierChangedMethod(
    val before: MethodEntry,
    val after: MethodEntry,
    val changes: List<String>,
)

data class FieldEntry(
    val name: String,
    val desc: String,
    val readableType: String,
    val isStatic: Boolean,
    val isFinal: Boolean,
    val visibility: String,
    val owner: String,
    val constantValue: Any?,
)

data class TypeChangedField(
    val before: FieldEntry,
    val after: List<FieldEntry>,
)

data class ChangedField(
    val before: FieldEntry,
    val after: FieldEntry,
    val changes: List<String>,
)

data class RemovedClass(
    val name: String,
    val kind: ClassKind,
    val superName: String?,
    val interfaces: List<String>,
    val publicConstructorCount: Int,
    val publicMethodCount: Int,
    val publicFieldCount: Int,
    val incomingRefCount: Int,
)

data class ChangedClass(
    val name: String,
    val kindChange: ValueChange<ClassKind>?,
    val modifierChanges: List<String>,
    val removedSupertypes: List<String>,
    val removedConstructors: List<MethodEntry>,
    val remainingConstructors: List<MethodEntry>,
    val removedMethods: List<MethodEntry>,
    val signatureChangedMethods: List<SignatureChangedMethod>,
    val modifierChangedMethods: List<ModifierChangedMethod>,
    val removedFields: List<FieldEntry>,
    val typeChangedFields: List<TypeChangedField>,
    val changedFields: List<ChangedField>,
) {
    fun hasChanges(): Boolean =
        kindChange != null ||
            modifierChanges.isNotEmpty() ||
            removedSupertypes.isNotEmpty() ||
            removedConstructors.isNotEmpty() ||
            removedMethods.isNotEmpty() ||
            signatureChangedMethods.isNotEmpty() ||
            modifierChangedMethods.isNotEmpty() ||
            removedFields.isNotEmpty() ||
            typeChangedFields.isNotEmpty() ||
            changedFields.isNotEmpty()
}

data class ApiDiffSummary(
    val lwjgl2ClassCount: Int,
    val lwjgl3ClassCount: Int,
    val removedClassCount: Int,
    val changedClassCount: Int,
    val unchangedClassCount: Int,
    val addedClassCount: Int,
    val removedConstructorCount: Int,
    val removedMethodCount: Int,
    val signatureChangedMethodCount: Int,
    val modifierChangedMethodCount: Int,
    val removedFieldCount: Int,
    val typeChangedFieldCount: Int,
    val changedFieldCount: Int,
)

data class ApiDiffReport(
    val packagePrefix: String,
    val summary: ApiDiffSummary,
    val removedClasses: List<RemovedClass>,
    val changedClasses: List<ChangedClass>,
    val unchangedClasses: List<String>,
    val addedClassesByPackage: Map<String, Int>,
)
