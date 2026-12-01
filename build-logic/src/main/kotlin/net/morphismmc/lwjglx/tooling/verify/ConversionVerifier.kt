package net.morphismmc.lwjglx.tooling.verify

import net.morphismmc.lwjglx.tooling.graph.ClassGraph
import net.morphismmc.lwjglx.tooling.graph.MemberSig
import net.morphismmc.lwjglx.tooling.plan.MethodRef
import net.morphismmc.lwjglx.tooling.plan.NativeBuffer
import net.morphismmc.lwjglx.tooling.plan.NioBuffer
import net.morphismmc.lwjglx.tooling.plan.pipeline.CType
import net.morphismmc.lwjglx.tooling.plan.pipeline.TargetMetadataReader
import net.morphismmc.lwjglx.tooling.support.ConversionEntry
import net.morphismmc.lwjglx.tooling.support.ConversionReport
import net.morphismmc.lwjglx.tooling.support.ConversionStatus
import net.morphismmc.lwjglx.tooling.support.ConversionStepRecord
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type

data class ConversionVerificationResult(
    val plannedVerified: Int,
    val manualCount: Int,
    val unplannableCount: Int,
    val ambiguousCount: Int,
    val errors: List<String>,
)

/**
 * Pure Gradle-free verifier cross-checking every `PLANNED` conversion in `planned-conversions.json`
 * against live LWJGL 3 bytecode signatures and `@NativeType` metadata.
 */
object ConversionVerifier {
    fun verify(
        report: ConversionReport,
        lwjgl3: ClassGraph,
    ): ConversionVerificationResult {
        val reader = TargetMetadataReader(lwjgl3)
        val errors = ArrayList<String>()
        var plannedVerified = 0

        for (entry in report.entries) {
            if (entry.status == ConversionStatus.AMBIGUOUS) {
                errors += "Ambiguous call plan for ${entry.sourceOwner}.${entry.sourceName}${entry.sourceDesc}: ${entry.reason}"
                continue
            }
            if (entry.status != ConversionStatus.PLANNED) continue

            val sourceLabel = "${entry.sourceOwner}.${entry.sourceName}${entry.sourceDesc}"
            val targetOwner = entry.targetOwner
            val targetName = entry.targetName
            val targetDesc = entry.targetDesc
            if (targetOwner == null || targetName == null || targetDesc == null) {
                errors += "$sourceLabel: PLANNED entry missing target method coordinates"
                continue
            }

            val resolved = lwjgl3.flattened[targetOwner]?.exactMethods?.get(MemberSig(targetName, targetDesc))
            if (resolved == null) {
                errors += "$sourceLabel -> $targetOwner.$targetName$targetDesc: target method does not exist in LWJGL 3"
                continue
            }

            val isStatic = (resolved.access and Opcodes.ACC_STATIC) != 0
            val meta = reader.read(MethodRef(resolved.owner, resolved.name, resolved.desc, isStatic))
            if (meta == null) {
                errors += "$sourceLabel -> $targetOwner.$targetName$targetDesc: unable to read LWJGL 3 target metadata"
                continue
            }

            val srcArgs = Type.getArgumentTypes(entry.sourceDesc)
            val srcRet = Type.getReturnType(entry.sourceDesc)

            for (step in entry.paramSteps) {
                verifyParamStep(sourceLabel, srcArgs, step, meta, errors)
            }
            verifyReturnPlan(sourceLabel, srcRet, entry, meta, errors)
            plannedVerified++
        }

        return ConversionVerificationResult(
            plannedVerified = plannedVerified,
            manualCount = report.summary.manual,
            unplannableCount = report.summary.unplannable,
            ambiguousCount = report.summary.ambiguous,
            errors = errors,
        )
    }

    private fun verifyParamStep(
        sourceLabel: String,
        srcArgs: Array<Type>,
        step: ConversionStepRecord,
        meta: net.morphismmc.lwjglx.tooling.plan.pipeline.MethodMeta,
        errors: MutableList<String>,
    ) {
        for (ti in step.targetIndices) {
            if (ti !in meta.params.indices) {
                errors += "$sourceLabel [${step.conversion}]: target param index $ti out of bounds for ${meta.method}"
                return
            }
        }
        for (si in step.sourceIndices) {
            if (si !in srcArgs.indices) {
                errors += "$sourceLabel [${step.conversion}]: source param index $si out of bounds"
                return
            }
        }

        when (step.conversion) {
            "ADDRESS" -> {
                val srcType = srcArgs[step.sourceIndices.single()]
                val tgtParam = meta.params[step.targetIndices.single()]
                if (tgtParam.type != Type.LONG_TYPE) {
                    errors += "$sourceLabel [ADDRESS]: target param ${tgtParam.index} must be long (J), got ${tgtParam.type.descriptor}"
                    return
                }
                val cType = tgtParam.cType
                if (cType == null || cType.isScalar) {
                    errors +=
                        "$sourceLabel [ADDRESS]: target param ${tgtParam.index} must carry non-scalar @NativeType, got '${tgtParam.nativeType}'"
                    return
                }
                val nativeBuf = NativeBuffer.fromType(srcType)
                if (nativeBuf == null) {
                    errors +=
                        "$sourceLabel [ADDRESS]: source param ${step.sourceIndices.single()} is not a NativeBuffer (${srcType.descriptor})"
                    return
                }
                if (cType.pointerDepth >= 2 && nativeBuf != NativeBuffer.PointerBuffer) {
                    errors += "$sourceLabel [ADDRESS]: pointerDepth=${cType.pointerDepth} requires PointerBuffer, got ${srcType.descriptor}"
                }
                if (nativeBuf is NativeBuffer.Nio &&
                    nativeBuf.buffer.isTyped &&
                    !cType.isVoidPointer &&
                    cType.elementBytes != null &&
                    cType.elementBytes != nativeBuf.buffer.elementWidth
                ) {
                    errors +=
                        "$sourceLabel [ADDRESS]: buffer width ${nativeBuf.buffer.elementWidth} != C element width ${cType.elementBytes} ('${cType.raw}')"
                }
            }

            "TYPED_VIEW" -> {
                val tgtParam = meta.params[step.targetIndices.single()]
                val cType = tgtParam.cType
                if (cType != null && cType.isScalar) {
                    errors += "$sourceLabel [TYPED_VIEW]: target param ${tgtParam.index} must not be scalar ('${cType.raw}')"
                }
                if (NioBuffer.fromType(tgtParam.type)?.isTyped != true) {
                    errors +=
                        "$sourceLabel [TYPED_VIEW]: target param ${tgtParam.index} must be a typed NIO buffer, got ${tgtParam.type.descriptor}"
                }
            }

            "BYTE_VIEW" -> {
                val tgtParam = meta.params[step.targetIndices.single()]
                if (tgtParam.type.internalName != NioBuffer.BYTE.internalName) {
                    errors += "$sourceLabel [BYTE_VIEW]: target param ${tgtParam.index} must be ByteBuffer, got ${tgtParam.type.descriptor}"
                }
            }

            "RETYPE" -> {
                val srcBuf = NioBuffer.fromType(srcArgs[step.sourceIndices.single()])
                val tgtParam = meta.params[step.targetIndices.single()]
                val tgtBuf = NioBuffer.fromType(tgtParam.type)
                if (srcBuf == null || tgtBuf == null || !srcBuf.isTyped || !tgtBuf.isTyped) {
                    errors += "$sourceLabel [RETYPE]: source and target must both be typed NIO buffers"
                    return
                }
                if (srcBuf.elementWidth != tgtBuf.elementWidth) {
                    errors += "$sourceLabel [RETYPE]: source width ${srcBuf.elementWidth} != target width ${tgtBuf.elementWidth}"
                }
                val cType = tgtParam.cType
                if (cType != null && !cType.isVoidPointer && cType.elementBytes != null && cType.elementBytes != tgtBuf.elementWidth) {
                    errors +=
                        "$sourceLabel [RETYPE]: target width ${tgtBuf.elementWidth} != C element width ${cType.elementBytes} ('${cType.raw}')"
                }
            }

            "BYTE_SIZE_AND_ADDRESS" -> {
                if (step.targetIndices.size != 2) {
                    errors += "$sourceLabel [BYTE_SIZE_AND_ADDRESS]: expected 2 target indices, got ${step.targetIndices}"
                    return
                }
                val p0 = meta.params[step.targetIndices[0]]
                val p1 = meta.params[step.targetIndices[1]]
                val sizeParam =
                    if (p0.cType?.let { it.isByteSizeScalar || it.isSizeScalar } == true) {
                        p0
                    } else if (p1.cType?.let { it.isByteSizeScalar || it.isSizeScalar } == true) {
                        p1
                    } else {
                        null
                    }
                val addrParam = if (sizeParam === p0) p1 else p0
                if (sizeParam == null || sizeParam.cType == null) {
                    errors +=
                        "$sourceLabel [BYTE_SIZE_AND_ADDRESS]: length target param must carry size @NativeType (${p0.nativeType}, ${p1.nativeType})"
                }
                if (addrParam.type != Type.LONG_TYPE || addrParam.cType?.isPointer != true) {
                    errors +=
                        "$sourceLabel [BYTE_SIZE_AND_ADDRESS]: address target param ${addrParam.index} must be pointer long ('${addrParam.nativeType}')"
                }
            }

            "GL_TYPE", "GL_TYPE_UNSIGNED" -> {
                val tgtParam = meta.params[step.targetIndices.single()]
                if (tgtParam.cType?.isEnum != true) {
                    errors +=
                        "$sourceLabel [${step.conversion}]: target param ${tgtParam.index} must be GL/AL enum typedef, got '${tgtParam.nativeType}'"
                }
            }

            "INT_TO_FLOAT" -> {
                val tgtParam = meta.params[step.targetIndices.single()]
                if (tgtParam.type != Type.FLOAT_TYPE) {
                    errors +=
                        "$sourceLabel [INT_TO_FLOAT]: target param ${tgtParam.index} must be float (F), got ${tgtParam.type.descriptor}"
                }
                if (tgtParam.cType?.isEnum == true) {
                    errors += "$sourceLabel [INT_TO_FLOAT]: target param ${tgtParam.index} must not be enum ('${tgtParam.nativeType}')"
                }
            }

            "UNWRAP_HANDLE" -> {
                val srcType = srcArgs[step.sourceIndices.single()]
                val tgtParam = meta.params[step.targetIndices.single()]
                if (tgtParam.type != Type.LONG_TYPE) {
                    errors +=
                        "$sourceLabel [UNWRAP_HANDLE]: target param ${tgtParam.index} must be long (J), got ${tgtParam.type.descriptor}"
                    return
                }
                val cType = tgtParam.cType
                if (cType == null || cType.isEnum) {
                    errors +=
                        "$sourceLabel [UNWRAP_HANDLE]: target param ${tgtParam.index} must not be enum/untyped ('${tgtParam.nativeType}')"
                    return
                }
                if (!isCompatibleHandleCType(srcType.internalName, cType)) {
                    errors += "$sourceLabel [UNWRAP_HANDLE]: wrapper ${srcType.internalName} incompatible with @NativeType '${cType.raw}'"
                }
            }
        }
    }

    private fun verifyReturnPlan(
        sourceLabel: String,
        srcRet: Type,
        entry: ConversionEntry,
        meta: net.morphismmc.lwjglx.tooling.plan.pipeline.MethodMeta,
        errors: MutableList<String>,
    ) {
        when (entry.returnConversion) {
            "WRAP_HANDLE" -> {
                if (meta.returnType != Type.LONG_TYPE) {
                    errors += "$sourceLabel [WRAP_HANDLE]: target return must be long (J), got ${meta.returnType.descriptor}"
                    return
                }
                val cType = meta.returnCType
                if (cType == null || cType.isEnum || !isCompatibleHandleCType(srcRet.internalName, cType)) {
                    errors +=
                        "$sourceLabel [WRAP_HANDLE]: return wrapper ${srcRet.internalName} incompatible with @NativeType '${meta.returnNativeType}'"
                }
            }

            "BYTE_BUFFER_WITH_SIZE" -> {
                if (srcRet.internalName != NioBuffer.BYTE.internalName || meta.returnType != Type.LONG_TYPE) {
                    errors +=
                        "$sourceLabel [BYTE_BUFFER_WITH_SIZE]: expected ByteBuffer <- long, got ${srcRet.descriptor} <- ${meta.returnType.descriptor}"
                }
            }
        }
    }

    private fun isCompatibleHandleCType(
        wrapperInternalName: String,
        cType: CType,
    ): Boolean =
        when (wrapperInternalName) {
            "org/lwjgl/opengl/GLSync" -> cType.baseType == "GLsync"
            "org/lwjgl/openal/ALCdevice" -> cType.baseType == "ALCdevice"
            "org/lwjgl/openal/ALCcontext" -> cType.baseType == "ALCcontext"
            else -> cType.isHandleType || cType.isPointer
        }

    fun renderReport(result: ConversionVerificationResult): String =
        buildString {
            appendLine("# LWJGLX Planned Conversions @NativeType Verification")
            appendLine("Planned entries verified: ${result.plannedVerified}")
            appendLine("Manual entries: ${result.manualCount}")
            appendLine("Ambiguous entries: ${result.ambiguousCount}")
            appendLine("Unplannable entries: ${result.unplannableCount}")
            appendLine("Violations: ${result.errors.size}")
            appendLine()
            if (result.errors.isEmpty()) {
                appendLine("[OK] All ${result.plannedVerified} planned conversions match LWJGL 3 @NativeType metadata.")
            } else {
                appendLine("[FAIL] Conversion verification violations:")
                for (err in result.errors) {
                    appendLine("  - $err")
                }
            }
        }
}
