package net.morphismmc.lwjglx.tooling.support

import net.morphismmc.lwjglx.tooling.graph.EffectiveClassBucket
import net.morphismmc.lwjglx.tooling.graph.EffectiveGraphBuilder
import net.morphismmc.lwjglx.tooling.plan.CallGuard
import net.morphismmc.lwjglx.tooling.plan.CallPlan
import net.morphismmc.lwjglx.tooling.plan.MethodRef
import net.morphismmc.lwjglx.tooling.plan.ParamStep
import net.morphismmc.lwjglx.tooling.plan.ReturnPlan
import net.morphismmc.lwjglx.tooling.plan.pipeline.CandidateResolver
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import org.objectweb.asm.tree.FieldNode
import java.nio.file.Files
import java.nio.file.Path

class SupportAndCodecTest {
    @Test
    fun `JavaLiteralFormatter handles primitives, special floats, chars, and escaped strings`() {
        assertEquals("boolean" to "true", JavaLiteralFormatter.formatConstant("Z", 1))
        assertEquals("boolean" to "false", JavaLiteralFormatter.formatConstant("Z", 0))
        assertEquals("byte" to "(byte) 7", JavaLiteralFormatter.formatConstant("B", 7))
        assertEquals("char" to "'\\n'", JavaLiteralFormatter.formatConstant("C", '\n'.code))
        assertEquals("int" to "0x1406", JavaLiteralFormatter.formatConstant("I", 0x1406))
        assertEquals("int" to "42", JavaLiteralFormatter.formatConstant("I", 42))
        assertEquals("long" to "99L", JavaLiteralFormatter.formatConstant("J", 99L))
        assertEquals("float" to "Float.NaN", JavaLiteralFormatter.formatConstant("F", Float.NaN))
        assertEquals("float" to "Float.POSITIVE_INFINITY", JavaLiteralFormatter.formatConstant("F", Float.POSITIVE_INFINITY))
        assertEquals("double" to "Double.NEGATIVE_INFINITY", JavaLiteralFormatter.formatConstant("D", Double.NEGATIVE_INFINITY))
        assertEquals(
            "String" to "\"a\\\"b\\\\c\\n\"",
            JavaLiteralFormatter.formatConstant("Ljava/lang/String;", "a\"b\\c\n"),
        )
        assertNull(JavaLiteralFormatter.formatConstant("Ljava/lang/Object;", "x"))

        val field = FieldNode(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL, "GL_FLOAT", "I", null, 0x1406)
        assertEquals("public static final int GL_FLOAT = 0x1406;", JavaLiteralFormatter.formatPasteableConstantField(field))
    }

    @Test
    fun `PlannedConversionsCodec round-trips structured ConversionReport JSON losslessly`() {
        val plan =
            CallPlan(
                source = MethodRef("org/lwjgl/opengl/GL11", "glFog", "(ILjava/nio/FloatBuffer;)V", true),
                target = MethodRef("org/lwjgl/opengl/GL11", "glFogfv", "(ILjava/nio/FloatBuffer;)V", true),
                targetIsInterface = false,
                paramSteps =
                    listOf(
                        ParamStep.Direct(0, 0, Type.INT_TYPE, Type.INT_TYPE, "GLenum"),
                        ParamStep.Direct(
                            1,
                            1,
                            Type.getObjectType("java/nio/FloatBuffer"),
                            Type.getObjectType("java/nio/FloatBuffer"),
                            null,
                        ),
                    ),
                returnPlan = ReturnPlan.Direct,
                guards = listOf(CallGuard.BufferBounds(1, 4, nullable = false)),
            )

        val report =
            ConversionReport.of(
                listOf(
                    PlannedConversionsCodec.plannedEntry("org/lwjgl/opengl/GL11", "glFog", "(ILjava/nio/FloatBuffer;)V", plan),
                    ConversionEntry("org/lwjgl/opengl/GL11", "glManual", "()V", ConversionStatus.MANUAL),
                    ConversionEntry(
                        sourceOwner = "org/lwjgl/opengl/GL11",
                        sourceName = "glAmb",
                        sourceDesc = "(I)V",
                        status = ConversionStatus.AMBIGUOUS,
                        reason = "Tied: \"a\"\n\"b\"",
                    ),
                    ConversionEntry(
                        sourceOwner = "org/lwjgl/opengl/GL11",
                        sourceName = "glNone",
                        sourceDesc = "()V",
                        status = ConversionStatus.UNPLANNABLE,
                        reason = "No target",
                    ),
                ),
            )

        val encoded = PlannedConversionsCodec.encode(report)
        val decoded = PlannedConversionsCodec.decode(encoded)
        assertEquals(report, decoded)
    }

    @Test
    fun `LWJGLMigrationRegistry keeps FORWARD_TARGETS synchronized with CandidateResolver aliases`() {
        for ((src, target) in LWJGLMigrationRegistry.FORWARD_TARGETS) {
            assertEquals(listOf(target), CandidateResolver.CROSS_CLASS_ALIASES[src])
        }
        assertTrue(LWJGLMigrationRegistry.RESTORED_SUPER_MAP.size >= 5)
    }

    @Test
    fun `EffectiveGraphBuilder enforces PATCH over SHIM_MANUAL over SHIM_GENERATED over PASS precedence`(
        @TempDir tempDir: Path,
    ) {
        val mergedDir = tempDir.resolve("merged")
        val manualDir = tempDir.resolve("manual")
        val genDir = tempDir.resolve("gen")
        val lwjgl3Dir = tempDir.resolve("lwjgl3")

        writeStubClass(lwjgl3Dir, "org/lwjgl/opengl/GL11", "fromLwjgl3")
        writeStubClass(mergedDir, "org/lwjgl/opengl/GL11", "fromPatch")
        writeStubClass(lwjgl3Dir, "org/lwjgl/opengl/GL20", "passOnly")
        writeStubClass(genDir, "org/lwjgl/opengl/Display", "fromGenerated")
        writeStubClass(manualDir, "org/lwjgl/opengl/Display", "fromManual")
        writeStubClass(genDir, "org/lwjgl/opengl/ARBStub", "fromGeneratedOnly")

        val effective =
            EffectiveGraphBuilder.assemble(
                mergedPatchesDir = mergedDir,
                finalizedShimsDir = manualDir,
                generatedShimsDir = genDir,
                lwjgl3Entries = listOf(lwjgl3Dir),
            )

        assertEquals(EffectiveClassBucket.PATCH, effective.bucketOf("org/lwjgl/opengl/GL11"))
        assertEquals(EffectiveClassBucket.PASS, effective.bucketOf("org/lwjgl/opengl/GL20"))
        assertEquals(EffectiveClassBucket.SHIM_MANUAL, effective.bucketOf("org/lwjgl/opengl/Display"))
        assertEquals(EffectiveClassBucket.SHIM_GENERATED, effective.bucketOf("org/lwjgl/opengl/ARBStub"))
        assertNull(effective.bucketOf("org/lwjgl/opengl/Missing"))

        // Verify First-Entry-Wins shadowing kept the higher-precedence bytecode members.
        assertTrue(
            effective.graph.nodes
                .getValue("org/lwjgl/opengl/GL11")
                .methods
                .any { it.name == "fromPatch" },
        )
        assertTrue(
            effective.graph.nodes
                .getValue("org/lwjgl/opengl/Display")
                .methods
                .any { it.name == "fromManual" },
        )
    }

    private fun writeStubClass(
        root: Path,
        internalName: String,
        markerMethod: String,
    ) {
        val cw = ClassWriter(0)
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null)
        val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, markerMethod, "()V", null, null)
        mv.visitCode()
        mv.visitInsn(Opcodes.RETURN)
        mv.visitMaxs(0, 0)
        mv.visitEnd()
        cw.visitEnd()
        val file = root.resolve("$internalName.class")
        Files.createDirectories(file.parent)
        Files.write(file, cw.toByteArray())
    }
}
