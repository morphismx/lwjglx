package net.morphismmc.lwjglx.tooling.plan

import org.objectweb.asm.Type

/**
 * JVM method identity tuple `(owner, name, desc, isStatic)`.
 */
data class MethodRef(
    val owner: String,
    val name: String,
    val desc: String,
    val isStatic: Boolean,
) {
    val argumentTypes: Array<Type> get() = Type.getArgumentTypes(desc)
    val returnType: Type get() = Type.getReturnType(desc)

    override fun toString(): String = "$owner.$name$desc"
}

/**
 * Known `java.nio.Buffer` types with element widths and JDK view metadata.
 */
enum class NioBuffer(
    val internalName: String,
    /** Byte width of each element (`0` for generic `java/nio/Buffer`). */
    val elementWidth: Int,
    /** Matching primitive ASM [Type] sort for numeric buffers (`null` for `GENERIC` and `CHAR`). */
    val scalarAsmSort: Int? = null,
    /** `ByteBuffer.as<T>Buffer()` method name (`null` for `GENERIC` and `BYTE`). */
    val byteBufferViewMethod: String? = null,
) {
    GENERIC("java/nio/Buffer", elementWidth = 0),
    BYTE("java/nio/ByteBuffer", elementWidth = 1, scalarAsmSort = Type.BYTE),
    SHORT("java/nio/ShortBuffer", elementWidth = 2, scalarAsmSort = Type.SHORT, byteBufferViewMethod = "asShortBuffer"),
    CHAR("java/nio/CharBuffer", elementWidth = 2, byteBufferViewMethod = "asCharBuffer"),
    INT("java/nio/IntBuffer", elementWidth = 4, scalarAsmSort = Type.INT, byteBufferViewMethod = "asIntBuffer"),
    FLOAT("java/nio/FloatBuffer", elementWidth = 4, scalarAsmSort = Type.FLOAT, byteBufferViewMethod = "asFloatBuffer"),
    LONG("java/nio/LongBuffer", elementWidth = 8, scalarAsmSort = Type.LONG, byteBufferViewMethod = "asLongBuffer"),
    DOUBLE("java/nio/DoubleBuffer", elementWidth = 8, scalarAsmSort = Type.DOUBLE, byteBufferViewMethod = "asDoubleBuffer"),
    ;

    val descriptor: String get() = "L$internalName;"
    val isTyped: Boolean get() = this != GENERIC
    val isNumeric: Boolean get() = scalarAsmSort != null

    companion object {
        private val BY_INTERNAL_NAME: Map<String, NioBuffer> = entries.associateBy { it.internalName }
        private val BY_SCALAR_SORT: Map<Int, NioBuffer> =
            entries.mapNotNull { buf -> buf.scalarAsmSort?.let { it to buf } }.toMap()

        fun fromInternalName(internalName: String): NioBuffer? = BY_INTERNAL_NAME[internalName]

        fun fromType(type: Type): NioBuffer? = if (type.sort == Type.OBJECT) BY_INTERNAL_NAME[type.internalName] else null

        fun fromScalarType(type: Type): NioBuffer? = BY_SCALAR_SORT[type.sort]

        fun isTyped(internalName: String): Boolean = BY_INTERNAL_NAME[internalName]?.isTyped == true

        fun isAny(internalName: String): Boolean = internalName in BY_INTERNAL_NAME
    }
}

/**
 * Buffer types capable of passing a native memory address to LWJGL 3.
 */
sealed interface NativeBuffer {
    val internalName: String
    val descriptor: String get() = "L$internalName;"
    val elementWidth: Int

    data class Nio(
        val buffer: NioBuffer,
    ) : NativeBuffer {
        override val internalName: String get() = buffer.internalName
        override val elementWidth: Int get() = buffer.elementWidth
    }

    data object PointerBuffer : NativeBuffer {
        override val internalName: String = "org/lwjgl/PointerBuffer"
        override val elementWidth: Int = 0
    }

    companion object {
        fun fromInternalName(internalName: String): NativeBuffer? =
            when {
                internalName == PointerBuffer.internalName -> PointerBuffer
                else -> NioBuffer.fromInternalName(internalName)?.let(::Nio)
            }

        fun fromType(type: Type): NativeBuffer? = if (type.sort == Type.OBJECT) fromInternalName(type.internalName) else null
    }
}

/**
 * LWJGL 2 native handle wrapper categories and their unwrap/wrap semantics against LWJGL 3 `long` handles.
 */
enum class HandleKind(
    val internalName: String,
) {
    /** `PointerWrapper` / `PointerWrapperAbstract` / `GLSync` via `getPointer()J`. */
    POINTER_WRAPPER("org/lwjgl/PointerWrapper"),

    /** `org/lwjgl/openal/ALCdevice` via package-private `device:J` / `wrap(J)`. */
    ALC_DEVICE("org/lwjgl/openal/ALCdevice"),

    /** `org/lwjgl/openal/ALCcontext` via package-private `context:J` / `wrap(J)`. */
    ALC_CONTEXT("org/lwjgl/openal/ALCcontext"),
}

/**
 * Specificity rank of a single source parameter conversion in the partial-order lattice
 * (smaller ordinal = more specific).
 */
enum class ParamRank {
    /** Identical JVM descriptor type (`DIRECT` exact match, or `EXPLICIT_COUNT_ADDRESS` count slot). */
    EXACT,

    /** Reference subtype widening (`DIRECT` `String -> CharSequence`). */
    SUBTYPE_WIDENING,

    /** Lossless/direct scalar or handle mapping (`UNWRAP_HANDLE`, `INT_TO_FLOAT`, `GL_TYPE_UNSIGNED`). */
    DIRECT_MAP,

    /** NIO buffer view (`BYTE_VIEW`, `TYPED_VIEW`). */
    BUFFER_VIEW,

    /** Equal-width NIO buffer reinterpretation (`RETYPE`). */
    SAME_WIDTH_RETYPE,

    /** Raw native memory address extraction (`ADDRESS`, `BYTE_SIZE_AND_ADDRESS`, `EXPLICIT_COUNT_ADDRESS` buffer slot). */
    RAW_ADDRESS,

    /** Single-element `MemoryStack` allocation (`STACK_SINGLE_ELEMENT`). */
    STACK_BOXED,
}

/**
 * Per-source-slot specificity in the conversion partial-order lattice.
 *
 * When two candidates share the same [rank] for a source parameter but carry distinct
 * [incomparableTag] values (e.g. `TYPED_VIEW` to `ShortBuffer` vs `IntBuffer`, or `RETYPE` to
 * distinct target buffer types), the two slots are mutually incomparable (`A_i || B_i`).
 */
data class SlotSpec(
    val rank: ParamRank,
    val incomparableTag: NioBuffer? = null,
)

/**
 * Specificity rank of a return value conversion (smaller ordinal = more specific).
 */
enum class ReturnRank {
    DIRECT,
    COVARIANT_CAST,
    WRAP_HANDLE,
    BYTE_BUFFER_WITH_SIZE,
}

/**
 * Result of comparing two [ConversionSpecificity] elements in the slot-wise partial-order lattice.
 */
enum class PartialOrder {
    STRICTLY_BETTER,
    STRICTLY_WORSE,
    EQUIVALENT,
    INCOMPARABLE,
}

/**
 * Non-bit-packed slot-wise specificity vector forming a partial-order lattice (inspired by JLS §15.12.2).
 *
 * Candidate `A` strictly dominates `B` (`A ≺ B`) iff `A.insertedParams <= B.insertedParams`,
 * `A.returnRank <= B.returnRank`, every shared source slot satisfies `A.slots[i] ≼ B.slots[i]`,
 * and at least one coordinate is strictly smaller.
 */
data class ConversionSpecificity(
    val insertedParams: Int,
    val returnRank: ReturnRank,
    val slots: List<SlotSpec>,
) {
    /** True iff this specificity is the unique global bottom element `⊥` of the lattice. */
    val isBottom: Boolean
        get() =
            insertedParams == 0 &&
                returnRank == ReturnRank.DIRECT &&
                slots.all { it.rank == ParamRank.EXACT }

    fun comparePartial(other: ConversionSpecificity): PartialOrder {
        val thisBetter = weaklyDominates(other)
        val otherBetter = other.weaklyDominates(this)
        return when {
            thisBetter && otherBetter -> PartialOrder.EQUIVALENT
            thisBetter -> PartialOrder.STRICTLY_BETTER
            otherBetter -> PartialOrder.STRICTLY_WORSE
            else -> PartialOrder.INCOMPARABLE
        }
    }

    fun strictlyDominates(other: ConversionSpecificity): Boolean = comparePartial(other) == PartialOrder.STRICTLY_BETTER

    fun isSemanticallyEquivalentTo(other: ConversionSpecificity): Boolean = comparePartial(other) == PartialOrder.EQUIVALENT

    private fun weaklyDominates(other: ConversionSpecificity): Boolean {
        if (insertedParams > other.insertedParams) return false
        if (returnRank > other.returnRank) return false
        val sharedSlots =
            when {
                slots.size == other.slots.size -> {
                    slots.size
                }

                // A non-BYTE_BUFFER_WITH_SIZE return has 1 extra trailing slot (the unconsumed `result_size` param)
                // and a strictly lower returnRank; compare over the shared `m - 1` prefix.
                slots.size == other.slots.size + 1 && other.returnRank == ReturnRank.BYTE_BUFFER_WITH_SIZE -> {
                    other.slots.size
                }

                else -> {
                    return false
                }
            }
        for (i in 0 until sharedSlots) {
            val a = slots[i]
            val b = other.slots[i]
            if (a.rank > b.rank) return false
            if (a.rank == b.rank && a.incomparableTag != b.incomparableTag) return false
        }
        return true
    }

    companion object {
        fun of(
            steps: List<ParamStep>,
            returnPlan: ReturnPlan,
        ): ConversionSpecificity {
            val slots = ArrayList<SlotSpec>()
            var inserted = 0
            for (step in steps) {
                slots.addAll(step.slotSpecs)
                inserted += step.insertedParamCount
            }
            return ConversionSpecificity(
                insertedParams = inserted,
                returnRank = returnPlan.rank,
                slots = slots,
            )
        }
    }
}

/**
 * Strongly typed parameter conversion step from 0..2 source parameters to 1..2 target parameters.
 */
sealed interface ParamStep {
    val kind: String
    val slotSpecs: List<SlotSpec>
    val insertedParamCount: Int get() = 0
    val sourceIndices: List<Int>
    val targetIndices: List<Int>
    val targetNativeTypes: List<String?>
    val nullable: Boolean get() = false
    val elementWidth: Int get() = 0

    /** Same JVM type or `String -> CharSequence`. */
    data class Direct(
        val sourceIndex: Int,
        val targetIndex: Int,
        val sourceType: Type,
        val targetType: Type,
        val targetNativeType: String? = null,
    ) : ParamStep {
        val isWidening: Boolean get() = sourceType != targetType
        override val kind: String = "DIRECT"
        override val slotSpecs: List<SlotSpec>
            get() = listOf(SlotSpec(if (isWidening) ParamRank.SUBTYPE_WIDENING else ParamRank.EXACT))
        override val sourceIndices: List<Int> get() = listOf(sourceIndex)
        override val targetIndices: List<Int> get() = listOf(targetIndex)
        override val targetNativeTypes: List<String?> get() = listOf(targetNativeType)
    }

    /** Unwrap `GLSync`/`ALCdevice`/`ALCcontext`/`PointerWrapper` to `long` (`null -> 0L`). */
    data class UnwrapHandle(
        val sourceIndex: Int,
        val targetIndex: Int,
        val sourceType: Type,
        val handleKind: HandleKind,
        val targetNativeType: String? = null,
    ) : ParamStep {
        override val kind: String = "UNWRAP_HANDLE"
        override val slotSpecs: List<SlotSpec> get() = listOf(SlotSpec(ParamRank.DIRECT_MAP))
        override val sourceIndices: List<Int> get() = listOf(sourceIndex)
        override val targetIndices: List<Int> get() = listOf(targetIndex)
        override val targetNativeTypes: List<String?> get() = listOf(targetNativeType)
    }

    /** Widen non-enum `int` to `float` (`I2F`). */
    data class IntToFloat(
        val sourceIndex: Int,
        val targetIndex: Int,
        val targetNativeType: String? = null,
    ) : ParamStep {
        override val kind: String = "INT_TO_FLOAT"
        override val slotSpecs: List<SlotSpec> get() = listOf(SlotSpec(ParamRank.DIRECT_MAP))
        override val sourceIndices: List<Int> get() = listOf(sourceIndex)
        override val targetIndices: List<Int> get() = listOf(targetIndex)
        override val targetNativeTypes: List<String?> get() = listOf(targetNativeType)
    }

    /** Extract native memory address (`MemoryUtil.memAddress[Safe]` / `PointerBuffers.address[Safe]`). */
    data class Address(
        val sourceIndex: Int,
        val targetIndex: Int,
        val buffer: NativeBuffer,
        override val nullable: Boolean,
        val targetNativeType: String? = null,
    ) : ParamStep {
        override val kind: String = "ADDRESS"
        override val slotSpecs: List<SlotSpec> get() = listOf(SlotSpec(ParamRank.RAW_ADDRESS))
        override val elementWidth: Int get() = buffer.elementWidth
        override val sourceIndices: List<Int> get() = listOf(sourceIndex)
        override val targetIndices: List<Int> get() = listOf(targetIndex)
        override val targetNativeTypes: List<String?> get() = listOf(targetNativeType)
    }

    /** Expand single typed [NioBuffer] into adjacent `(byteSize, address)` or `(address, byteSize)`. */
    data class ByteSizeAndAddress(
        val sourceIndex: Int,
        val sizeTargetIndex: Int,
        val addressTargetIndex: Int,
        val buffer: NioBuffer,
        val sizeTargetType: Type,
        override val nullable: Boolean,
        val sizeNativeType: String? = null,
        val addressNativeType: String? = null,
    ) : ParamStep {
        val addressFirst: Boolean get() = addressTargetIndex < sizeTargetIndex
        override val kind: String = "BYTE_SIZE_AND_ADDRESS"
        override val slotSpecs: List<SlotSpec> get() = listOf(SlotSpec(ParamRank.RAW_ADDRESS))
        override val insertedParamCount: Int get() = 1
        override val elementWidth: Int get() = buffer.elementWidth
        override val sourceIndices: List<Int> get() = listOf(sourceIndex)
        override val targetIndices: List<Int>
            get() = if (addressFirst) listOf(addressTargetIndex, sizeTargetIndex) else listOf(sizeTargetIndex, addressTargetIndex)
        override val targetNativeTypes: List<String?>
            get() = if (addressFirst) listOf(addressNativeType, sizeNativeType) else listOf(sizeNativeType, addressNativeType)
    }

    /** Synthesize `@NativeType("GLenum") int` type token from a following typed [NioBuffer]. */
    data class GlType(
        val targetIndex: Int,
        val glTypeConstant: Int,
        override val elementWidth: Int,
        val targetNativeType: String? = null,
    ) : ParamStep {
        override val kind: String = "GL_TYPE"
        override val slotSpecs: List<SlotSpec> get() = emptyList()
        override val insertedParamCount: Int get() = 1
        override val sourceIndices: List<Int> get() = emptyList()
        override val targetIndices: List<Int> get() = listOf(targetIndex)
        override val targetNativeTypes: List<String?> get() = listOf(targetNativeType)
    }

    /** Synthesize `@NativeType("GLenum") int` from `boolean unsigned` + a following typed [NioBuffer]. */
    data class GlTypeUnsigned(
        val sourceIndex: Int,
        val targetIndex: Int,
        val unsignedConstant: Int,
        val signedConstant: Int,
        override val elementWidth: Int,
        val targetNativeType: String? = null,
    ) : ParamStep {
        override val kind: String = "GL_TYPE_UNSIGNED"
        override val slotSpecs: List<SlotSpec> get() = listOf(SlotSpec(ParamRank.DIRECT_MAP))
        override val sourceIndices: List<Int> get() = listOf(sourceIndex)
        override val targetIndices: List<Int> get() = listOf(targetIndex)
        override val targetNativeTypes: List<String?> get() = listOf(targetNativeType)
    }

    /** Preserve explicit `int count`/`imageSize` alongside [NativeBuffer] address when forwarding to `n*`. */
    data class ExplicitCountAddress(
        val countSourceIndex: Int,
        val bufferSourceIndex: Int,
        val countTargetIndex: Int,
        val addressTargetIndex: Int,
        val buffer: NativeBuffer,
        override val nullable: Boolean,
        val countNativeType: String? = null,
        val addressNativeType: String? = null,
    ) : ParamStep {
        override val kind: String = "EXPLICIT_COUNT_ADDRESS"
        override val slotSpecs: List<SlotSpec>
            get() = listOf(SlotSpec(ParamRank.EXACT), SlotSpec(ParamRank.RAW_ADDRESS))
        override val elementWidth: Int get() = buffer.elementWidth
        override val sourceIndices: List<Int> get() = listOf(countSourceIndex, bufferSourceIndex)
        override val targetIndices: List<Int> get() = listOf(countTargetIndex, addressTargetIndex)
        override val targetNativeTypes: List<String?> get() = listOf(countNativeType, addressNativeType)
    }

    /** Allocate single-element stack buffer via `MemoryStack.stackPush()` for scalar parameter. */
    data class StackSingleElement(
        val sourceIndex: Int,
        val targetIndex: Int,
        val sourceType: Type,
        val targetBuffer: NioBuffer,
        val targetNativeType: String? = null,
    ) : ParamStep {
        override val kind: String = "STACK_SINGLE_ELEMENT"
        override val slotSpecs: List<SlotSpec> get() = listOf(SlotSpec(ParamRank.STACK_BOXED))
        override val sourceIndices: List<Int> get() = listOf(sourceIndex)
        override val targetIndices: List<Int> get() = listOf(targetIndex)
        override val targetNativeTypes: List<String?> get() = listOf(targetNativeType)
    }

    /** Slice `ByteBuffer` into typed NIO Buffer (`slice().order(order()).as<T>Buffer()`). */
    data class TypedView(
        val sourceIndex: Int,
        val targetIndex: Int,
        val targetBuffer: NioBuffer,
        override val nullable: Boolean,
        val targetNativeType: String? = null,
    ) : ParamStep {
        override val kind: String = "TYPED_VIEW"
        override val slotSpecs: List<SlotSpec>
            get() = listOf(SlotSpec(ParamRank.BUFFER_VIEW, incomparableTag = targetBuffer))
        override val elementWidth: Int get() = targetBuffer.elementWidth
        override val sourceIndices: List<Int> get() = listOf(sourceIndex)
        override val targetIndices: List<Int> get() = listOf(targetIndex)
        override val targetNativeTypes: List<String?> get() = listOf(targetNativeType)
    }

    /** View typed NIO Buffer as `ByteBuffer` (`MemoryUtil.memByteBuffer`). */
    data class ByteView(
        val sourceIndex: Int,
        val targetIndex: Int,
        val sourceBuffer: NioBuffer,
        override val nullable: Boolean,
        val targetNativeType: String? = null,
    ) : ParamStep {
        override val kind: String = "BYTE_VIEW"
        override val slotSpecs: List<SlotSpec> get() = listOf(SlotSpec(ParamRank.BUFFER_VIEW))
        override val elementWidth: Int get() = sourceBuffer.elementWidth
        override val sourceIndices: List<Int> get() = listOf(sourceIndex)
        override val targetIndices: List<Int> get() = listOf(targetIndex)
        override val targetNativeTypes: List<String?> get() = listOf(targetNativeType)
    }

    /** Reinterpret typed NIO Buffer as another equal-width typed Buffer (`MemoryUtil.mem<T>Buffer`). */
    data class Retype(
        val sourceIndex: Int,
        val targetIndex: Int,
        val sourceBuffer: NioBuffer,
        val targetBuffer: NioBuffer,
        override val nullable: Boolean,
        val targetNativeType: String? = null,
    ) : ParamStep {
        override val kind: String = "RETYPE"
        override val slotSpecs: List<SlotSpec>
            get() = listOf(SlotSpec(ParamRank.SAME_WIDTH_RETYPE, incomparableTag = targetBuffer))
        override val elementWidth: Int get() = targetBuffer.elementWidth
        override val sourceIndices: List<Int> get() = listOf(sourceIndex)
        override val targetIndices: List<Int> get() = listOf(targetIndex)
        override val targetNativeTypes: List<String?> get() = listOf(targetNativeType)
    }
}

/**
 * Strongly typed return value conversion strategy and associated specificity rank.
 */
sealed interface ReturnPlan {
    val kind: String
    val rank: ReturnRank

    /** Identical or directly compatible return type. */
    data object Direct : ReturnPlan {
        override val kind: String = "DIRECT"
        override val rank: ReturnRank = ReturnRank.DIRECT
    }

    /** Cast supertype return (e.g. `CustomBuffer`) back to subclass (e.g. `PointerBuffer`). */
    data object CovariantCast : ReturnPlan {
        override val kind: String = "COVARIANT_CAST"
        override val rank: ReturnRank = ReturnRank.COVARIANT_CAST
    }

    /** Wrap non-zero `long` handle into `GLSync`/`ALCdevice`/`ALCcontext` (`0L -> null`). */
    data class WrapHandle(
        val handleKind: HandleKind,
    ) : ReturnPlan {
        override val kind: String = "WRAP_HANDLE"
        override val rank: ReturnRank = ReturnRank.WRAP_HANDLE
    }

    /** Consume trailing `long result_size` source param and wrap returned `long` address via `NativeViews.byteBufferSafe`. */
    data class ByteBufferWithSize(
        val resultSizeParamIndex: Int,
    ) : ReturnPlan {
        override val kind: String = "BYTE_BUFFER_WITH_SIZE"
        override val rank: ReturnRank = ReturnRank.BYTE_BUFFER_WITH_SIZE
    }
}

/**
 * Zero-cost pre-call guard emitted before delegating to LWJGL 3.
 */
sealed interface CallGuard {
    /** Validate minimum remaining elements on [sourceParamIndex] via `BufferBounds.check[Safe]`. */
    data class BufferBounds(
        val sourceParamIndex: Int,
        val minCount: Int,
        val nullable: Boolean,
        val isPointerBuffer: Boolean = false,
    ) : CallGuard

    /** Keep client-side vertex array buffer alive in `GLClientArrays.keep(slot, buf)`. */
    data class KeepBufferRef(
        val sourceParamIndex: Int,
        val slot: Int,
    ) : CallGuard
}

/**
 * Complete deterministic delegation plan from a LWJGL 2 method to a LWJGL 3 target method.
 */
data class CallPlan(
    val source: MethodRef,
    val target: MethodRef,
    val targetIsInterface: Boolean,
    val paramSteps: List<ParamStep>,
    val returnPlan: ReturnPlan,
    val guards: List<CallGuard> = emptyList(),
    val specificity: ConversionSpecificity = ConversionSpecificity.of(paramSteps, returnPlan),
)

sealed interface PlanOutcome {
    data class Planned(
        val plan: CallPlan,
    ) : PlanOutcome

    data class Ambiguous(
        val candidates: List<CallPlan>,
    ) : PlanOutcome

    data class Unplannable(
        val reason: String,
    ) : PlanOutcome
}
