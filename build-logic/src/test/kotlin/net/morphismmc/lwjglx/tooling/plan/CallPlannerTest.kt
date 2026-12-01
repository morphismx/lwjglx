package net.morphismmc.lwjglx.tooling.plan

import net.morphismmc.lwjglx.tooling.generate.DelegatingMethodEmitter
import net.morphismmc.lwjglx.tooling.graph.ClassGraph
import net.morphismmc.lwjglx.tooling.graph.TypeResolver
import net.morphismmc.lwjglx.tooling.plan.pipeline.CType
import net.morphismmc.lwjglx.tooling.plan.pipeline.CandidateResolver
import net.morphismmc.lwjglx.tooling.plan.pipeline.ParamRules
import net.morphismmc.lwjglx.tooling.plan.pipeline.TargetMetadataReader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Label
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.util.CheckClassAdapter
import java.nio.file.Files
import java.nio.file.Path

class CallPlannerTest {
    @Test
    fun `CandidateResolver unfolds vendor tags, unsigned u stems, buffer types, and indexed suffixes`() {
        val fog = CandidateResolver.expandMethodNames("glFog", "(ILjava/nio/FloatBuffer;)V")
        assertTrue(fog.indexOf("glFogfv") in 1..3)

        val pixelMap = CandidateResolver.expandMethodNames("glPixelMapu", "(ILjava/nio/IntBuffer;)V")
        assertTrue(pixelMap.indexOf("glPixelMapuiv") < pixelMap.indexOf("glPixelMapiv"))

        val handleArb = CandidateResolver.expandMethodNames("glUniformHandleuARB", "(ILjava/nio/LongBuffer;)V")
        assertTrue("glUniformHandleui64vARB" in handleArb)

        val halfNv = CandidateResolver.expandMethodNames("glVertex2hNV", "(Ljava/nio/ShortBuffer;)V")
        assertTrue("glVertex2hvNV" in halfNv)

        val stripped =
            CandidateResolver.expandMethodNames("glMultiDrawArraysEXT", "(ILjava/nio/IntBuffer;Ljava/nio/IntBuffer;)V", stripVendor = true)
        assertTrue("glMultiDrawArrays" in stripped)
    }

    @Test
    fun `CType normalizes pointerDepth, scalars, kinds, elementBytes, and function pointers`() {
        val sizePtr = CType.parse("GLsizeiptr")
        assertTrue(sizePtr.isScalar)
        assertTrue(sizePtr.isByteSizeScalar)
        assertEquals(8, sizePtr.elementBytes)

        val voidPtr = CType.parse("void const *")
        assertTrue(voidPtr.isVoidPointer)
        assertEquals(CType.Kind.VOID, voidPtr.kind)
        assertEquals(null, voidPtr.elementBytes)
        assertTrue(voidPtr.isCompatibleBufferAddress(NioBuffer.GENERIC))
        assertTrue(voidPtr.isCompatibleBufferAddress(NioBuffer.FLOAT))
        assertTrue(voidPtr.isCompatibleAddress(NativeBuffer.PointerBuffer))

        val floatPtr = CType.parse("GLfloat const *")
        assertTrue(floatPtr.isPointer)
        assertEquals(1, floatPtr.pointerDepth)
        assertEquals(4, floatPtr.elementBytes)
        assertTrue(floatPtr.isCompatibleBufferAddress(NioBuffer.FLOAT))
        assertFalse(floatPtr.isCompatibleBufferAddress(NioBuffer.SHORT))

        val ptrPtr = CType.parse("GLchar const * const *")
        assertTrue(ptrPtr.isMultiPointer)
        assertEquals(2, ptrPtr.pointerDepth)
        assertEquals(1, ptrPtr.elementBytes)
        assertTrue(ptrPtr.isCompatibleAddress(NativeBuffer.PointerBuffer))
        assertFalse(ptrPtr.isCompatibleAddress(NativeBuffer.Nio(NioBuffer.BYTE)))

        val glEnum = CType.parse("GLenum")
        assertTrue(glEnum.isEnum)
        assertEquals(0, glEnum.pointerDepth)

        val keywordEnum = CType.parse("enum CustomMode")
        assertTrue(keywordEnum.isEnum)
        assertEquals("CustomMode", keywordEnum.baseType)

        val clBool = CType.parse("cl_bool")
        assertTrue(clBool.isBool)
        assertEquals(4, clBool.elementBytes)

        val boolPtr = CType.parse("bool *")
        assertEquals(1, boolPtr.elementBytes)
        assertTrue(boolPtr.isCompatibleBufferAddress(NioBuffer.BYTE))

        val fnPtr = CType.parse("void (*) (void *)")
        assertTrue(fnPtr.isFunctionPointer)
        assertEquals(CType.Kind.FUNCTION, fnPtr.kind)
        assertEquals(1, fnPtr.pointerDepth)
        assertEquals(null, fnPtr.elementBytes)
        assertFalse(fnPtr.isVoidPointer)
        assertFalse(fnPtr.isCompatibleBufferAddress(NioBuffer.GENERIC))
        assertFalse(fnPtr.isCompatibleBufferAddress(NioBuffer.BYTE))
        assertFalse(fnPtr.isCompatibleBufferAddress(NioBuffer.FLOAT))
        assertFalse(fnPtr.isCompatibleBufferAddress(NioBuffer.LONG))
        assertFalse(fnPtr.isCompatibleAddress(NativeBuffer.PointerBuffer))

        val namedFnPtr = CType.parse("void * (APIENTRY *callback)(GLenum, void *)")
        assertTrue(namedFnPtr.isFunctionPointer)
        assertEquals(1, namedFnPtr.pointerDepth)

        val fnPtrPtr = CType.parse("void (**)(int)")
        assertTrue(fnPtrPtr.isFunctionPointer)
        assertTrue(fnPtrPtr.isMultiPointer)
        assertEquals(2, fnPtrPtr.pointerDepth)
        assertTrue(fnPtrPtr.isCompatibleAddress(NativeBuffer.PointerBuffer))
        assertFalse(fnPtrPtr.isCompatibleAddress(NativeBuffer.Nio(NioBuffer.LONG)))

        val constFnPtrPtr = CType.parse("void (* const *)(void *)")
        assertTrue(constFnPtrPtr.isFunctionPointer)
        assertEquals(2, constFnPtrPtr.pointerDepth)

        val fnPtrArray = CType.parse("void (*callbacks[4])(int)")
        assertTrue(fnPtrArray.isFunctionPointer)
        assertEquals(2, fnPtrArray.pointerDepth)

        val ptrToArray = CType.parse("int (*)[4]")
        assertFalse(ptrToArray.isFunctionPointer)

        assertEquals(NioBuffer.GENERIC, NioBuffer.fromInternalName("java/nio/Buffer"))
        assertEquals(4, NioBuffer.fromInternalName("java/nio/FloatBuffer")?.elementWidth)
        assertEquals(null, NioBuffer.fromInternalName("java/lang/String"))
        assertEquals(NioBuffer.FLOAT, NioBuffer.fromScalarType(Type.FLOAT_TYPE))
        assertFalse(NioBuffer.isTyped("java/nio/Buffer"))
        assertTrue(NioBuffer.isTyped("java/nio/FloatBuffer"))
        assertTrue(NioBuffer.isAny("java/nio/Buffer"))
    }

    @Test
    fun `CallPlanner enforces guardrails, plans GL_TYPE and BYTE_SIZE_AND_ADDRESS, and emits verifiable V1_8 bytecode`(
        @TempDir tempDir: Path,
    ) {
        val v2Dir = tempDir.resolve("v2")
        val v3Dir = tempDir.resolve("v3")

        // Synthetic LWJGL 2 class with BufferChecks + methods testing GL_TYPE, glNormalPointer, BYTE_SIZE_AND_ADDRESS, guardrail rejections.
        writeClass(
            v2Dir,
            "org/lwjgl/opengl/TestGL",
            classBytes("org/lwjgl/opengl/TestGL") { cw ->
                emitSimpleMethod(cw, "glFog", "(ILjava/nio/FloatBuffer;)V")
                emitSimpleMethod(cw, "glNormalPointer", "(ILjava/nio/ByteBuffer;)V")
                emitSimpleMethod(cw, "glVertexPointer", "(IILjava/nio/ByteBuffer;)V")
                emitSimpleMethod(cw, "glBufferData", "(ILjava/nio/FloatBuffer;I)V")
                emitSimpleMethod(cw, "glBadCount", "(Ljava/nio/IntBuffer;)V")
                emitSimpleMethod(cw, "glDoublePtr", "(Ljava/nio/ByteBuffer;)V")
            },
        )

        // Synthetic LWJGL 3 target class with @NativeType + LVT.
        writeClass(
            v3Dir,
            "org/lwjgl/opengl/TestGL",
            classBytes("org/lwjgl/opengl/TestGL") { cw ->
                // 1. glFogfv (FloatBuffer) + forbidden heap float[] overload
                emitAnnotatedMethod(
                    cw,
                    "glFogfv",
                    "(ILjava/nio/FloatBuffer;)V",
                    listOf("pname" to "GLenum", "params" to "GLfloat const *"),
                )
                emitAnnotatedMethod(
                    cw,
                    "glFogfv",
                    "(I[F)V",
                    listOf("pname" to "GLenum", "params" to "GLfloat const *"),
                )
                // 2. glNormalPointer & glVertexPointer with GLenum type param
                emitAnnotatedMethod(
                    cw,
                    "glNormalPointer",
                    "(IILjava/nio/ByteBuffer;)V",
                    listOf("type" to "GLenum", "stride" to "GLsizei", "pointer" to "void const *"),
                )
                emitAnnotatedMethod(
                    cw,
                    "glVertexPointer",
                    "(IIILjava/nio/ByteBuffer;)V",
                    listOf("size" to "GLint", "type" to "GLenum", "stride" to "GLsizei", "pointer" to "void const *"),
                )
                // 3. nglBufferData(int, long size, long data, int usage)
                emitAnnotatedMethod(
                    cw,
                    "nglBufferData",
                    "(IJJI)V",
                    listOf("target" to "GLenum", "size" to "GLsizeiptr", "data" to "void const *", "usage" to "GLenum"),
                )
                // 4. nglBadCount(int count, long ptr) -> MUST be rejected by NON_BYTE_COUNT_NAMES guardrail!
                emitAnnotatedMethod(
                    cw,
                    "nglBadCount",
                    "(IJ)V",
                    listOf("count" to "GLsizei", "data" to "void const *"),
                )
                // 5. nglDoublePtr(long ptrToPtr) with pointerDepth=2 -> MUST reject plain ByteBuffer!
                emitAnnotatedMethod(
                    cw,
                    "nglDoublePtr",
                    "(J)V",
                    listOf("strings" to "GLchar const * const *"),
                )
            },
        )

        val g2 = ClassGraph.read(listOf(v2Dir))
        val g3 = ClassGraph.read(listOf(v3Dir))
        val resolver = TypeResolver(g2, g3)
        val planner = CallPlanner(g2, g3, resolver)

        // 1. glFog -> glFogfv (Buffer, NOT float[])
        val fogPlan =
            assertInstanceOf(
                PlanOutcome.Planned::class.java,
                planner.plan(MethodRef("org/lwjgl/opengl/TestGL", "glFog", "(ILjava/nio/FloatBuffer;)V", true)),
            ).plan
        assertEquals("glFogfv", fogPlan.target.name)
        assertEquals("(ILjava/nio/FloatBuffer;)V", fogPlan.target.desc)

        // 2. glNormalPointer -> GL_BYTE (0x1400) + KEEP_BUFFER_REF guard
        val normalPlan =
            assertInstanceOf(
                PlanOutcome.Planned::class.java,
                planner.plan(MethodRef("org/lwjgl/opengl/TestGL", "glNormalPointer", "(ILjava/nio/ByteBuffer;)V", true)),
            ).plan
        val normalGlType = normalPlan.paramSteps.filterIsInstance<ParamStep.GlType>().single()
        assertEquals(ParamRules.GL_BYTE, normalGlType.glTypeConstant)
        assertTrue(normalPlan.guards.any { it is CallGuard.KeepBufferRef })

        // 3. glVertexPointer -> GL_UNSIGNED_BYTE (0x1401)
        val vertexPlan =
            assertInstanceOf(
                PlanOutcome.Planned::class.java,
                planner.plan(MethodRef("org/lwjgl/opengl/TestGL", "glVertexPointer", "(IILjava/nio/ByteBuffer;)V", true)),
            ).plan
        val vertexGlType = vertexPlan.paramSteps.filterIsInstance<ParamStep.GlType>().single()
        assertEquals(ParamRules.GL_UNSIGNED_BYTE, vertexGlType.glTypeConstant)

        // 4. glBufferData -> BYTE_SIZE_AND_ADDRESS with elementWidth=4
        val bufPlan =
            assertInstanceOf(
                PlanOutcome.Planned::class.java,
                planner.plan(MethodRef("org/lwjgl/opengl/TestGL", "glBufferData", "(ILjava/nio/FloatBuffer;I)V", true)),
            ).plan
        assertEquals("nglBufferData", bufPlan.target.name)
        val byteSizeStep = bufPlan.paramSteps.filterIsInstance<ParamStep.ByteSizeAndAddress>().single()
        assertEquals(4, byteSizeStep.elementWidth)

        // 5. NON_BYTE_COUNT_NAMES (`count`) rejected
        val badCount = planner.plan(MethodRef("org/lwjgl/opengl/TestGL", "glBadCount", "(Ljava/nio/IntBuffer;)V", true))
        assertInstanceOf(PlanOutcome.Unplannable::class.java, badCount)

        // 6. pointerDepth >= 2 rejected for plain ByteBuffer
        val doublePtr = planner.plan(MethodRef("org/lwjgl/opengl/TestGL", "glDoublePtr", "(Ljava/nio/ByteBuffer;)V", true))
        assertInstanceOf(PlanOutcome.Unplannable::class.java, doublePtr)

        // 7. Emit all planned methods via DelegatingMethodEmitter + frameComputingWriter and verify with CheckClassAdapter.
        val out = ClassNode(Opcodes.ASM9)
        out.version = Opcodes.V1_8
        out.access = Opcodes.ACC_PUBLIC or Opcodes.ACC_FINAL
        out.name = "org/lwjgl/opengl/__LWJGLXGen_TestGL"
        out.superName = "java/lang/Object"
        for (p in listOf(fogPlan, normalPlan, vertexPlan, bufPlan)) {
            out.methods.add(DelegatingMethodEmitter.emit(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, p))
        }
        val cw = resolver.frameComputingWriter()
        out.accept(cw)
        val checked = ClassNode()
        ClassReader(cw.toByteArray()).accept(CheckClassAdapter(checked, false), 0)
        assertEquals(4, checked.methods.size)
        assertFalse(checked.methods.any { it.instructions.size() == 0 })
    }

    @Test
    fun `ConversionSpecificity enforces partial-order lattice axioms and prefix dominance`() {
        val bottom =
            ConversionSpecificity(
                insertedParams = 0,
                returnRank = ReturnRank.DIRECT,
                slots = listOf(SlotSpec(ParamRank.EXACT), SlotSpec(ParamRank.EXACT)),
            )
        assertTrue(bottom.isBottom)

        val widening =
            ConversionSpecificity(
                insertedParams = 0,
                returnRank = ReturnRank.DIRECT,
                slots = listOf(SlotSpec(ParamRank.EXACT), SlotSpec(ParamRank.SUBTYPE_WIDENING)),
            )
        assertFalse(widening.isBottom)
        assertEquals(PartialOrder.STRICTLY_BETTER, bottom.comparePartial(widening))
        assertEquals(PartialOrder.STRICTLY_WORSE, widening.comparePartial(bottom))

        val crossA =
            ConversionSpecificity(
                insertedParams = 0,
                returnRank = ReturnRank.DIRECT,
                slots = listOf(SlotSpec(ParamRank.EXACT), SlotSpec(ParamRank.RAW_ADDRESS)),
            )
        val crossB =
            ConversionSpecificity(
                insertedParams = 0,
                returnRank = ReturnRank.DIRECT,
                slots = listOf(SlotSpec(ParamRank.DIRECT_MAP), SlotSpec(ParamRank.BUFFER_VIEW, NioBuffer.SHORT)),
            )
        assertEquals(PartialOrder.INCOMPARABLE, crossA.comparePartial(crossB))

        val viewShort =
            ConversionSpecificity(
                insertedParams = 0,
                returnRank = ReturnRank.DIRECT,
                slots = listOf(SlotSpec(ParamRank.BUFFER_VIEW, NioBuffer.SHORT)),
            )
        val viewInt =
            ConversionSpecificity(
                insertedParams = 0,
                returnRank = ReturnRank.DIRECT,
                slots = listOf(SlotSpec(ParamRank.BUFFER_VIEW, NioBuffer.INT)),
            )
        assertEquals(PartialOrder.INCOMPARABLE, viewShort.comparePartial(viewInt))
        assertEquals(PartialOrder.EQUIVALENT, viewShort.comparePartial(viewShort.copy()))

        // Non-BYTE_BUFFER_WITH_SIZE return weakly dominating on the shared (m - 1) prefix strictly dominates BYTE_BUFFER_WITH_SIZE.
        val directRet =
            ConversionSpecificity(
                insertedParams = 0,
                returnRank = ReturnRank.DIRECT,
                slots = listOf(SlotSpec(ParamRank.EXACT), SlotSpec(ParamRank.EXACT)),
            )
        val byteBufWithSize =
            ConversionSpecificity(
                insertedParams = 0,
                returnRank = ReturnRank.BYTE_BUFFER_WITH_SIZE,
                slots = listOf(SlotSpec(ParamRank.EXACT)),
            )
        assertEquals(PartialOrder.STRICTLY_BETTER, directRet.comparePartial(byteBufWithSize))
        assertEquals(PartialOrder.STRICTLY_WORSE, byteBufWithSize.comparePartial(directRet))
    }

    @Test
    fun `CallPlanner enforces domain fixes, trailing byte size, lattice ambiguity, and provenance tie-breaking`(
        @TempDir tempDir: Path,
    ) {
        val v2Dir = tempDir.resolve("v2")
        val v3Dir = tempDir.resolve("v3")

        writeClass(
            v2Dir,
            "org/lwjgl/opengl/TestLattice",
            classBytes("org/lwjgl/opengl/TestLattice") { cw ->
                emitSimpleMethod(cw, "glBadOffset", "(Ljava/nio/FloatBuffer;)V")
                emitSimpleMethod(cw, "glProgramBinary", "(IILjava/nio/ByteBuffer;)V")
                emitSimpleMethod(cw, "glMultiBufType", "(Ljava/nio/IntBuffer;Ljava/nio/FloatBuffer;)V")
                emitSimpleMethod(cw, "glVertexAttribPointer", "(IIZILjava/nio/FloatBuffer;)V")
                emitSimpleMethod(cw, "glLabel", "(Ljava/lang/String;)V")
                emitSimpleMethod(cw, "glCross", "(ILjava/nio/ByteBuffer;)V")
                emitSimpleMethod(cw, "glTypedView", "(Ljava/nio/ByteBuffer;)V")
                emitSimpleMethod(cw, "glVoidBuf", "(Ljava/nio/ByteBuffer;)V")
                emitSimpleMethod(cw, "glSafePref", "(Ljava/nio/IntBuffer;)V")
                emitSimpleMethod(cw, "glBindTextures", "(IILjava/nio/IntBuffer;)V")
                emitSimpleMethod(cw, "glFallbackExact", "(I)V")
            },
        )

        writeClass(
            v3Dir,
            "org/lwjgl/opengl/TestLattice",
            classBytes("org/lwjgl/opengl/TestLattice") { cw ->
                // 1. `offset` in NON_BYTE_COUNT_NAMES must reject ByteSizeAndAddress even with GLintptr.
                emitAnnotatedMethod(
                    cw,
                    "nglBadOffset",
                    "(JJ)V",
                    listOf("offset" to "GLintptr", "data" to "void const *"),
                )
                // 2. Trailing `(addr, byteSize)` + n* length metadata inheritance from safe companion.
                emitAnnotatedMethod(
                    cw,
                    "glProgramBinary",
                    "(IILjava/nio/ByteBuffer;)V",
                    listOf("program" to "GLuint", "binaryFormat" to "GLenum", "binary" to "void const *"),
                )
                emitAnnotatedMethod(
                    cw,
                    "nglProgramBinary",
                    "(IIJI)V",
                    listOf("program" to "GLuint", "binaryFormat" to "GLenum", "binary" to null, "length" to null),
                )
                // 3. GL_TYPE uniqueness fuse: two distinct following typed buffers must NOT synthesize GLenum.
                emitAnnotatedMethod(
                    cw,
                    "glMultiBufType",
                    "(ILjava/nio/IntBuffer;Ljava/nio/FloatBuffer;)V",
                    listOf("type" to "GLenum", "counts" to "GLint const *", "values" to "GLfloat const *"),
                )
                // 4. Non-unsigned `boolean normalized` must not block GL_TYPE bilateral arity upper bound.
                emitAnnotatedMethod(
                    cw,
                    "glVertexAttribPointer",
                    "(IIIZILjava/nio/FloatBuffer;)V",
                    listOf(
                        "index" to "GLuint",
                        "size" to "GLint",
                        "type" to "GLenum",
                        "normalized" to "GLboolean",
                        "stride" to "GLsizei",
                        "pointer" to "void const *",
                    ),
                )
                // 5. Cross-parameter incomparable trade-off: (EXACT, RAW_ADDRESS) vs (DIRECT_MAP, BUFFER_VIEW) -> Ambiguous.
                emitAnnotatedMethod(
                    cw,
                    "nglCross",
                    "(IJ)V",
                    listOf("mode" to "GLint", "data" to "void const *"),
                )
                emitAnnotatedMethod(
                    cw,
                    "glCross",
                    "(FLjava/nio/ShortBuffer;)V",
                    listOf("mode" to "GLfloat", "data" to "GLshort const *"),
                )
                // 6. Distinct TYPED_VIEW targets (ShortBuffer vs IntBuffer) -> Ambiguous.
                emitAnnotatedMethod(
                    cw,
                    "glTypedView",
                    "(Ljava/nio/ShortBuffer;)V",
                    listOf("data" to "GLshort const *"),
                )
                emitAnnotatedMethod(
                    cw,
                    "glTypedView",
                    "(Ljava/nio/IntBuffer;)V",
                    listOf("data" to "GLint const *"),
                )
                // 7. Hot-path RAW_ADDRESS dominates BUFFER_VIEW on `void const *`.
                emitAnnotatedMethod(
                    cw,
                    "glVoidBuf",
                    "(Ljava/nio/IntBuffer;)V",
                    listOf("data" to "void const *"),
                )
                emitAnnotatedMethod(
                    cw,
                    "glVoidBuf",
                    "(Ljava/nio/FloatBuffer;)V",
                    listOf("data" to "void const *"),
                )
                emitAnnotatedMethod(
                    cw,
                    "nglVoidBuf",
                    "(J)V",
                    listOf("data" to "void const *"),
                )
                // 8. Provenance tie-breaking: two safe overloads + earlier-base-name `n*` with identical specificity -> safe `iv` wins.
                emitAnnotatedMethod(
                    cw,
                    "glSafePrefiv",
                    "(Ljava/nio/ByteBuffer;)V",
                    listOf("params" to "void const *"),
                )
                emitAnnotatedMethod(
                    cw,
                    "glSafePrefuiv",
                    "(Ljava/nio/ByteBuffer;)V",
                    listOf("params" to "void const *"),
                )
                emitAnnotatedMethod(
                    cw,
                    "nglSafePref",
                    "(Ljava/nio/ByteBuffer;)V",
                    listOf("params" to "void const *"),
                )
                // 9. ExplicitCountAddress on n*(int count, long addr) sets nullable=true.
                emitAnnotatedMethod(
                    cw,
                    "nglBindTextures",
                    "(IIJ)V",
                    listOf("first" to "GLuint", "count" to "GLsizei", "textures" to "GLuint const *"),
                )
                // 10. Primary class only has INT_TO_FLOAT; fallback class has EXACT -> fallback EXACT dominates.
                emitAnnotatedMethod(
                    cw,
                    "glFallbackExact",
                    "(F)V",
                    listOf("value" to "GLfloat"),
                )
            },
        )

        writeClass(
            v3Dir,
            "org/lwjgl/opengl/TestForwardTarget",
            classBytes("org/lwjgl/opengl/TestForwardTarget") { cw ->
                // Exact String vs CharSequence widening on a FORWARD target -> EXACT dominates SUBTYPE_WIDENING.
                emitAnnotatedMethod(
                    cw,
                    "glLabel",
                    "(Ljava/lang/String;)V",
                    listOf("label" to "GLchar const *"),
                )
                emitAnnotatedMethod(
                    cw,
                    "glLabel",
                    "(Ljava/lang/CharSequence;)V",
                    listOf("label" to "GLchar const *"),
                )
                emitAnnotatedMethod(
                    cw,
                    "glFallbackExact",
                    "(I)V",
                    listOf("value" to "GLint"),
                )
            },
        )

        val g2 = ClassGraph.read(listOf(v2Dir))
        val g3 = ClassGraph.read(listOf(v3Dir))
        val resolver = TypeResolver(g2, g3)
        val planner = CallPlanner(g2, g3, resolver)

        // 1. `offset` rejected by NON_BYTE_COUNT_NAMES
        assertInstanceOf(
            PlanOutcome.Unplannable::class.java,
            planner.plan(MethodRef("org/lwjgl/opengl/TestLattice", "glBadOffset", "(Ljava/nio/FloatBuffer;)V", true)),
        )

        // 2. Trailing `(addr, byteSize)` + inherited length metadata + bytecode verification
        val progBinPlan =
            assertInstanceOf(
                PlanOutcome.Planned::class.java,
                planner.plan(MethodRef("org/lwjgl/opengl/TestLattice", "glProgramBinary", "(IILjava/nio/ByteBuffer;)V", true)),
            ).plan
        assertEquals("nglProgramBinary", progBinPlan.target.name)
        val progBinStep = progBinPlan.paramSteps.filterIsInstance<ParamStep.ByteSizeAndAddress>().single()
        assertTrue(progBinStep.addressFirst)
        assertEquals(2, progBinStep.addressTargetIndex)
        assertEquals(3, progBinStep.sizeTargetIndex)
        assertEquals(listOf(2, 3), progBinStep.targetIndices)

        // Verify emitted V1_8 bytecode for trailing (addr, byteSize) passes CheckClassAdapter.
        val out = ClassNode(Opcodes.ASM9)
        out.version = Opcodes.V1_8
        out.access = Opcodes.ACC_PUBLIC or Opcodes.ACC_FINAL
        out.name = "org/lwjgl/opengl/__LWJGLXGen_TestLattice"
        out.superName = "java/lang/Object"
        out.methods.add(DelegatingMethodEmitter.emit(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, progBinPlan))
        val cw = resolver.frameComputingWriter()
        out.accept(cw)
        ClassReader(cw.toByteArray()).accept(CheckClassAdapter(ClassNode(), false), 0)

        // 3. GL_TYPE uniqueness fuse rejects ambiguous multi-buffer source
        assertInstanceOf(
            PlanOutcome.Unplannable::class.java,
            planner.plan(
                MethodRef("org/lwjgl/opengl/TestLattice", "glMultiBufType", "(Ljava/nio/IntBuffer;Ljava/nio/FloatBuffer;)V", true),
            ),
        )

        // 4. `boolean normalized` does not block GL_TYPE
        val attribPlan =
            assertInstanceOf(
                PlanOutcome.Planned::class.java,
                planner.plan(MethodRef("org/lwjgl/opengl/TestLattice", "glVertexAttribPointer", "(IIZILjava/nio/FloatBuffer;)V", true)),
            ).plan
        assertEquals(
            ParamRules.GL_FLOAT,
            attribPlan.paramSteps
                .filterIsInstance<ParamStep.GlType>()
                .single()
                .glTypeConstant,
        )

        // 5. EXACT String beats CharSequence widening
        val labelPlan =
            assertInstanceOf(
                PlanOutcome.Planned::class.java,
                planner.plan(
                    MethodRef("org/lwjgl/opengl/TestLattice", "glLabel", "(Ljava/lang/String;)V", true),
                    targetClass = "org/lwjgl/opengl/TestForwardTarget",
                ),
            ).plan
        assertEquals("(Ljava/lang/String;)V", labelPlan.target.desc)
        assertTrue(labelPlan.specificity.isBottom)

        // 6. Cross-parameter trade-off -> Ambiguous
        assertInstanceOf(
            PlanOutcome.Ambiguous::class.java,
            planner.plan(MethodRef("org/lwjgl/opengl/TestLattice", "glCross", "(ILjava/nio/ByteBuffer;)V", true)),
        )

        // 7. Distinct TYPED_VIEW targets -> Ambiguous
        assertInstanceOf(
            PlanOutcome.Ambiguous::class.java,
            planner.plan(MethodRef("org/lwjgl/opengl/TestLattice", "glTypedView", "(Ljava/nio/ByteBuffer;)V", true)),
        )

        // 8. Safe BUFFER_VIEW dominates RAW_ADDRESS when a single safe view overload exists (e.g. ByteBuffer -> ByteBuffer via BYTE_VIEW)
        //    while multiple distinct TYPED_VIEW targets (IntBuffer vs FloatBuffer) remain honestly Ambiguous.
        assertInstanceOf(
            PlanOutcome.Ambiguous::class.java,
            planner.plan(MethodRef("org/lwjgl/opengl/TestLattice", "glVoidBuf", "(Ljava/nio/ByteBuffer;)V", true)),
        )

        // 9. Provenance tie-break: safe `glSafePrefiv` beats both `glSafePrefuiv` and `nglSafePref`
        val safePrefPlan =
            assertInstanceOf(
                PlanOutcome.Planned::class.java,
                planner.plan(MethodRef("org/lwjgl/opengl/TestLattice", "glSafePref", "(Ljava/nio/IntBuffer;)V", true)),
            ).plan
        assertEquals("glSafePrefiv", safePrefPlan.target.name)

        // 10. ExplicitCountAddress matches n*(int count, long addr) with nullable=true
        val bindTexPlan =
            assertInstanceOf(
                PlanOutcome.Planned::class.java,
                planner.plan(MethodRef("org/lwjgl/opengl/TestLattice", "glBindTextures", "(IILjava/nio/IntBuffer;)V", true)),
            ).plan
        val explicitStep = bindTexPlan.paramSteps.filterIsInstance<ParamStep.ExplicitCountAddress>().single()
        assertTrue(explicitStep.nullable)

        // 11. Fallback EXACT dominates primary INT_TO_FLOAT
        val fallbackPlan =
            assertInstanceOf(
                PlanOutcome.Planned::class.java,
                planner.plan(
                    MethodRef("org/lwjgl/opengl/TestLattice", "glFallbackExact", "(I)V", true),
                    extraTargetClasses = listOf("org/lwjgl/opengl/TestForwardTarget"),
                ),
            ).plan
        assertEquals("org/lwjgl/opengl/TestForwardTarget", fallbackPlan.target.owner)
        assertTrue(fallbackPlan.specificity.isBottom)
    }

    private fun emitSimpleMethod(
        cw: ClassWriter,
        name: String,
        desc: String,
    ) {
        val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, name, desc, null, null)
        mv.visitCode()
        mv.visitInsn(Opcodes.RETURN)
        mv.visitMaxs(0, 0)
        mv.visitEnd()
    }

    private fun emitAnnotatedMethod(
        cw: ClassWriter,
        name: String,
        desc: String,
        params: List<Pair<String, String?>>,
    ) {
        val mv: MethodVisitor = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, name, desc, null, null)
        val argTypes = Type.getArgumentTypes(desc)
        for ((i, pair) in params.withIndex()) {
            val nativeType = pair.second ?: continue
            val av = mv.visitParameterAnnotation(i, TargetMetadataReader.NATIVE_TYPE_DESC, true)
            av.visit("value", nativeType)
            av.visitEnd()
        }
        mv.visitCode()
        val start = Label()
        val end = Label()
        mv.visitLabel(start)
        mv.visitInsn(Opcodes.RETURN)
        mv.visitLabel(end)
        var slot = 0
        for ((i, pair) in params.withIndex()) {
            mv.visitLocalVariable(pair.first, argTypes[i].descriptor, null, start, end, slot)
            slot += argTypes[i].size
        }
        mv.visitMaxs(0, 0)
        mv.visitEnd()
    }

    private fun classBytes(
        name: String,
        configure: (ClassWriter) -> Unit,
    ): ByteArray {
        val cw = ClassWriter(0)
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, name, null, "java/lang/Object", null)
        configure(cw)
        cw.visitEnd()
        return cw.toByteArray()
    }

    private fun writeClass(
        root: Path,
        internalName: String,
        bytes: ByteArray,
    ) {
        val target = root.resolve("$internalName.class")
        Files.createDirectories(target.parent)
        Files.write(target, bytes)
    }
}
