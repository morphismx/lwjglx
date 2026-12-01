package net.morphismmc.lwjglx.tooling.patch

import net.morphismmc.lwjglx.tooling.diff.ApiDiffReport
import net.morphismmc.lwjglx.tooling.diff.ChangedClass
import net.morphismmc.lwjglx.tooling.diff.ClassGraphDiffer
import net.morphismmc.lwjglx.tooling.diff.MethodEntry
import net.morphismmc.lwjglx.tooling.generate.DelegatingMethodEmitter
import net.morphismmc.lwjglx.tooling.graph.ClassGraph
import net.morphismmc.lwjglx.tooling.graph.MemberSig
import net.morphismmc.lwjglx.tooling.graph.TypeResolver
import net.morphismmc.lwjglx.tooling.plan.CallPlanner
import net.morphismmc.lwjglx.tooling.plan.MethodRef
import net.morphismmc.lwjglx.tooling.plan.PlanOutcome
import net.morphismmc.lwjglx.tooling.support.BytecodeSupport
import net.morphismmc.lwjglx.tooling.support.ConversionEntry
import net.morphismmc.lwjglx.tooling.support.ConversionReport
import net.morphismmc.lwjglx.tooling.support.ConversionStatus
import net.morphismmc.lwjglx.tooling.support.LWJGLMigrationRegistry
import net.morphismmc.lwjglx.tooling.support.PlannedConversionsCodec
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import org.objectweb.asm.tree.AnnotationNode
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.FieldNode
import org.objectweb.asm.tree.MethodNode
import java.util.TreeMap
import java.util.TreeSet

data class PatchGenerationStats(
    val generatedClasses: Int,
    val targetCount: Int,
    val plannedMethods: Int,
    val stubbedMethods: Int,
    val manualCoveredMethods: Int,
    val injectedFields: Int,
)

data class PatchGenerationResult(
    val generatedClasses: Map<String, ByteArray>,
    val rawIndexEntries: List<PatchIndex.RawPatchEntry>,
    val conversionReport: ConversionReport,
    val stats: PatchGenerationStats,
)

/**
 * Pure Gradle-free ASM patch generator producing Java 8 (`V1_8`) `__LWJGLXGen_<Target>` patch
 * bytecode, `raw-patches.index` entries, and structured [ConversionReport] audit data.
 */
class PatchGenerator(
    private val lwjgl2: ClassGraph,
    private val lwjgl3: ClassGraph,
    private val typeResolver: TypeResolver = TypeResolver(lwjgl2, lwjgl3),
    private val diffReport: ApiDiffReport = ClassGraphDiffer.diff(lwjgl2, lwjgl3, BytecodeSupport.ORG_LWJGL_PREFIX),
) {
    private val planner = CallPlanner(lwjgl2, lwjgl3, typeResolver)

    private data class ManualPatchCoverage(
        val patchClassNames: MutableList<String> = ArrayList(),
        val methodNameAndParams: MutableSet<String> = HashSet(),
        val exactMethods: MutableSet<MemberSig> = HashSet(),
        val exactFields: MutableSet<MemberSig> = HashSet(),
        val ctors: MutableSet<String> = HashSet(),
    )

    private data class TargetGenResult(
        val genClassName: String?,
        val classBytes: ByteArray?,
        val plannedMethods: Int,
        val stubbedMethods: Int,
        val manualCoveredMethods: Int,
        val injectedFields: Int,
    )

    fun generate(manualPatchNodes: List<ClassNode> = emptyList()): PatchGenerationResult {
        val manualCoverageByTarget = indexManualPatches(manualPatchNodes)
        val changedByTarget = diffReport.changedClasses.associateBy { it.name }

        val allTargets = TreeSet<String>()
        allTargets += changedByTarget.keys
        allTargets += manualCoverageByTarget.keys

        val generatedClasses = TreeMap<String, ByteArray>()
        val rawIndexEntries = TreeMap<String, PatchIndex.RawPatchEntry>()
        val conversionEntries = ArrayList<ConversionEntry>()
        var plannedCount = 0
        var stubbedCount = 0
        var manualCoveredCount = 0
        var injectedFieldCount = 0

        for (target in allTargets) {
            val manual = manualCoverageByTarget[target]
            val changed = changedByTarget[target]
            val orderedPatches = ArrayList<String>()
            // MANUAL patches ALWAYS precede generated patches.
            if (manual != null) {
                orderedPatches += manual.patchClassNames.sorted()
            }

            val restoredSuper = resolveRestoredSuper(target, changed)
            val targetNode3 = lwjgl3.nodes[target]

            if (changed != null && targetNode3 != null) {
                val genResult =
                    generateForTarget(
                        target = target,
                        targetNode3 = targetNode3,
                        changed = changed,
                        manual = manual,
                        restoredSuper = restoredSuper,
                        conversionEntries = conversionEntries,
                    )
                plannedCount += genResult.plannedMethods
                stubbedCount += genResult.stubbedMethods
                manualCoveredCount += genResult.manualCoveredMethods
                injectedFieldCount += genResult.injectedFields

                if (genResult.classBytes != null && genResult.genClassName != null) {
                    generatedClasses[genResult.genClassName] = genResult.classBytes
                    orderedPatches += genResult.genClassName
                }
            }

            if (orderedPatches.isNotEmpty()) {
                rawIndexEntries[target] = PatchIndex.RawPatchEntry(target, restoredSuper, orderedPatches)
            }
        }

        return PatchGenerationResult(
            generatedClasses = generatedClasses,
            rawIndexEntries = rawIndexEntries.values.toList(),
            conversionReport = ConversionReport.of(conversionEntries),
            stats =
                PatchGenerationStats(
                    generatedClasses = generatedClasses.size,
                    targetCount = rawIndexEntries.size,
                    plannedMethods = plannedCount,
                    stubbedMethods = stubbedCount,
                    manualCoveredMethods = manualCoveredCount,
                    injectedFields = injectedFieldCount,
                ),
        )
    }

    private fun generateForTarget(
        target: String,
        targetNode3: ClassNode,
        changed: ChangedClass,
        manual: ManualPatchCoverage?,
        restoredSuper: String?,
        conversionEntries: MutableList<ConversionEntry>,
    ): TargetGenResult {
        val pkg = target.substringBeforeLast('/', "")
        val simple = target.substringAfterLast('/')
        val genClassName = if (pkg.isEmpty()) "__LWJGLXGen_$simple" else "$pkg/__LWJGLXGen_$simple"

        val out = ClassNode(Opcodes.ASM9)
        out.version = Opcodes.V1_8
        out.access = Opcodes.ACC_PUBLIC or Opcodes.ACC_FINAL or Opcodes.ACC_SUPER
        out.name = genClassName
        out.superName = targetNode3.superName ?: BytecodeSupport.JAVA_LANG_OBJECT
        out.invisibleAnnotations =
            ArrayList<AnnotationNode>().apply {
                add(
                    AnnotationNode(PatchIndex.PATCH_ANN_DESC).apply {
                        values = ArrayList<Any>(listOf("value", Type.getObjectType(target)))
                    },
                )
            }

        val targetDeclaredFields =
            targetNode3.fields.orEmpty().mapTo(HashSet()) { MemberSig(it.name, it.desc) }
        val targetDeclaredMethods =
            targetNode3.methods.orEmpty().mapTo(HashSet()) { MemberSig(it.name, it.desc) }

        val emittedFieldSigs = HashSet<MemberSig>()
        var injectedFields = 0

        // 1. Inject missing ConstantValue fields + type-changed ConstantValue fields (e.g. NVPathRendering int -> byte).
        val constantCandidates = changed.removedFields + changed.typeChangedFields.map { it.before }
        for (f in constantCandidates.sortedWith(compareBy({ it.name }, { it.desc }))) {
            val sig = MemberSig(f.name, f.desc)
            if (f.constantValue == null || !f.isStatic || !f.isFinal) continue
            if (!BytecodeSupport.isSupportedCompileConstantDesc(f.desc)) continue
            if (sig in targetDeclaredFields) continue
            if (manual != null && sig in manual.exactFields) continue
            if (!emittedFieldSigs.add(sig)) continue

            val access =
                (if (f.visibility == "protected") Opcodes.ACC_PROTECTED else Opcodes.ACC_PUBLIC) or
                    Opcodes.ACC_STATIC or Opcodes.ACC_FINAL
            out.fields.add(FieldNode(Opcodes.ASM9, access, f.name, f.desc, null, f.constantValue))
            injectedFields++
        }

        // 2. Removed constructors not covered by manual @PatchConstructor.
        val superCtorDesc = BytecodeSupport.resolveSuperCall(out.superName, lwjgl2, lwjgl3)
        val emittedCtors = HashSet<String>()
        for (ctor in changed.removedConstructors.sortedBy { it.desc }) {
            if (manual != null && ctor.desc in manual.ctors) continue
            if (!emittedCtors.add(ctor.desc)) continue
            val access = if (ctor.visibility == "protected") Opcodes.ACC_PROTECTED else Opcodes.ACC_PUBLIC
            val mn = MethodNode(Opcodes.ASM9, access, "<init>", ctor.desc, null, null)
            mn.invisibleAnnotations =
                ArrayList<AnnotationNode>().apply {
                    add(AnnotationNode(PatchIndex.PATCH_CTOR_ANN_DESC))
                }
            mn.visitCode()
            mn.visitVarInsn(Opcodes.ALOAD, 0)
            for (argType in Type.getArgumentTypes(superCtorDesc)) {
                BytecodeSupport.pushDefaultValue(mn, argType)
            }
            mn.visitMethodInsn(Opcodes.INVOKESPECIAL, out.superName, "<init>", superCtorDesc, false)
            mn.visitTypeInsn(Opcodes.NEW, "java/lang/UnsupportedOperationException")
            mn.visitInsn(Opcodes.DUP)
            mn.visitLdcInsn("LWJGLX stub: ${target.replace('/', '.')}.<init>${ctor.desc}")
            mn.visitMethodInsn(
                Opcodes.INVOKESPECIAL,
                "java/lang/UnsupportedOperationException",
                "<init>",
                "(Ljava/lang/String;)V",
                false,
            )
            mn.visitInsn(Opcodes.ATHROW)
            mn.visitMaxs(0, 0)
            mn.visitEnd()
            out.methods.add(mn)
        }

        // 3. Merge removedMethods + signatureChangedMethods into ONE planning queue (docs/plan.md §2.1).
        val methodQueue = LinkedHashMap<MemberSig, MethodEntry>()
        for (m in changed.removedMethods) {
            methodQueue.putIfAbsent(MemberSig(m.name, m.desc), m)
        }
        for (sc in changed.signatureChangedMethods) {
            methodQueue.putIfAbsent(MemberSig(sc.before.name, sc.before.desc), sc.before)
        }

        var plannedMethods = 0
        var stubbedMethods = 0
        var manualCoveredMethods = 0

        for ((sig, entry) in methodQueue.entries.sortedWith(compareBy({ it.key.name }, { it.key.desc }))) {
            val nameAndParams = "${entry.name}${BytecodeSupport.paramsPrefix(entry.desc)}"
            if (manual != null && (sig in manual.exactMethods || nameAndParams in manual.methodNameAndParams)) {
                manualCoveredMethods++
                conversionEntries +=
                    ConversionEntry(
                        sourceOwner = target,
                        sourceName = entry.name,
                        sourceDesc = entry.desc,
                        status = ConversionStatus.MANUAL,
                    )
                continue
            }

            // If LWJGL 3 already has an exact same-signature method (e.g. narrowed to package-private like AL.destroy()),
            // we MUST annotate with @Replace so ClassPatcher replaces instead of clashing.
            val needsReplace = sig in targetDeclaredMethods
            val access =
                (if (entry.visibility == "protected") Opcodes.ACC_PROTECTED else Opcodes.ACC_PUBLIC) or
                    (if (entry.isStatic) Opcodes.ACC_STATIC else 0)

            val outcome =
                if (needsReplace) {
                    PlanOutcome.Unplannable("Exact signature exists on target with narrowed visibility; requires @Replace")
                } else {
                    planner.plan(
                        source = MethodRef(target, entry.name, entry.desc, entry.isStatic),
                        targetClass = target,
                    )
                }

            val emittedMethod =
                when (outcome) {
                    is PlanOutcome.Planned -> {
                        plannedMethods++
                        conversionEntries +=
                            PlannedConversionsCodec.plannedEntry(
                                sourceOwner = target,
                                sourceName = entry.name,
                                sourceDesc = entry.desc,
                                plan = outcome.plan,
                            )
                        DelegatingMethodEmitter.emit(
                            access = access,
                            plan = outcome.plan,
                            patchSuperName = out.superName,
                        )
                    }

                    is PlanOutcome.Ambiguous -> {
                        stubbedMethods++
                        conversionEntries +=
                            ConversionEntry(
                                sourceOwner = target,
                                sourceName = entry.name,
                                sourceDesc = entry.desc,
                                status = ConversionStatus.AMBIGUOUS,
                                reason =
                                    "Tied candidates: " +
                                        outcome.candidates.joinToString(", ") { it.target.toString() },
                            )
                        DelegatingMethodEmitter.emitStub(access, target, entry.name, entry.desc)
                    }

                    is PlanOutcome.Unplannable -> {
                        stubbedMethods++
                        conversionEntries +=
                            ConversionEntry(
                                sourceOwner = target,
                                sourceName = entry.name,
                                sourceDesc = entry.desc,
                                status = ConversionStatus.UNPLANNABLE,
                                reason = outcome.reason,
                            )
                        DelegatingMethodEmitter.emitStub(access, target, entry.name, entry.desc)
                    }
                }

            if (needsReplace) {
                val anns = emittedMethod.invisibleAnnotations ?: ArrayList()
                anns.add(AnnotationNode(PatchIndex.REPLACE_ANN_DESC))
                emittedMethod.invisibleAnnotations = anns
            }
            out.methods.add(emittedMethod)
        }

        // Only emit a generated patch class when it contributes at least one member OR carries a restoredSuperName
        // with no manual patch class present.
        val needsClass =
            out.fields.isNotEmpty() ||
                out.methods.isNotEmpty() ||
                (restoredSuper != null && (manual == null || manual.patchClassNames.isEmpty()))

        if (!needsClass) {
            return TargetGenResult(null, null, plannedMethods, stubbedMethods, manualCoveredMethods, injectedFields)
        }

        val cw = typeResolver.frameComputingWriter()
        out.accept(cw)
        return TargetGenResult(
            genClassName = genClassName,
            classBytes = cw.toByteArray(),
            plannedMethods = plannedMethods,
            stubbedMethods = stubbedMethods,
            manualCoveredMethods = manualCoveredMethods,
            injectedFields = injectedFields,
        )
    }

    private fun indexManualPatches(manualPatchNodes: List<ClassNode>): Map<String, ManualPatchCoverage> {
        val map = LinkedHashMap<String, ManualPatchCoverage>()
        for (node in manualPatchNodes.sortedBy { it.name }) {
            if ('$' in node.name) continue
            val target = PatchIndex.readPatchTarget(node) ?: continue
            val cov = map.getOrPut(target) { ManualPatchCoverage() }
            cov.patchClassNames += node.name

            node.fields?.forEach { f ->
                cov.exactFields += MemberSig(f.name, f.desc)
            }
            node.methods?.forEach { m ->
                if (m.name == "<init>") {
                    if (PatchIndex.isPatchConstructor(m)) {
                        cov.ctors += m.desc
                    }
                } else if (m.name != "<clinit>") {
                    cov.exactMethods += MemberSig(m.name, m.desc)
                    cov.methodNameAndParams += "${m.name}${BytecodeSupport.paramsPrefix(m.desc)}"
                }
            }
        }
        return map
    }

    private fun resolveRestoredSuper(
        target: String,
        changed: ChangedClass?,
    ): String? {
        LWJGLMigrationRegistry.RESTORED_SUPER_MAP[target]?.let { return it }
        if (changed == null || changed.removedSupertypes.isEmpty()) return null
        val super3 = lwjgl3.nodes[target]?.superName ?: BytecodeSupport.JAVA_LANG_OBJECT
        if (super3 != BytecodeSupport.JAVA_LANG_OBJECT) return null
        val super2 = lwjgl2.nodes[target]?.superName ?: return null
        if (super2 != BytecodeSupport.JAVA_LANG_OBJECT &&
            super2 in changed.removedSupertypes &&
            super2.startsWith("org/lwjgl/opengl/")
        ) {
            return super2
        }
        return null
    }
}
