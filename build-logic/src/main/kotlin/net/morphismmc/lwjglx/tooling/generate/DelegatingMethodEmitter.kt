package net.morphismmc.lwjglx.tooling.generate

import net.morphismmc.lwjglx.tooling.plan.CallGuard
import net.morphismmc.lwjglx.tooling.plan.CallPlan
import net.morphismmc.lwjglx.tooling.plan.HandleKind
import net.morphismmc.lwjglx.tooling.plan.NativeBuffer
import net.morphismmc.lwjglx.tooling.plan.NioBuffer
import net.morphismmc.lwjglx.tooling.plan.ParamStep
import net.morphismmc.lwjglx.tooling.plan.ReturnPlan
import org.objectweb.asm.Label
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import org.objectweb.asm.tree.MethodNode

/**
 * Pure-ASM bytecode emitter translating a [CallPlan] into a Java 8 (`V1_8`) delegating method body,
 * shared by `FORWARD` shims and `:patch:generatePatches`.
 */
object DelegatingMethodEmitter {
    private const val MEMORY_UTIL = "org/lwjgl/system/MemoryUtil"
    private const val MEMORY_STACK = "org/lwjgl/system/MemoryStack"
    private const val BUFFER_BOUNDS = "net/morphismmc/lwjglx/BufferBounds"
    private const val GL_CLIENT_ARRAYS = "net/morphismmc/lwjglx/GLClientArrays"
    private const val POINTER_BUFFERS = "net/morphismmc/lwjglx/PointerBuffers"
    private const val NATIVE_VIEWS = "net/morphismmc/lwjglx/NativeViews"

    /** Emits a complete [MethodNode] for [plan], ready to be written through `TypeResolver.frameComputingWriter()`. */
    fun emit(
        access: Int,
        plan: CallPlan,
        exceptions: Array<String>? = null,
        patchSuperName: String? = null,
    ): MethodNode {
        val cleanAccess = access and Opcodes.ACC_NATIVE.inv() and Opcodes.ACC_ABSTRACT.inv()
        val node = MethodNode(Opcodes.ASM9, cleanAccess, plan.source.name, plan.source.desc, null, exceptions)
        emitBody(node, plan, patchSuperName)
        return node
    }

    /** Emits an `UnsupportedOperationException` stub method body. */
    fun emitStub(
        access: Int,
        owner: String,
        name: String,
        desc: String,
        exceptions: Array<String>? = null,
    ): MethodNode {
        val cleanAccess = access and Opcodes.ACC_NATIVE.inv() and Opcodes.ACC_ABSTRACT.inv()
        val node = MethodNode(Opcodes.ASM9, cleanAccess, name, desc, null, exceptions)
        node.visitCode()
        node.visitTypeInsn(Opcodes.NEW, "java/lang/UnsupportedOperationException")
        node.visitInsn(Opcodes.DUP)
        node.visitLdcInsn("LWJGLX stub: ${owner.replace('/', '.')}.$name")
        node.visitMethodInsn(
            Opcodes.INVOKESPECIAL,
            "java/lang/UnsupportedOperationException",
            "<init>",
            "(Ljava/lang/String;)V",
            false,
        )
        node.visitInsn(Opcodes.ATHROW)
        node.visitMaxs(0, 0)
        node.visitEnd()
        return node
    }

    private fun emitBody(
        mv: MethodVisitor,
        plan: CallPlan,
        patchSuperName: String?,
    ) {
        val sourceArgs = plan.source.argumentTypes
        val sourceRet = plan.source.returnType

        // Compute JVM local slot for each source parameter.
        val paramSlots = IntArray(sourceArgs.size)
        var nextLocal = if (plan.source.isStatic) 0 else 1
        for (i in sourceArgs.indices) {
            paramSlots[i] = nextLocal
            nextLocal += sourceArgs[i].size
        }

        mv.visitCode()

        // 1. Pre-call guards (`BufferBounds` / `GLClientArrays`).
        for (guard in plan.guards) {
            emitGuard(mv, guard, paramSlots)
        }

        // 2. Optional MemoryStack try-finally framing for StackSingleElement.
        val usesStack = plan.paramSteps.any { it is ParamStep.StackSingleElement }
        var stackSlot = -1
        val tryStart = Label()
        val tryEnd = Label()
        val catchHandler = Label()
        if (usesStack) {
            stackSlot = nextLocal++
            mv.visitMethodInsn(
                Opcodes.INVOKESTATIC,
                MEMORY_STACK,
                "stackPush",
                "()L$MEMORY_STACK;",
                false,
            )
            mv.visitVarInsn(Opcodes.ASTORE, stackSlot)
            mv.visitTryCatchBlock(tryStart, tryEnd, catchHandler, null)
            mv.visitLabel(tryStart)
        }

        // 3. Push receiver if instance call.
        if (!plan.target.isStatic) {
            mv.visitVarInsn(Opcodes.ALOAD, 0)
        }

        // 4. Push converted arguments.
        for (step in plan.paramSteps) {
            emitParamStep(mv, step, paramSlots, stackSlot)
        }

        // 5. Invoke target LWJGL 3 method.
        val invokeOp =
            when {
                plan.target.isStatic -> Opcodes.INVOKESTATIC
                plan.targetIsInterface -> Opcodes.INVOKEINTERFACE
                patchSuperName != null && plan.target.owner == patchSuperName -> Opcodes.INVOKESPECIAL
                else -> Opcodes.INVOKEVIRTUAL
            }
        mv.visitMethodInsn(
            invokeOp,
            plan.target.owner,
            plan.target.name,
            plan.target.desc,
            plan.targetIsInterface,
        )

        // 6. Convert return value.
        val retLocal = emitReturnConversion(mv, plan, sourceRet, paramSlots, nextLocal)
        if (retLocal >= 0) {
            nextLocal = retLocal + sourceRet.size
        }

        // 7. Close MemoryStack on both normal and exceptional exit paths.
        if (usesStack) {
            if (sourceRet != Type.VOID_TYPE) {
                val savedRet = nextLocal
                nextLocal += sourceRet.size
                mv.visitVarInsn(sourceRet.getOpcode(Opcodes.ISTORE), savedRet)
                mv.visitLabel(tryEnd)
                mv.visitVarInsn(Opcodes.ALOAD, stackSlot)
                mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, MEMORY_STACK, "close", "()V", false)
                mv.visitVarInsn(sourceRet.getOpcode(Opcodes.ILOAD), savedRet)
                mv.visitInsn(sourceRet.getOpcode(Opcodes.IRETURN))
            } else {
                mv.visitLabel(tryEnd)
                mv.visitVarInsn(Opcodes.ALOAD, stackSlot)
                mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, MEMORY_STACK, "close", "()V", false)
                mv.visitInsn(Opcodes.RETURN)
            }

            mv.visitLabel(catchHandler)
            val exSlot = nextLocal++
            mv.visitVarInsn(Opcodes.ASTORE, exSlot)
            mv.visitVarInsn(Opcodes.ALOAD, stackSlot)
            mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, MEMORY_STACK, "close", "()V", false)
            mv.visitVarInsn(Opcodes.ALOAD, exSlot)
            mv.visitInsn(Opcodes.ATHROW)
        } else {
            mv.visitInsn(sourceRet.getOpcode(Opcodes.IRETURN))
        }

        mv.visitMaxs(0, 0)
        mv.visitEnd()
    }

    private fun emitGuard(
        mv: MethodVisitor,
        guard: CallGuard,
        paramSlots: IntArray,
    ) {
        when (guard) {
            is CallGuard.BufferBounds -> {
                mv.visitVarInsn(Opcodes.ALOAD, paramSlots[guard.sourceParamIndex])
                pushInt(mv, guard.minCount)
                val methodName = if (guard.nullable) "checkSafe" else "check"
                val argDesc = if (guard.isPointerBuffer) "Lorg/lwjgl/PointerBuffer;" else "Ljava/nio/Buffer;"
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, BUFFER_BOUNDS, methodName, "($argDesc" + "I)V", false)
            }

            is CallGuard.KeepBufferRef -> {
                pushInt(mv, guard.slot)
                mv.visitVarInsn(Opcodes.ALOAD, paramSlots[guard.sourceParamIndex])
                mv.visitMethodInsn(
                    Opcodes.INVOKESTATIC,
                    GL_CLIENT_ARRAYS,
                    "keep",
                    "(ILjava/nio/Buffer;)V",
                    false,
                )
            }
        }
    }

    private fun emitParamStep(
        mv: MethodVisitor,
        step: ParamStep,
        paramSlots: IntArray,
        stackSlot: Int,
    ) {
        when (step) {
            is ParamStep.Direct -> {
                mv.visitVarInsn(step.sourceType.getOpcode(Opcodes.ILOAD), paramSlots[step.sourceIndex])
            }

            is ParamStep.UnwrapHandle -> {
                val nonNull = Label()
                val done = Label()
                mv.visitVarInsn(Opcodes.ALOAD, paramSlots[step.sourceIndex])
                mv.visitInsn(Opcodes.DUP)
                mv.visitJumpInsn(Opcodes.IFNONNULL, nonNull)
                mv.visitInsn(Opcodes.POP)
                mv.visitInsn(Opcodes.LCONST_0)
                mv.visitJumpInsn(Opcodes.GOTO, done)
                mv.visitLabel(nonNull)
                when (step.handleKind) {
                    HandleKind.ALC_DEVICE -> {
                        mv.visitFieldInsn(Opcodes.GETFIELD, HandleKind.ALC_DEVICE.internalName, "device", "J")
                    }

                    HandleKind.ALC_CONTEXT -> {
                        mv.visitFieldInsn(Opcodes.GETFIELD, HandleKind.ALC_CONTEXT.internalName, "context", "J")
                    }

                    HandleKind.POINTER_WRAPPER -> {
                        if (step.sourceType.internalName == HandleKind.POINTER_WRAPPER.internalName) {
                            mv.visitMethodInsn(
                                Opcodes.INVOKEINTERFACE,
                                HandleKind.POINTER_WRAPPER.internalName,
                                "getPointer",
                                "()J",
                                true,
                            )
                        } else {
                            mv.visitMethodInsn(
                                Opcodes.INVOKEVIRTUAL,
                                step.sourceType.internalName,
                                "getPointer",
                                "()J",
                                false,
                            )
                        }
                    }
                }
                mv.visitLabel(done)
            }

            is ParamStep.IntToFloat -> {
                mv.visitVarInsn(Opcodes.ILOAD, paramSlots[step.sourceIndex])
                mv.visitInsn(Opcodes.I2F)
            }

            is ParamStep.Address -> {
                emitBufferAddress(mv, paramSlots[step.sourceIndex], step.buffer, step.nullable)
            }

            is ParamStep.ByteSizeAndAddress -> {
                val slot = paramSlots[step.sourceIndex]
                if (step.addressFirst) {
                    emitBufferAddress(mv, slot, NativeBuffer.Nio(step.buffer), step.nullable)
                    emitByteSize(mv, slot, step.buffer.elementWidth, step.sizeTargetType, step.nullable)
                } else {
                    emitByteSize(mv, slot, step.buffer.elementWidth, step.sizeTargetType, step.nullable)
                    emitBufferAddress(mv, slot, NativeBuffer.Nio(step.buffer), step.nullable)
                }
            }

            is ParamStep.GlType -> {
                pushInt(mv, step.glTypeConstant)
            }

            is ParamStep.GlTypeUnsigned -> {
                val signedLbl = Label()
                val doneLbl = Label()
                mv.visitVarInsn(Opcodes.ILOAD, paramSlots[step.sourceIndex])
                mv.visitJumpInsn(Opcodes.IFEQ, signedLbl)
                pushInt(mv, step.unsignedConstant)
                mv.visitJumpInsn(Opcodes.GOTO, doneLbl)
                mv.visitLabel(signedLbl)
                pushInt(mv, step.signedConstant)
                mv.visitLabel(doneLbl)
            }

            is ParamStep.ExplicitCountAddress -> {
                mv.visitVarInsn(Opcodes.ILOAD, paramSlots[step.countSourceIndex])
                emitBufferAddress(mv, paramSlots[step.bufferSourceIndex], step.buffer, step.nullable)
            }

            is ParamStep.StackSingleElement -> {
                mv.visitVarInsn(Opcodes.ALOAD, stackSlot)
                mv.visitVarInsn(step.sourceType.getOpcode(Opcodes.ILOAD), paramSlots[step.sourceIndex])
                val (stackMethod, stackDesc) =
                    when (step.targetBuffer) {
                        NioBuffer.BYTE -> "bytes" to "(B)Ljava/nio/ByteBuffer;"
                        NioBuffer.SHORT -> "shorts" to "(S)Ljava/nio/ShortBuffer;"
                        NioBuffer.INT -> "ints" to "(I)Ljava/nio/IntBuffer;"
                        NioBuffer.LONG -> "longs" to "(J)Ljava/nio/LongBuffer;"
                        NioBuffer.FLOAT -> "floats" to "(F)Ljava/nio/FloatBuffer;"
                        NioBuffer.DOUBLE -> "doubles" to "(D)Ljava/nio/DoubleBuffer;"
                        NioBuffer.GENERIC, NioBuffer.CHAR -> error("Unsupported STACK_SINGLE_ELEMENT buffer: ${step.targetBuffer}")
                    }
                mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, MEMORY_STACK, stackMethod, stackDesc, false)
            }

            is ParamStep.TypedView -> {
                emitTypedView(mv, paramSlots[step.sourceIndex], step.targetBuffer, step.nullable)
            }

            is ParamStep.ByteView -> {
                emitByteView(mv, paramSlots[step.sourceIndex], step.sourceBuffer, step.nullable)
            }

            is ParamStep.Retype -> {
                emitRetype(mv, paramSlots[step.sourceIndex], step.sourceBuffer, step.targetBuffer, step.nullable)
            }
        }
    }

    private fun emitBufferAddress(
        mv: MethodVisitor,
        slot: Int,
        buffer: NativeBuffer,
        nullable: Boolean,
    ) {
        when (buffer) {
            NativeBuffer.PointerBuffer -> {
                mv.visitVarInsn(Opcodes.ALOAD, slot)
                val method = if (nullable) "addressSafe" else "address"
                mv.visitMethodInsn(
                    Opcodes.INVOKESTATIC,
                    POINTER_BUFFERS,
                    method,
                    "(${buffer.descriptor})J",
                    false,
                )
            }

            is NativeBuffer.Nio -> {
                if (buffer.buffer == NioBuffer.GENERIC) {
                    if (nullable) {
                        val nonNull = Label()
                        val done = Label()
                        mv.visitVarInsn(Opcodes.ALOAD, slot)
                        mv.visitInsn(Opcodes.DUP)
                        mv.visitJumpInsn(Opcodes.IFNONNULL, nonNull)
                        mv.visitInsn(Opcodes.POP)
                        mv.visitInsn(Opcodes.LCONST_0)
                        mv.visitJumpInsn(Opcodes.GOTO, done)
                        mv.visitLabel(nonNull)
                        mv.visitMethodInsn(Opcodes.INVOKESTATIC, MEMORY_UTIL, "memAddress", "(Ljava/nio/Buffer;)J", false)
                        mv.visitLabel(done)
                    } else {
                        mv.visitVarInsn(Opcodes.ALOAD, slot)
                        mv.visitMethodInsn(Opcodes.INVOKESTATIC, MEMORY_UTIL, "memAddress", "(Ljava/nio/Buffer;)J", false)
                    }
                } else {
                    // Typed NIO Buffer: LWJGL 3 MemoryUtil has exact typed overloads for both memAddress and memAddressSafe.
                    mv.visitVarInsn(Opcodes.ALOAD, slot)
                    val method = if (nullable) "memAddressSafe" else "memAddress"
                    mv.visitMethodInsn(Opcodes.INVOKESTATIC, MEMORY_UTIL, method, "(${buffer.descriptor})J", false)
                }
            }
        }
    }

    private fun emitByteSize(
        mv: MethodVisitor,
        slot: Int,
        elemWidth: Int,
        sizeTargetType: Type,
        nullable: Boolean,
    ) {
        val isNull = Label()
        val done = Label()
        if (nullable) {
            mv.visitVarInsn(Opcodes.ALOAD, slot)
            mv.visitJumpInsn(Opcodes.IFNULL, isNull)
        }
        mv.visitVarInsn(Opcodes.ALOAD, slot)
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/nio/Buffer", "remaining", "()I", false)
        if (sizeTargetType == Type.LONG_TYPE) {
            mv.visitInsn(Opcodes.I2L)
            if (elemWidth > 1) {
                pushLong(mv, elemWidth.toLong())
                mv.visitInsn(Opcodes.LMUL)
            }
        } else {
            if (elemWidth > 1) {
                pushInt(mv, elemWidth)
                mv.visitInsn(Opcodes.IMUL)
            }
        }
        if (nullable) {
            mv.visitJumpInsn(Opcodes.GOTO, done)
            mv.visitLabel(isNull)
            if (sizeTargetType == Type.LONG_TYPE) {
                mv.visitInsn(Opcodes.LCONST_0)
            } else {
                mv.visitInsn(Opcodes.ICONST_0)
            }
            mv.visitLabel(done)
        }
    }

    private fun emitTypedView(
        mv: MethodVisitor,
        slot: Int,
        targetBuffer: NioBuffer,
        nullable: Boolean,
    ) {
        val asMethod =
            targetBuffer.byteBufferViewMethod
                ?: error("Unsupported TYPED_VIEW target: $targetBuffer")
        val nonNull = Label()
        val done = Label()
        if (nullable) {
            mv.visitVarInsn(Opcodes.ALOAD, slot)
            mv.visitJumpInsn(Opcodes.IFNONNULL, nonNull)
            mv.visitInsn(Opcodes.ACONST_NULL)
            mv.visitJumpInsn(Opcodes.GOTO, done)
            mv.visitLabel(nonNull)
        }
        mv.visitVarInsn(Opcodes.ALOAD, slot)
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/nio/ByteBuffer", "slice", "()Ljava/nio/ByteBuffer;", false)
        mv.visitVarInsn(Opcodes.ALOAD, slot)
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/nio/ByteBuffer", "order", "()Ljava/nio/ByteOrder;", false)
        mv.visitMethodInsn(
            Opcodes.INVOKEVIRTUAL,
            "java/nio/ByteBuffer",
            "order",
            "(Ljava/nio/ByteOrder;)Ljava/nio/ByteBuffer;",
            false,
        )
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/nio/ByteBuffer", asMethod, "()${targetBuffer.descriptor}", false)
        if (nullable) {
            mv.visitLabel(done)
        }
    }

    private fun emitByteView(
        mv: MethodVisitor,
        slot: Int,
        sourceBuffer: NioBuffer,
        nullable: Boolean,
    ) {
        val nonNull = Label()
        val done = Label()
        if (nullable) {
            mv.visitVarInsn(Opcodes.ALOAD, slot)
            mv.visitJumpInsn(Opcodes.IFNONNULL, nonNull)
            mv.visitInsn(Opcodes.ACONST_NULL)
            mv.visitJumpInsn(Opcodes.GOTO, done)
            mv.visitLabel(nonNull)
        }
        mv.visitVarInsn(Opcodes.ALOAD, slot)
        mv.visitMethodInsn(
            Opcodes.INVOKESTATIC,
            MEMORY_UTIL,
            "memByteBuffer",
            "(${sourceBuffer.descriptor})Ljava/nio/ByteBuffer;",
            false,
        )
        if (nullable) {
            mv.visitLabel(done)
        }
    }

    private fun emitRetype(
        mv: MethodVisitor,
        slot: Int,
        sourceBuffer: NioBuffer,
        targetBuffer: NioBuffer,
        nullable: Boolean,
    ) {
        val memFactory =
            when (targetBuffer) {
                NioBuffer.BYTE -> "memByteBuffer"
                NioBuffer.SHORT -> "memShortBuffer"
                NioBuffer.INT -> "memIntBuffer"
                NioBuffer.LONG -> "memLongBuffer"
                NioBuffer.FLOAT -> "memFloatBuffer"
                NioBuffer.DOUBLE -> "memDoubleBuffer"
                NioBuffer.GENERIC, NioBuffer.CHAR -> error("Unsupported RETYPE target: $targetBuffer")
            }
        val nonNull = Label()
        val done = Label()
        if (nullable) {
            mv.visitVarInsn(Opcodes.ALOAD, slot)
            mv.visitJumpInsn(Opcodes.IFNONNULL, nonNull)
            mv.visitInsn(Opcodes.ACONST_NULL)
            mv.visitJumpInsn(Opcodes.GOTO, done)
            mv.visitLabel(nonNull)
        }
        mv.visitVarInsn(Opcodes.ALOAD, slot)
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, MEMORY_UTIL, "memAddress", "(${sourceBuffer.descriptor})J", false)
        mv.visitVarInsn(Opcodes.ALOAD, slot)
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/nio/Buffer", "remaining", "()I", false)
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, MEMORY_UTIL, memFactory, "(JI)${targetBuffer.descriptor}", false)
        if (nullable) {
            mv.visitLabel(done)
        }
    }

    private fun emitReturnConversion(
        mv: MethodVisitor,
        plan: CallPlan,
        sourceRet: Type,
        paramSlots: IntArray,
        nextLocal: Int,
    ): Int {
        when (val ret = plan.returnPlan) {
            ReturnPlan.Direct -> {
                return -1
            }

            ReturnPlan.CovariantCast -> {
                mv.visitTypeInsn(Opcodes.CHECKCAST, sourceRet.internalName)
                return -1
            }

            is ReturnPlan.WrapHandle -> {
                when (ret.handleKind) {
                    HandleKind.ALC_DEVICE -> {
                        mv.visitMethodInsn(
                            Opcodes.INVOKESTATIC,
                            HandleKind.ALC_DEVICE.internalName,
                            "wrap",
                            "(J)L${HandleKind.ALC_DEVICE.internalName};",
                            false,
                        )
                        return -1
                    }

                    HandleKind.ALC_CONTEXT -> {
                        mv.visitMethodInsn(
                            Opcodes.INVOKESTATIC,
                            HandleKind.ALC_CONTEXT.internalName,
                            "wrap",
                            "(J)L${HandleKind.ALC_CONTEXT.internalName};",
                            false,
                        )
                        return -1
                    }

                    HandleKind.POINTER_WRAPPER -> {
                        val handleLocal = nextLocal
                        val nonZero = Label()
                        val done = Label()
                        mv.visitVarInsn(Opcodes.LSTORE, handleLocal)
                        mv.visitVarInsn(Opcodes.LLOAD, handleLocal)
                        mv.visitInsn(Opcodes.LCONST_0)
                        mv.visitInsn(Opcodes.LCMP)
                        mv.visitJumpInsn(Opcodes.IFNE, nonZero)
                        mv.visitInsn(Opcodes.ACONST_NULL)
                        mv.visitJumpInsn(Opcodes.GOTO, done)
                        mv.visitLabel(nonZero)
                        mv.visitTypeInsn(Opcodes.NEW, sourceRet.internalName)
                        mv.visitInsn(Opcodes.DUP)
                        mv.visitVarInsn(Opcodes.LLOAD, handleLocal)
                        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, sourceRet.internalName, "<init>", "(J)V", false)
                        mv.visitLabel(done)
                        return handleLocal + 2
                    }
                }
            }

            is ReturnPlan.ByteBufferWithSize -> {
                mv.visitVarInsn(Opcodes.LLOAD, paramSlots[ret.resultSizeParamIndex])
                mv.visitMethodInsn(
                    Opcodes.INVOKESTATIC,
                    NATIVE_VIEWS,
                    "byteBufferSafe",
                    "(JJ)Ljava/nio/ByteBuffer;",
                    false,
                )
                return -1
            }
        }
    }

    fun pushInt(
        mv: MethodVisitor,
        value: Int,
    ) {
        when (value) {
            -1 -> mv.visitInsn(Opcodes.ICONST_M1)
            0 -> mv.visitInsn(Opcodes.ICONST_0)
            1 -> mv.visitInsn(Opcodes.ICONST_1)
            2 -> mv.visitInsn(Opcodes.ICONST_2)
            3 -> mv.visitInsn(Opcodes.ICONST_3)
            4 -> mv.visitInsn(Opcodes.ICONST_4)
            5 -> mv.visitInsn(Opcodes.ICONST_5)
            in Byte.MIN_VALUE..Byte.MAX_VALUE -> mv.visitIntInsn(Opcodes.BIPUSH, value)
            in Short.MIN_VALUE..Short.MAX_VALUE -> mv.visitIntInsn(Opcodes.SIPUSH, value)
            else -> mv.visitLdcInsn(value)
        }
    }

    fun pushLong(
        mv: MethodVisitor,
        value: Long,
    ) {
        when (value) {
            0L -> mv.visitInsn(Opcodes.LCONST_0)
            1L -> mv.visitInsn(Opcodes.LCONST_1)
            else -> mv.visitLdcInsn(value)
        }
    }
}
