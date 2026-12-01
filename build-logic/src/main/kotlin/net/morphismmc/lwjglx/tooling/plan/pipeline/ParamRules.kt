package net.morphismmc.lwjglx.tooling.plan.pipeline

import net.morphismmc.lwjglx.tooling.plan.NativeBuffer
import net.morphismmc.lwjglx.tooling.plan.NioBuffer
import net.morphismmc.lwjglx.tooling.plan.ParamStep
import org.objectweb.asm.Type

/**
 * Declarative implementations of the 12 [ParamRule]s and their `@NativeType` safety tables
 * (`NON_BYTE_COUNT_NAMES`, `NULLABLE_FALLBACK_METHODS`).
 *
 * Ordering in [defaultRules] enforces Guardrail 2 (`GL_TYPE_UNSIGNED` and `GL_TYPE` before
 * `BYTE_SIZE_AND_ADDRESS`).
 */
internal object ParamRules {
    const val GL_BYTE = 0x1400
    const val GL_UNSIGNED_BYTE = 0x1401
    const val GL_SHORT = 0x1402
    const val GL_UNSIGNED_SHORT = 0x1403
    const val GL_INT = 0x1404
    const val GL_UNSIGNED_INT = 0x1405
    const val GL_FLOAT = 0x1406
    const val GL_DOUBLE = 0x140A

    /** Parameter names that represent element counts, offsets, or dimensions rather than byte lengths. */
    val NON_BYTE_COUNT_NAMES: Set<String> =
        setOf(
            "offset",
            "offsets",
            "num_entries",
            "entries",
            "stride",
            "components",
            "count",
            "uniformCount",
            "maxCount",
            "drawcount",
            "primcount",
            "primCount",
            "instancecount",
            "instanceCount",
            "width",
            "height",
            "depth",
        )

    /** Unsafe `n*` methods whose pointer parameter may legally be `null` (0L) even without `@Nullable`. */
    val NULLABLE_FALLBACK_METHODS: Set<String> =
        setOf(
            "nglVertexPointer",
            "nglNormalPointer",
            "nglColorPointer",
            "nglTexCoordPointer",
            "nglSecondaryColorPointer",
            "nglFogCoordPointer",
            "nglEdgeFlagPointer",
            "nglIndexPointer",
            "nglVertexAttribPointer",
            "nglVertexAttribIPointer",
            "nglVertexAttribLPointer",
            "nglVertexAttribPointerARB",
            "nglDrawElements",
            "nglDrawRangeElements",
            "nglDrawRangeElementsEXT",
            "nglDrawElementsBaseVertex",
            "nglDrawElementsInstanced",
            "nglDrawElementsInstancedARB",
            "nglDrawElementsInstancedEXT",
            "nglDrawElementsInstancedBaseVertex",
            "nglDrawElementsInstancedBaseInstance",
            "nglDrawElementsInstancedBaseVertexBaseInstance",
            "nglMultiDrawElements",
            "nglMultiDrawElementsBaseVertex",
            "nglBindTextures",
            "nglBindSamplers",
            "nglBindImageTextures",
            "nglBindVertexBuffers",
            "nglBufferData",
            "nglBufferDataARB",
            "nglBufferSubData",
            "nglBufferSubDataARB",
            "nglNamedBufferData",
            "nglNamedBufferSubData",
            "nglTexImage1D",
            "nglTexImage2D",
            "nglTexImage3D",
            "nglTexSubImage1D",
            "nglTexSubImage2D",
            "nglTexSubImage3D",
            "nglReadPixels",
            "nglClearBufferData",
            "nglClearBufferSubData",
            "nglClearTexImage",
            "nglClearTexSubImage",
            "nglDrawArraysIndirect",
            "nglDrawElementsIndirect",
            "nglMultiDrawArraysIndirect",
            "nglMultiDrawElementsIndirect",
        )

    fun defaultRules(handles: HandleClassifier): List<ParamRule> =
        listOf(
            // Guardrail 2: evaluate GL_TYPE_UNSIGNED and GL_TYPE before BYTE_SIZE_AND_ADDRESS.
            GlTypeUnsignedRule,
            GlTypeRule,
            ByteSizeAndAddressRule,
            ExplicitCountAddressRule,
            DirectRule,
            UnwrapHandleRule(handles),
            IntToFloatRule,
            AddressRule,
            StackSingleElementRule,
            TypedViewRule,
            ByteViewRule,
            RetypeRule,
        )

    private fun isGlTypeEnumTarget(target: ParamMeta): Boolean {
        if (target.type != Type.INT_TYPE) return false
        if (target.cType?.isEnum != true) return false
        val enumName = target.name?.lowercase() ?: return false
        return enumName == "type" || enumName.endsWith("type")
    }

    private object GlTypeUnsignedRule : ParamRule {
        override val consumesGlType: Boolean = true

        override fun match(
            ctx: MatchContext,
            si: Int,
            ti: Int,
        ): ParamStep? {
            if (!ctx.hasSource(si) || ctx.sourceType(si) != Type.BOOLEAN_TYPE) return null
            val enumTarget = ctx.targetParam(ti)
            if (!isGlTypeEnumTarget(enumTarget)) return null

            val buf = ctx.findUniqueFollowingTypedBuffer(si + 1) ?: return null
            val (unsignedConst, signedConst) =
                when (buf) {
                    NioBuffer.BYTE -> GL_UNSIGNED_BYTE to GL_BYTE
                    NioBuffer.SHORT -> GL_UNSIGNED_SHORT to GL_SHORT
                    NioBuffer.INT -> GL_UNSIGNED_INT to GL_INT
                    else -> return null
                }

            return ParamStep.GlTypeUnsigned(
                sourceIndex = si,
                targetIndex = ti,
                unsignedConstant = unsignedConst,
                signedConstant = signedConst,
                elementWidth = buf.elementWidth,
                targetNativeType = enumTarget.nativeType,
            )
        }
    }

    private object GlTypeRule : ParamRule {
        override val consumesGlType: Boolean = true

        override fun match(
            ctx: MatchContext,
            si: Int,
            ti: Int,
        ): ParamStep? {
            if (!ctx.hasSource(si)) return null
            val enumTarget = ctx.targetParam(ti)
            if (!isGlTypeEnumTarget(enumTarget)) return null

            val buf = ctx.findUniqueFollowingTypedBuffer(si) ?: return null
            val isNormalPointer = ctx.source.name == "glNormalPointer" || ctx.source.name == "nglNormalPointer"
            val glTypeConst =
                when (buf) {
                    NioBuffer.BYTE -> if (isNormalPointer) GL_BYTE else GL_UNSIGNED_BYTE
                    NioBuffer.SHORT -> GL_SHORT
                    NioBuffer.INT -> GL_INT
                    NioBuffer.FLOAT -> GL_FLOAT
                    NioBuffer.DOUBLE -> GL_DOUBLE
                    NioBuffer.GENERIC, NioBuffer.CHAR, NioBuffer.LONG -> return null
                }

            return ParamStep.GlType(
                targetIndex = ti,
                glTypeConstant = glTypeConst,
                elementWidth = buf.elementWidth,
                targetNativeType = enumTarget.nativeType,
            )
        }
    }

    private object ByteSizeAndAddressRule : ParamRule {
        override fun match(
            ctx: MatchContext,
            si: Int,
            ti: Int,
        ): ParamStep? {
            if (!ctx.hasSource(si) || !ctx.hasTarget(ti + 1)) return null
            val buf = NioBuffer.fromType(ctx.sourceType(si))?.takeIf { it.isTyped } ?: return null

            val first = ctx.targetParam(ti)
            val second = ctx.targetParam(ti + 1)
            // Prefer leading `(byteSize, addr)` (e.g. `nglBufferData`); fall back to trailing `(addr, byteSize)`
            // (e.g. `nglProgramBinary(program, binaryFormat, binary, length)`).
            return matchPair(ctx, si, buf, sizeTarget = first, addrTarget = second)
                ?: matchPair(ctx, si, buf, sizeTarget = second, addrTarget = first)
        }

        private fun matchPair(
            ctx: MatchContext,
            si: Int,
            buf: NioBuffer,
            sizeTarget: ParamMeta,
            addrTarget: ParamMeta,
        ): ParamStep.ByteSizeAndAddress? {
            if (sizeTarget.type != Type.INT_TYPE && sizeTarget.type != Type.LONG_TYPE) return null
            if (addrTarget.type != Type.LONG_TYPE) return null

            // Guardrail 3: NON_BYTE_COUNT_NAMES and @NativeType byte-size check.
            val sizeName = sizeTarget.name
            if (sizeName != null && sizeName in NON_BYTE_COUNT_NAMES) return null

            val sizeCType = sizeTarget.cType ?: return null
            val addrCType = addrTarget.cType ?: return null
            if (!addrCType.isCompatibleBufferAddress(buf)) return null

            val validSizeType =
                sizeCType.isByteSizeScalar ||
                    (sizeCType.isSizeScalar && (addrCType.isVoidPointer || addrCType.elementBytes == 1))
            if (!validSizeType) return null

            return ParamStep.ByteSizeAndAddress(
                sourceIndex = si,
                sizeTargetIndex = sizeTarget.index,
                addressTargetIndex = addrTarget.index,
                buffer = buf,
                sizeTargetType = sizeTarget.type,
                nullable = ctx.isNullablePointer(addrTarget),
                sizeNativeType = sizeTarget.nativeType,
                addressNativeType = addrTarget.nativeType,
            )
        }
    }

    private object ExplicitCountAddressRule : ParamRule {
        override fun match(
            ctx: MatchContext,
            si: Int,
            ti: Int,
        ): ParamStep? {
            if (!TargetMetadataReader.isUnsafeNMethod(ctx.targetMeta.name)) return null
            if (!ctx.hasSource(si + 1) || !ctx.hasTarget(ti + 1)) return null
            if (ctx.sourceType(si) != Type.INT_TYPE) return null

            val countTarget = ctx.targetParam(ti)
            val addrTarget = ctx.targetParam(ti + 1)
            if (countTarget.type != Type.INT_TYPE || addrTarget.type != Type.LONG_TYPE) return null
            if (countTarget.cType?.isEnum == true || countTarget.cType?.isBool == true) return null

            val buffer = NativeBuffer.fromType(ctx.sourceType(si + 1)) ?: return null
            val addrCType = addrTarget.cType ?: return null
            if (!addrCType.isCompatibleAddress(buffer)) return null

            return ParamStep.ExplicitCountAddress(
                countSourceIndex = si,
                bufferSourceIndex = si + 1,
                countTargetIndex = ti,
                addressTargetIndex = ti + 1,
                buffer = buffer,
                // Always null-safe so multi-slot `n*` calls (e.g. nglBindTextures) support null unbinding.
                nullable = true,
                countNativeType = countTarget.nativeType,
                addressNativeType = addrTarget.nativeType,
            )
        }
    }

    private object DirectRule : ParamRule {
        override fun match(
            ctx: MatchContext,
            si: Int,
            ti: Int,
        ): ParamStep? {
            if (!ctx.hasSource(si)) return null
            val src = ctx.sourceType(si)
            val tgt = ctx.targetParam(ti)
            val tgtType = tgt.type
            val isStringToCharSeq =
                src.sort == Type.OBJECT &&
                    src.internalName == "java/lang/String" &&
                    tgtType.sort == Type.OBJECT &&
                    tgtType.internalName == "java/lang/CharSequence"
            if (src != tgtType && !isStringToCharSeq) return null

            return ParamStep.Direct(
                sourceIndex = si,
                targetIndex = ti,
                sourceType = src,
                targetType = tgtType,
                targetNativeType = tgt.nativeType,
            )
        }
    }

    private class UnwrapHandleRule(
        private val handles: HandleClassifier,
    ) : ParamRule {
        override fun match(
            ctx: MatchContext,
            si: Int,
            ti: Int,
        ): ParamStep? {
            if (!ctx.hasSource(si)) return null
            val src = ctx.sourceType(si)
            val tgt = ctx.targetParam(ti)
            if (src.sort != Type.OBJECT || tgt.type != Type.LONG_TYPE) return null
            val handleKind = handles.classifyUnwrap(src.internalName) ?: return null
            if (!handles.isCompatibleCType(src.internalName, tgt.cType)) return null

            return ParamStep.UnwrapHandle(
                sourceIndex = si,
                targetIndex = ti,
                sourceType = src,
                handleKind = handleKind,
                targetNativeType = tgt.nativeType,
            )
        }
    }

    private object IntToFloatRule : ParamRule {
        override fun match(
            ctx: MatchContext,
            si: Int,
            ti: Int,
        ): ParamStep? {
            if (!ctx.hasSource(si)) return null
            val tgt = ctx.targetParam(ti)
            if (ctx.sourceType(si) != Type.INT_TYPE || tgt.type != Type.FLOAT_TYPE) return null
            if (tgt.cType?.isEnum == true) return null

            return ParamStep.IntToFloat(
                sourceIndex = si,
                targetIndex = ti,
                targetNativeType = tgt.nativeType,
            )
        }
    }

    private object AddressRule : ParamRule {
        override fun match(
            ctx: MatchContext,
            si: Int,
            ti: Int,
        ): ParamStep? {
            if (!ctx.hasSource(si)) return null
            val tgt = ctx.targetParam(ti)
            if (tgt.type != Type.LONG_TYPE) return null
            val buffer = NativeBuffer.fromType(ctx.sourceType(si)) ?: return null
            val cType = tgt.cType ?: return null
            if (!cType.isCompatibleAddress(buffer)) return null

            return ParamStep.Address(
                sourceIndex = si,
                targetIndex = ti,
                buffer = buffer,
                nullable = ctx.isNullablePointer(tgt),
                targetNativeType = tgt.nativeType,
            )
        }
    }

    private object StackSingleElementRule : ParamRule {
        override fun match(
            ctx: MatchContext,
            si: Int,
            ti: Int,
        ): ParamStep? {
            if (!ctx.hasSource(si)) return null
            val src = ctx.sourceType(si)
            val tgt = ctx.targetParam(ti)
            if (tgt.cType?.pointerDepth != 1) return null
            val expectedBuffer = NioBuffer.fromScalarType(src) ?: return null
            if (NioBuffer.fromType(tgt.type) != expectedBuffer) return null

            return ParamStep.StackSingleElement(
                sourceIndex = si,
                targetIndex = ti,
                sourceType = src,
                targetBuffer = expectedBuffer,
                targetNativeType = tgt.nativeType,
            )
        }
    }

    private object TypedViewRule : ParamRule {
        override fun match(
            ctx: MatchContext,
            si: Int,
            ti: Int,
        ): ParamStep? {
            if (!ctx.hasSource(si)) return null
            if (NioBuffer.fromType(ctx.sourceType(si)) != NioBuffer.BYTE) return null
            val tgt = ctx.targetParam(ti)
            val tgtBuf = NioBuffer.fromType(tgt.type)?.takeIf { it.byteBufferViewMethod != null } ?: return null
            val cType = tgt.cType ?: return null
            if (!cType.isCompatibleBufferAddress(tgtBuf)) return null

            return ParamStep.TypedView(
                sourceIndex = si,
                targetIndex = ti,
                targetBuffer = tgtBuf,
                nullable = ctx.isNullablePointer(tgt),
                targetNativeType = tgt.nativeType,
            )
        }
    }

    private object ByteViewRule : ParamRule {
        override fun match(
            ctx: MatchContext,
            si: Int,
            ti: Int,
        ): ParamStep? {
            if (!ctx.hasSource(si)) return null
            val srcBuf = NioBuffer.fromType(ctx.sourceType(si))?.takeIf { it.isTyped && it != NioBuffer.BYTE } ?: return null
            val tgt = ctx.targetParam(ti)
            if (NioBuffer.fromType(tgt.type) != NioBuffer.BYTE) return null
            val cType = tgt.cType ?: return null
            if (!cType.isCompatibleBufferAddress(NioBuffer.BYTE)) return null

            return ParamStep.ByteView(
                sourceIndex = si,
                targetIndex = ti,
                sourceBuffer = srcBuf,
                nullable = ctx.isNullablePointer(tgt),
                targetNativeType = tgt.nativeType,
            )
        }
    }

    private object RetypeRule : ParamRule {
        override fun match(
            ctx: MatchContext,
            si: Int,
            ti: Int,
        ): ParamStep? {
            if (!ctx.hasSource(si)) return null
            val srcBuf = NioBuffer.fromType(ctx.sourceType(si))?.takeIf { it.isTyped } ?: return null
            val tgt = ctx.targetParam(ti)
            val tgtBuf = NioBuffer.fromType(tgt.type)?.takeIf { it.isNumeric } ?: return null
            if (srcBuf == tgtBuf || srcBuf.elementWidth != tgtBuf.elementWidth) return null
            val cType = tgt.cType ?: return null
            if (!cType.isCompatibleBufferAddress(tgtBuf)) return null

            return ParamStep.Retype(
                sourceIndex = si,
                targetIndex = ti,
                sourceBuffer = srcBuf,
                targetBuffer = tgtBuf,
                nullable = ctx.isNullablePointer(tgt),
                targetNativeType = tgt.nativeType,
            )
        }
    }
}
