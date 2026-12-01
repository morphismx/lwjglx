package net.morphismmc.lwjglx.tooling.patch

import net.morphismmc.lwjglx.tooling.generate.ApiAnnotationSupport
import net.morphismmc.lwjglx.tooling.graph.ClassGraph
import net.morphismmc.lwjglx.tooling.plan.pipeline.TargetMetadataReader
import net.morphismmc.lwjglx.tooling.support.ConversionStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Label
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import org.objectweb.asm.tree.AnnotationNode
import org.objectweb.asm.tree.ClassNode
import java.nio.file.Files
import java.nio.file.Path

class PatchEngineTest {
    @Test
    fun `PatchIndex round-trips raw-patches index entries cleanly`() {
        val entries =
            listOf(
                PatchIndex.RawPatchEntry(
                    targetInternalName = "org/lwjgl/opengl/ARBVertexBufferObject",
                    restoredSuperName = "org/lwjgl/opengl/ARBBufferObject",
                    orderedPatchClasses =
                        listOf(
                            "org/lwjgl/opengl/ARBVertexBufferObjectPatch",
                            "org/lwjgl/opengl/__LWJGLXGen_ARBVertexBufferObject",
                        ),
                ),
                PatchIndex.RawPatchEntry(
                    targetInternalName = "org/lwjgl/opengl/GL11",
                    restoredSuperName = null,
                    orderedPatchClasses = listOf("org/lwjgl/opengl/__LWJGLXGen_GL11"),
                ),
            )
        val rendered = PatchIndex.renderRawIndex(entries)
        assertEquals(entries, PatchIndex.parseRawIndex(rendered))
    }

    @Test
    fun `PatchGenerator produces verifiable patch classes respecting manual overrides and PatchVerifier catches violations`(
        @TempDir tempDir: Path,
    ) {
        val v2Dir = tempDir.resolve("v2")
        val v3Dir = tempDir.resolve("v3")

        // LWJGL 2 class with removed constant, removed method (plannable), manual-covered method, and narrowed-visibility method.
        writeClass(
            v2Dir,
            "org/lwjgl/opengl/TestPatchGL",
            classBytes("org/lwjgl/opengl/TestPatchGL") { cw ->
                cw.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL, "GL_OLD_CONST", "I", null, 0x1234).visitEnd()
                emitEmptyMethod(cw, Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "glFog", "(ILjava/nio/FloatBuffer;)V")
                emitEmptyMethod(cw, Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "glManualOnly", "()V")
                emitEmptyMethod(cw, Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "glNarrowed", "()V")
            },
        )

        // LWJGL 3 target class: glFogfv present, glNarrowed narrowed to package-private.
        writeClass(
            v3Dir,
            "org/lwjgl/opengl/TestPatchGL",
            classBytes("org/lwjgl/opengl/TestPatchGL") { cw ->
                val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "glFogfv", "(ILjava/nio/FloatBuffer;)V", null, null)
                mv.visitParameterAnnotation(0, TargetMetadataReader.NATIVE_TYPE_DESC, true).apply {
                    visit("value", "GLenum")
                    visitEnd()
                }
                mv.visitParameterAnnotation(1, TargetMetadataReader.NATIVE_TYPE_DESC, true).apply {
                    visit("value", "GLfloat const *")
                    visitEnd()
                }
                mv.visitCode()
                val s = Label()
                val e = Label()
                mv.visitLabel(s)
                mv.visitInsn(Opcodes.RETURN)
                mv.visitLabel(e)
                mv.visitLocalVariable("pname", "I", null, s, e, 0)
                mv.visitLocalVariable("params", "Ljava/nio/FloatBuffer;", null, s, e, 1)
                mv.visitMaxs(0, 0)
                mv.visitEnd()

                // Package-private method with same signature as LWJGL 2 public `glNarrowed` -> triggers @Replace stub.
                emitEmptyMethod(cw, Opcodes.ACC_STATIC, "glNarrowed", "()V")
            },
        )

        // Manual @Patch class covering `glManualOnly`.
        val manualBytes =
            classBytes("org/lwjgl/opengl/TestPatchGLManual") { cw ->
                cw.visitAnnotation(PatchIndex.PATCH_ANN_DESC, false).apply {
                    visit("value", Type.getObjectType("org/lwjgl/opengl/TestPatchGL"))
                    visitEnd()
                }
                emitEmptyMethod(cw, Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "glManualOnly", "()V")
            }
        val manualNode = ClassNode(Opcodes.ASM9).also { ClassReader(manualBytes).accept(it, ClassReader.SKIP_CODE) }

        val g2 = ClassGraph.read(listOf(v2Dir))
        val g3 = ClassGraph.read(listOf(v3Dir))
        val result = PatchGenerator(g2, g3).generate(listOf(manualNode))

        assertEquals(1, result.stats.generatedClasses)
        assertEquals(1, result.stats.plannedMethods)
        assertEquals(1, result.stats.manualCoveredMethods)
        assertEquals(1, result.stats.stubbedMethods)
        assertEquals(1, result.stats.injectedFields)

        val entry = result.rawIndexEntries.single()
        assertEquals(
            listOf("org/lwjgl/opengl/TestPatchGLManual", "org/lwjgl/opengl/__LWJGLXGen_TestPatchGL"),
            entry.orderedPatchClasses,
        )
        assertEquals(
            ConversionStatus.MANUAL,
            result.conversionReport.entries
                .single { it.sourceName == "glManualOnly" }
                .status,
        )
        assertEquals(
            ConversionStatus.PLANNED,
            result.conversionReport.entries
                .single { it.sourceName == "glFog" }
                .status,
        )

        // Verify generated + manual patches pass PatchVerifier with zero errors.
        val allPatchBytes =
            linkedMapOf(
                "org/lwjgl/opengl/TestPatchGLManual" to manualBytes,
                "org/lwjgl/opengl/__LWJGLXGen_TestPatchGL" to result.generatedClasses.getValue("org/lwjgl/opengl/__LWJGLXGen_TestPatchGL"),
            )
        val ok = PatchVerifier.verify(result.rawIndexEntries, allPatchBytes, g3)
        assertTrue(ok.errors.isEmpty(), "Expected zero verification errors, got: ${ok.errors}")

        // Negative verification: wrong classfile version, non-constant field, hand-written @LWJGL2Api, orphan class, clash without @Replace.
        val badBytes =
            classBytes("org/lwjgl/opengl/BadPatch", version = Opcodes.V1_6) { cw ->
                cw.visitAnnotation(PatchIndex.PATCH_ANN_DESC, false).apply {
                    visit("value", Type.getObjectType("org/lwjgl/opengl/TestPatchGL"))
                    visitEnd()
                }
                cw.visitAnnotation(ApiAnnotationSupport.LWJGL2_API_DESC, false).visitEnd()
                cw.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "mutableField", "I", null, null).visitEnd()
                emitEmptyMethod(cw, Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "glFogfv", "(ILjava/nio/FloatBuffer;)V")
            }
        val orphanBytes = classBytes("org/lwjgl/opengl/OrphanPatch") { _ -> }
        val badEntries = listOf(PatchIndex.RawPatchEntry("org/lwjgl/opengl/TestPatchGL", null, listOf("org/lwjgl/opengl/BadPatch")))
        val failed =
            PatchVerifier.verify(
                badEntries,
                linkedMapOf("org/lwjgl/opengl/BadPatch" to badBytes, "org/lwjgl/opengl/OrphanPatch" to orphanBytes),
                g3,
            )
        assertFalse(failed.errors.isEmpty())
        assertTrue(failed.errors.any { "V1_8" in it })
        assertTrue(failed.errors.any { "@LWJGL2Api" in it })
        assertTrue(failed.errors.any { "non-constant field" in it })
        assertTrue(failed.errors.any { "clashes with LWJGL 3 target" in it })
        assertTrue(failed.errors.any { "Orphan patch class" in it })
    }

    private fun emitEmptyMethod(
        cw: ClassWriter,
        access: Int,
        name: String,
        desc: String,
    ) {
        val mv = cw.visitMethod(access, name, desc, null, null)
        mv.visitCode()
        mv.visitInsn(Opcodes.RETURN)
        mv.visitMaxs(0, 0)
        mv.visitEnd()
    }

    private fun classBytes(
        name: String,
        version: Int = Opcodes.V1_8,
        configure: (ClassWriter) -> Unit,
    ): ByteArray {
        val cw = ClassWriter(0)
        cw.visit(version, Opcodes.ACC_PUBLIC, name, null, "java/lang/Object", null)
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
