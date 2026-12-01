package net.morphismmc.lwjglx.tooling.verify

import net.morphismmc.lwjglx.tooling.graph.ClassGraph
import net.morphismmc.lwjglx.tooling.graph.EffectiveGraphBuilder
import net.morphismmc.lwjglx.tooling.graph.LabeledBaseline
import net.morphismmc.lwjglx.tooling.plan.pipeline.TargetMetadataReader
import net.morphismmc.lwjglx.tooling.shim.RebindEngine
import net.morphismmc.lwjglx.tooling.support.ConversionEntry
import net.morphismmc.lwjglx.tooling.support.ConversionReport
import net.morphismmc.lwjglx.tooling.support.ConversionStatus
import net.morphismmc.lwjglx.tooling.support.ConversionStepRecord
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream

class Phase5VerifiersTest {
    @Test
    fun `AnnotationPolicyChecker enforces JSpecify isolation, NullMarked packages, and no lwjgl package-info`(
        @TempDir tempDir: Path,
    ) {
        val coreRoot = tempDir.resolve("core/src/main/java")
        val shimRoot = tempDir.resolve("shim/src/main/java")
        val corePkg = coreRoot.resolve("net/morphismmc/lwjglx")
        val lwjglPkg = shimRoot.resolve("org/lwjgl/opengl")
        Files.createDirectories(corePkg)
        Files.createDirectories(lwjglPkg)

        val pkgInfo = corePkg.resolve("package-info.java")
        val goodJava = corePkg.resolve("Good.java")
        Files.writeString(pkgInfo, "@NullMarked\npackage net.morphismmc.lwjglx;\nimport org.jspecify.annotations.NullMarked;\n")
        Files.writeString(goodJava, "package net.morphismmc.lwjglx;\npublic final class Good {}\n")

        val ok =
            AnnotationPolicyChecker.check(
                allJavaFiles = listOf(pkgInfo.toFile(), goodJava.toFile()),
                nullMarkedSourceRoots = listOf(coreRoot.toFile()),
                lwjglSourceRoots = listOf(shimRoot.toFile()),
                rootDir = tempDir.toFile(),
            )
        assertTrue(ok.violations.isEmpty(), "Expected clean policy check, got ${ok.violations}")

        val badJava = corePkg.resolve("Bad.java")
        val badPkgInfo = lwjglPkg.resolve("package-info.java")
        Files.writeString(
            badJava,
            "package net.morphismmc.lwjglx;\nimport org.jetbrains.annotations.*;\nimport org.jetbrains.annotations.Nullable;\nclass Bad {}\n",
        )
        Files.writeString(badPkgInfo, "package org.lwjgl.opengl;\n")
        Files.delete(pkgInfo)

        val failed =
            AnnotationPolicyChecker.check(
                allJavaFiles = listOf(goodJava.toFile(), badJava.toFile(), badPkgInfo.toFile()),
                nullMarkedSourceRoots = listOf(coreRoot.toFile()),
                lwjglSourceRoots = listOf(shimRoot.toFile()),
                rootDir = tempDir.toFile(),
            )
        assertTrue(failed.violations.any { "Forbidden JetBrains nullability" in it })
        assertTrue(failed.violations.any { "Forbidden wildcard import" in it })
        assertTrue(failed.violations.any { "Missing @NullMarked package-info.java" in it })
        assertTrue(failed.violations.any { "package-info.java is forbidden under org/lwjgl/**" in it })
    }

    @Test
    fun `ConversionVerifier validates ADDRESS and GL_TYPE against LWJGL 3 NativeType metadata`(
        @TempDir tempDir: Path,
    ) {
        val v3Dir = tempDir.resolve("v3")
        writeClass(
            v3Dir,
            "org/lwjgl/opengl/GLSample",
            classBytes("org/lwjgl/opengl/GLSample") { cw ->
                val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "nglDraw", "(IJ)V", null, null)
                mv.visitParameterAnnotation(0, TargetMetadataReader.NATIVE_TYPE_DESC, true).apply {
                    visit("value", "GLenum")
                    visitEnd()
                }
                mv.visitParameterAnnotation(1, TargetMetadataReader.NATIVE_TYPE_DESC, true).apply {
                    visit("value", "GLfloat const *")
                    visitEnd()
                }
                mv.visitCode()
                mv.visitInsn(Opcodes.RETURN)
                mv.visitMaxs(0, 3)
                mv.visitEnd()
            },
        )
        val g3 = ClassGraph.read(listOf(v3Dir))

        val goodReport =
            ConversionReport.of(
                listOf(
                    ConversionEntry(
                        sourceOwner = "org/lwjgl/opengl/GLSample",
                        sourceName = "glDraw",
                        sourceDesc = "(Ljava/nio/FloatBuffer;)V",
                        status = ConversionStatus.PLANNED,
                        targetOwner = "org/lwjgl/opengl/GLSample",
                        targetName = "nglDraw",
                        targetDesc = "(IJ)V",
                        returnConversion = "DIRECT",
                        paramSteps =
                            listOf(
                                ConversionStepRecord("GL_TYPE", emptyList(), listOf(0), false, 4, listOf("GLenum")),
                                ConversionStepRecord("ADDRESS", listOf(0), listOf(1), false, 4, listOf("GLfloat const *")),
                            ),
                    ),
                ),
            )
        assertTrue(ConversionVerifier.verify(goodReport, g3).errors.isEmpty())

        // Width mismatch: IntBuffer vs Short (actually ByteBuffer width 1 vs GLfloat* width 4)
        val badReport =
            ConversionReport.of(
                listOf(
                    ConversionEntry(
                        sourceOwner = "org/lwjgl/opengl/GLSample",
                        sourceName = "glDraw",
                        sourceDesc = "(Ljava/nio/ShortBuffer;)V",
                        status = ConversionStatus.PLANNED,
                        targetOwner = "org/lwjgl/opengl/GLSample",
                        targetName = "nglDraw",
                        targetDesc = "(IJ)V",
                        returnConversion = "DIRECT",
                        paramSteps =
                            listOf(
                                ConversionStepRecord("GL_TYPE", emptyList(), listOf(0), false, 2, listOf("GLenum")),
                                ConversionStepRecord("ADDRESS", listOf(0), listOf(1), false, 2, listOf("GLfloat const *")),
                            ),
                    ),
                ),
            )
        val badResult = ConversionVerifier.verify(badReport, g3)
        assertTrue(badResult.errors.any { "buffer width 2 != C element width 4" in it })
    }

    @Test
    fun `CoverageVerifier, StubVerifier, CapabilitiesVerifier, ProblemsReporter, and UsageScanner end-to-end`(
        @TempDir tempDir: Path,
    ) {
        val v2Dir = tempDir.resolve("v2")
        val v3Dir = tempDir.resolve("v3")
        val shimGenDir = tempDir.resolve("shim-gen")

        // LWJGL 2 & effective graph: 1 PASS class, 1 STUB class, 1 ContextCapabilities
        val passBytes =
            classBytes("org/lwjgl/opengl/GLGood") { cw ->
                val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "ok", "()V", null, null)
                mv.visitCode()
                mv.visitInsn(Opcodes.RETURN)
                mv.visitMaxs(0, 0)
                mv.visitEnd()
            }
        writeClass(v2Dir, "org/lwjgl/opengl/GLGood", passBytes)
        writeClass(v3Dir, "org/lwjgl/opengl/GLGood", passBytes)

        val stubBytes =
            classBytes("org/lwjgl/opengl/NVBadExt") { cw ->
                val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "glBad", "()V", null, null)
                mv.visitCode()
                mv.visitTypeInsn(Opcodes.NEW, "java/lang/UnsupportedOperationException")
                mv.visitInsn(Opcodes.DUP)
                mv.visitLdcInsn("LWJGLX stub: org.lwjgl.opengl.NVBadExt.glBad")
                mv.visitMethodInsn(
                    Opcodes.INVOKESPECIAL,
                    "java/lang/UnsupportedOperationException",
                    "<init>",
                    "(Ljava/lang/String;)V",
                    false,
                )
                mv.visitInsn(Opcodes.ATHROW)
                mv.visitMaxs(3, 0)
                mv.visitEnd()
            }
        writeClass(v2Dir, "org/lwjgl/opengl/NVBadExt", stubBytes)
        writeClass(shimGenDir, "org/lwjgl/opengl/NVBadExt", stubBytes)

        val capsBytes =
            classBytes(RebindEngine.CONTEXT_CAPABILITIES) { cw ->
                cw.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_FINAL, "GL_NV_bad_ext", "Z", null, null).visitEnd()
                val ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null)
                ctor.visitCode()
                ctor.visitVarInsn(Opcodes.ALOAD, 0)
                ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false)
                ctor.visitVarInsn(Opcodes.ALOAD, 0)
                ctor.visitInsn(Opcodes.ICONST_0)
                ctor.visitFieldInsn(Opcodes.PUTFIELD, RebindEngine.CONTEXT_CAPABILITIES, "GL_NV_bad_ext", "Z")
                ctor.visitInsn(Opcodes.RETURN)
                ctor.visitMaxs(2, 1)
                ctor.visitEnd()
            }
        writeClass(v2Dir, RebindEngine.CONTEXT_CAPABILITIES, capsBytes)
        writeClass(shimGenDir, RebindEngine.CONTEXT_CAPABILITIES, capsBytes)

        val lwjgl2 = ClassGraph.readMerged(listOf(LabeledBaseline("2.9.4", listOf(v2Dir))))
        val effective =
            EffectiveGraphBuilder.assemble(
                generatedShimsDir = shimGenDir,
                lwjgl3Entries = listOf(v3Dir),
            )

        // CoverageVerifier
        val cov =
            CoverageVerifier.verify(
                lwjgl2 = lwjgl2,
                effective = effective,
                knownGaps = emptySet(),
                reflectiveEntries = setOf("METHOD org/lwjgl/opengl/GLGood.ok()V"),
            )
        assertTrue(cov.passed, "Expected clean coverage, got ${cov.unexpectedGaps} / ${cov.reflectiveErrors}")

        val badRefl =
            CoverageVerifier.verify(
                lwjgl2 = lwjgl2,
                effective = effective,
                knownGaps = emptySet(),
                reflectiveEntries = setOf("METHOD org/lwjgl/opengl/NVBadExt.glBad()V"),
            )
        assertFalse(badRefl.passed)
        assertTrue(badRefl.reflectiveErrors.any { "throws-only stub" in it })

        // StubVerifier
        val stubs = StubVerifier.verify(effective, setOf("org/lwjgl/opengl/NVBadExt.glBad()V"))
        assertTrue(stubs.passed)
        assertEquals(setOf("org/lwjgl/opengl/NVBadExt.glBad()V"), stubs.actualStubs)

        // CapabilitiesVerifier
        val caps = CapabilitiesVerifier.verify(effective)
        assertTrue(caps.passed, "Expected honest capabilities, got ${caps.violations}")
        assertEquals(setOf("GL_NV_bad_ext"), caps.alwaysFalseFlags)

        // ProblemsReporter
        val diag = ProblemsReporter.analyze(effective, ConversionReport.of(emptyList()))
        assertEquals(setOf("org/lwjgl/opengl/NVBadExt"), diag.unvendorableClasses)
        assertEquals(setOf("GL_NV_bad_ext"), diag.alwaysFalseCapabilities)

        // UsageScanner (with @Mixin + SUPPORTED + STUB + GAP calls)
        val modJar = tempDir.resolve("sample-mod.jar")
        val modClass =
            classBytes("com/example/ModMixin") { cw ->
                cw.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false).apply {
                    visitArray("value").apply {
                        visit(null, Type.getObjectType("org/lwjgl/opengl/GLGood"))
                        visitEnd()
                    }
                    visitEnd()
                }
                val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "use", "()V", null, null)
                mv.visitCode()
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "org/lwjgl/opengl/GLGood", "ok", "()V", false)
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "org/lwjgl/opengl/NVBadExt", "glBad", "()V", false)
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "org/lwjgl/opengl/GLMissing", "nope", "()V", false)
                mv.visitInsn(Opcodes.RETURN)
                mv.visitMaxs(0, 0)
                mv.visitEnd()
            }
        JarOutputStream(Files.newOutputStream(modJar)).use { jos ->
            jos.putNextEntry(JarEntry("com/example/ModMixin.class"))
            jos.write(modClass)
            jos.closeEntry()
        }

        val usage = UsageScanner.scan(listOf(modJar.toFile()), effective)
        assertTrue(usage.records.any { it.kind == "MIXIN" && it.target == "org/lwjgl/opengl/GLGood" && it.status == UsageStatus.SUPPORTED })
        assertTrue(
            usage.records.any {
                it.kind == "METHOD" && it.target == "org/lwjgl/opengl/NVBadExt.glBad()V" &&
                    it.status == UsageStatus.STUB
            },
        )
        assertTrue(
            usage.records.any {
                it.kind == "METHOD" && it.target == "org/lwjgl/opengl/GLMissing.nope()V" &&
                    it.status == UsageStatus.GAP
            },
        )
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
