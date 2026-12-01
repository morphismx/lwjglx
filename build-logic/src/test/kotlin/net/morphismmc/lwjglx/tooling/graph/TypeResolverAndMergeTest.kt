package net.morphismmc.lwjglx.tooling.graph

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Label
import org.objectweb.asm.Opcodes
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.util.CheckClassAdapter
import java.nio.file.Files
import java.nio.file.Path

class TypeResolverAndMergeTest {
    @Test
    fun `merges primary and secondary baselines tracking origins, secondaryOnly, and lazy fullNode`(
        @TempDir tempDir: Path,
    ) {
        val primaryDir = tempDir.resolve("v294")
        val secondaryDir = tempDir.resolve("v291")

        // Shared class with shared member, primary-only member, and secondary-only member.
        writeClass(
            primaryDir,
            "org/lwjgl/opengl/SharedGL",
            classBytes("org/lwjgl/opengl/SharedGL") { cw ->
                cw.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL, "BOTH_CONST", "I", null, 1).visitEnd()
                cw.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL, "PRIMARY_CONST", "I", null, 2).visitEnd()
                val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "sharedOp", "(I)I", null, null)
                mv.visitCode()
                val start = Label()
                val end = Label()
                mv.visitLabel(start)
                mv.visitVarInsn(Opcodes.ILOAD, 0)
                mv.visitInsn(Opcodes.IRETURN)
                mv.visitLabel(end)
                mv.visitLocalVariable("xParam", "I", null, start, end, 0)
                mv.visitMaxs(1, 1)
                mv.visitEnd()
            },
        )
        writeClass(
            secondaryDir,
            "org/lwjgl/opengl/SharedGL",
            classBytes("org/lwjgl/opengl/SharedGL") { cw ->
                cw.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL, "BOTH_CONST", "I", null, 99).visitEnd()
                cw.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL, "LEGACY_CONST", "I", null, 3).visitEnd()
                val mv1 = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "sharedOp", "(I)I", null, null)
                mv1.visitCode()
                mv1.visitInsn(Opcodes.ICONST_0)
                mv1.visitInsn(Opcodes.IRETURN)
                mv1.visitMaxs(1, 1)
                mv1.visitEnd()
                val mv2 = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "legacyOnly", "()V", null, null)
                mv2.visitCode()
                mv2.visitInsn(Opcodes.RETURN)
                mv2.visitMaxs(0, 0)
                mv2.visitEnd()
            },
        )
        writeClass(
            secondaryDir,
            "org/lwjgl/opengl/LegacyOnlyClass",
            classBytes("org/lwjgl/opengl/LegacyOnlyClass"),
        )

        val merged =
            ClassGraph.readMerged(
                listOf(
                    LabeledBaseline("2.9.4-nightly-20150209", listOf(primaryDir)),
                    LabeledBaseline("2.9.1", listOf(secondaryDir)),
                ),
            )

        assertEquals(listOf("2.9.1", "2.9.4-nightly-20150209"), merged.originsOfClass("org/lwjgl/opengl/SharedGL"))
        assertEquals(listOf("2.9.1"), merged.originsOfClass("org/lwjgl/opengl/LegacyOnlyClass"))
        assertFalse(merged.isSecondaryOnly("org/lwjgl/opengl/SharedGL"))
        assertTrue(merged.isSecondaryOnly("org/lwjgl/opengl/LegacyOnlyClass"))

        // Primary wins on value conflict.
        val sharedFields =
            merged.nodes
                .getValue("org/lwjgl/opengl/SharedGL")
                .fields
                .associateBy { it.name }
        assertEquals(1, sharedFields.getValue("BOTH_CONST").value)
        assertEquals(listOf("2.9.1", "2.9.4-nightly-20150209"), merged.originsOfField("org/lwjgl/opengl/SharedGL", "BOTH_CONST", "I"))
        assertEquals(listOf("2.9.4-nightly-20150209"), merged.originsOfField("org/lwjgl/opengl/SharedGL", "PRIMARY_CONST", "I"))
        assertEquals(listOf("2.9.1"), merged.originsOfField("org/lwjgl/opengl/SharedGL", "LEGACY_CONST", "I"))
        assertTrue(merged.isSecondaryOnlyField("org/lwjgl/opengl/SharedGL", "LEGACY_CONST", "I"))
        assertFalse(merged.isSecondaryOnlyField("org/lwjgl/opengl/SharedGL", "BOTH_CONST", "I"))

        assertTrue(merged.isSecondaryOnlyMethod("org/lwjgl/opengl/SharedGL", "legacyOnly", "()V"))
        assertFalse(merged.isSecondaryOnlyMethod("org/lwjgl/opengl/SharedGL", "sharedOp", "(I)I"))

        // Lazy fullNode retains instructions and LocalVariableTable.
        val full = merged.fullNode("org/lwjgl/opengl/SharedGL")
        assertNotNull(full)
        val sharedOp = full!!.methods.single { it.name == "sharedOp" }
        assertTrue(sharedOp.instructions.size() > 0)
        assertEquals("xParam", sharedOp.localVariables.single().name)
    }

    @Test
    fun `TypeResolver resolves JDK and graph hierarchies via ASM and computes valid V1_8 frames`(
        @TempDir tempDir: Path,
    ) {
        val dir = tempDir.resolve("graph")
        writeClass(dir, "org/lwjgl/Base", classBytes("org/lwjgl/Base"))
        writeClass(dir, "org/lwjgl/SubA", classBytes("org/lwjgl/SubA", superName = "org/lwjgl/Base"))
        writeClass(dir, "org/lwjgl/SubB", classBytes("org/lwjgl/SubB", superName = "org/lwjgl/Base"))

        val graph = ClassGraph.read(listOf(dir))
        val resolver = TypeResolver(graph)

        assertEquals("java/nio/Buffer", resolver.commonSuperClass("java/nio/IntBuffer", "java/nio/FloatBuffer"))
        assertEquals("java/lang/Exception", resolver.commonSuperClass("java/lang/RuntimeException", "java/io/IOException"))
        assertEquals("org/lwjgl/Base", resolver.commonSuperClass("org/lwjgl/SubA", "org/lwjgl/SubB"))
        assertEquals("java/lang/Comparable", resolver.commonSuperClass("java/lang/Comparable", "java/lang/String"))
        assertEquals("java/lang/Object", resolver.commonSuperClass("java/lang/Comparable", "java/lang/Runnable"))

        // Emit a branching method returning Base from (SubA | SubB) using frameComputingWriter.
        val cw = resolver.frameComputingWriter()
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "org/lwjgl/GeneratedFrameTest", null, "java/lang/Object", null)
        val mv =
            cw.visitMethod(
                Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC,
                "pick",
                "(ZLorg/lwjgl/SubA;Lorg/lwjgl/SubB;)Lorg/lwjgl/Base;",
                null,
                null,
            )
        mv.visitCode()
        val useB = Label()
        val done = Label()
        mv.visitVarInsn(Opcodes.ILOAD, 0)
        mv.visitJumpInsn(Opcodes.IFEQ, useB)
        mv.visitVarInsn(Opcodes.ALOAD, 1)
        mv.visitJumpInsn(Opcodes.GOTO, done)
        mv.visitLabel(useB)
        mv.visitVarInsn(Opcodes.ALOAD, 2)
        mv.visitLabel(done)
        mv.visitInsn(Opcodes.ARETURN)
        mv.visitMaxs(0, 0)
        mv.visitEnd()
        cw.visitEnd()

        val bytes = cw.toByteArray()
        val checked = ClassNode()
        ClassReader(bytes).accept(CheckClassAdapter(checked, false), 0)
        assertEquals(Opcodes.V1_8, checked.version)
    }

    private fun classBytes(
        name: String,
        superName: String = "java/lang/Object",
        configure: (ClassWriter) -> Unit = {},
    ): ByteArray {
        val cw = ClassWriter(0)
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, name, null, superName, null)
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
