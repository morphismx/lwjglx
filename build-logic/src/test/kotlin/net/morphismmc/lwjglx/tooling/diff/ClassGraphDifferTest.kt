package net.morphismmc.lwjglx.tooling.diff

import net.morphismmc.lwjglx.tooling.graph.ClassGraph
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import java.nio.file.Files
import java.nio.file.Path

class ClassGraphDifferTest {
    @Test
    fun `classifies pass patch shim and avoids false positives on pulled up members`(
        @TempDir tempDir: Path,
    ) {
        val v2Dir = tempDir.resolve("lwjgl2")
        val v3Dir = tempDir.resolve("lwjgl3")

        // 1. PASS: method pulled up into a new shared superclass in LWJGL 3 stays unchanged.
        writeClass(
            v2Dir,
            "org/lwjgl/PassClass",
            classBytes("org/lwjgl/PassClass") { cw ->
                cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "ping", "()V", null, null).visitEnd()
            },
        )
        writeClass(
            v3Dir,
            "org/lwjgl/NewBase",
            classBytes("org/lwjgl/NewBase") { cw ->
                cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "ping", "()V", null, null).visitEnd()
            },
        )
        writeClass(
            v3Dir,
            "org/lwjgl/PassClass",
            classBytes("org/lwjgl/PassClass", superName = "org/lwjgl/NewBase"),
        )

        // 2. SHIM: removed class in LWJGL 3.
        writeClass(
            v2Dir,
            "org/lwjgl/RemovedOnly",
            classBytes("org/lwjgl/RemovedOnly") { cw ->
                cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null).visitEnd()
                cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "gone", "()V", null, null).visitEnd()
            },
        )

        // 3. PATCH: removed supertype, ctor, method, sig change, modifier change, field changes.
        writeClass(
            v2Dir,
            "org/lwjgl/LegacyParent",
            classBytes("org/lwjgl/LegacyParent"),
        )
        writeClass(
            v2Dir,
            "org/lwjgl/ChangedApi",
            classBytes("org/lwjgl/ChangedApi", superName = "org/lwjgl/LegacyParent") { cw ->
                cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(I)V", null, null).visitEnd()
                cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "dropped", "()V", null, null).visitEnd()
                cw
                    .visitMethod(
                        Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC,
                        "glFog",
                        "(ILjava/nio/FloatBuffer;)V",
                        null,
                        null,
                    ).visitEnd()
                cw.visitMethod(Opcodes.ACC_PUBLIC, "narrowed", "()V", null, null).visitEnd()
                cw.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL, "OLD_CONST", "I", null, 1).visitEnd()
                cw.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL, "RETYPED", "I", null, 2).visitEnd()
                cw
                    .visitField(
                        Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL,
                        "CHANGED_VAL",
                        "I",
                        null,
                        0x10,
                    ).visitEnd()
            },
        )
        writeClass(
            v3Dir,
            "org/lwjgl/ChangedApi",
            classBytes("org/lwjgl/ChangedApi") { cw ->
                cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null).visitEnd()
                cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "glFog", "(IF)V", null, null).visitEnd()
                cw.visitMethod(Opcodes.ACC_PROTECTED, "narrowed", "()V", null, null).visitEnd()
                cw.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL, "RETYPED", "B", null, 2).visitEnd()
                cw
                    .visitField(
                        Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL,
                        "CHANGED_VAL",
                        "I",
                        null,
                        0x20,
                    ).visitEnd()
            },
        )

        // 4. Added class in another package.
        writeClass(
            v3Dir,
            "org/lwjgl/system/BrandNew",
            classBytes("org/lwjgl/system/BrandNew"),
        )

        val report =
            ClassGraphDiffer.diff(
                baseline = ClassGraph.read(listOf(v2Dir)),
                target = ClassGraph.read(listOf(v3Dir)),
                packagePrefix = "org.lwjgl",
            )

        assertEquals("org/lwjgl/", report.packagePrefix)
        assertEquals(4, report.summary.lwjgl2ClassCount)
        assertEquals(4, report.summary.lwjgl3ClassCount)
        assertEquals(2, report.summary.removedClassCount)
        assertEquals(1, report.summary.changedClassCount)
        assertEquals(1, report.summary.unchangedClassCount)
        assertEquals(2, report.summary.addedClassCount)

        assertEquals(listOf("org/lwjgl/PassClass"), report.unchangedClasses)
        assertEquals(listOf("org/lwjgl/LegacyParent", "org/lwjgl/RemovedOnly"), report.removedClasses.map { it.name })

        val changed = report.changedClasses.single()
        assertEquals("org/lwjgl/ChangedApi", changed.name)
        assertEquals(listOf("org/lwjgl/LegacyParent"), changed.removedSupertypes)
        assertEquals(1, changed.removedConstructors.size)
        assertEquals(1, changed.removedMethods.size)
        assertEquals(1, changed.signatureChangedMethods.size)
        assertEquals(1, changed.modifierChangedMethods.size)
        assertEquals(listOf("public -> protected"), changed.modifierChangedMethods.single().changes)
        assertEquals(1, changed.removedFields.size)
        assertEquals(1, changed.typeChangedFields.size)
        assertEquals(1, changed.changedFields.size)
        assertEquals(mapOf("org.lwjgl" to 1, "org.lwjgl.system" to 1), report.addedClassesByPackage)

        val markdown = ApiDiffReportRenderers.renderMarkdown(report)
        assertTrue(markdown.contains("# LWJGL 2 -> LWJGL 3 API Diff Report"))
        assertTrue(markdown.contains("| Removed classes | 2 |"))
        assertTrue(markdown.contains("`org.lwjgl.ChangedApi`"))
        assertTrue(markdown.contains("constant: 16 (0x10) -> 32 (0x20)"))

        val json = ApiDiffReportRenderers.renderJson(report)
        assertEquals(json, ApiDiffReportRenderers.renderJson(report))
        assertTrue(json.contains("\"packagePrefix\": \"org/lwjgl/\""))
        assertTrue(json.contains("\"changedClassCount\": 1"))
        assertTrue(json.contains("\"unchangedClassCount\": 1"))
    }

    private fun classBytes(
        name: String,
        access: Int = Opcodes.ACC_PUBLIC,
        superName: String = "java/lang/Object",
        configure: (ClassWriter) -> Unit = {},
    ): ByteArray {
        val cw = ClassWriter(0)
        cw.visit(Opcodes.V1_8, access, name, null, superName, null)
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
