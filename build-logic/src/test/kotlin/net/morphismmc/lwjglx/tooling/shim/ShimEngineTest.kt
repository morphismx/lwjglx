package net.morphismmc.lwjglx.tooling.shim

import net.morphismmc.lwjglx.tooling.generate.ApiAnnotationSupport
import net.morphismmc.lwjglx.tooling.graph.ClassGraph
import net.morphismmc.lwjglx.tooling.graph.LabeledBaseline
import net.morphismmc.lwjglx.tooling.plan.pipeline.TargetMetadataReader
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
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.LdcInsnNode
import org.objectweb.asm.util.CheckClassAdapter
import java.nio.file.Files
import java.nio.file.Path

class ShimEngineTest {
    @Test
    fun `ShimGenerator handles MANUAL, FORWARD, VENDOR, REBIND, CAPABILITIES honesty, and STUB tiers`(
        @TempDir tempDir: Path,
    ) {
        val v2Dir = tempDir.resolve("v2")
        val v3Dir = tempDir.resolve("v3")

        // LWJGL 3: JNI + EXTEfx (FORWARD target for EFX10) + GLCapabilities
        writeClass(
            v3Dir,
            RebindEngine.JNI_CLASS,
            classBytes(RebindEngine.JNI_CLASS) { cw ->
                emitNativeMethod(cw, Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "callPV", "(IJ)V")
                emitNativeMethod(cw, Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "callIIV", "(IIJ)V")
            },
        )
        writeClass(
            v3Dir,
            "org/lwjgl/openal/EXTEfx",
            classBytes("org/lwjgl/openal/EXTEfx") { cw ->
                val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "alGenEffects", "(I)I", null, null)
                mv.visitParameterAnnotation(0, TargetMetadataReader.NATIVE_TYPE_DESC, true).apply {
                    visit("value", "ALsizei")
                    visitEnd()
                }
                mv.visitCode()
                val s = Label()
                val e = Label()
                mv.visitLabel(s)
                mv.visitInsn(Opcodes.ICONST_0)
                mv.visitInsn(Opcodes.IRETURN)
                mv.visitLabel(e)
                mv.visitLocalVariable("n", "I", null, s, e, 0)
                mv.visitMaxs(1, 1)
                mv.visitEnd()
            },
        )
        writeClass(
            v3Dir,
            "org/lwjgl/opengl/GLCapabilities",
            classBytes("org/lwjgl/opengl/GLCapabilities") { cw ->
                cw.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_FINAL, "GL_CORE_EXT", "Z", null, null).visitEnd()
            },
        )

        // LWJGL 2 classes covering all 6 tiers:
        // 1. MANUAL: org/lwjgl/opengl/ManualExt + nested ManualExt$Inner
        writeClass(v2Dir, "org/lwjgl/opengl/ManualExt", classBytes("org/lwjgl/opengl/ManualExt") { _ -> })
        writeClass(v2Dir, "org/lwjgl/opengl/ManualExt\$Inner", classBytes("org/lwjgl/opengl/ManualExt\$Inner") { _ -> })

        // 2. FORWARD: org/lwjgl/openal/EFX10 -> org/lwjgl/openal/EXTEfx
        writeClass(
            v2Dir,
            "org/lwjgl/openal/EFX10",
            classBytes("org/lwjgl/openal/EFX10") { cw ->
                cw.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL, "AL_EFFECT_REVERB", "I", null, 1).visitEnd()
                val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "alGenEffects", "(I)I", null, null)
                mv.visitCode()
                mv.visitInsn(Opcodes.ICONST_0)
                mv.visitInsn(Opcodes.IRETURN)
                mv.visitMaxs(1, 1)
                mv.visitEnd()
            },
        )

        // 3. VENDOR: pure Java self-contained removed class
        writeClass(
            v2Dir,
            "org/lwjgl/util/PureMath",
            classBytes("org/lwjgl/util/PureMath") { cw ->
                val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "zero", "()I", null, null)
                mv.visitCode()
                mv.visitInsn(Opcodes.ICONST_0)
                mv.visitInsn(Opcodes.IRETURN)
                mv.visitMaxs(1, 1)
                mv.visitEnd()
            },
        )

        // 4. REBIND: GL extension with DirectJni, widened B->I JNI, and LibFfi native methods reading ContextCapabilities ptr
        writeClass(
            v2Dir,
            "org/lwjgl/opengl/EXTGoodRebind",
            classBytes("org/lwjgl/opengl/EXTGoodRebind") { cw ->
                emitNativeMethod(cw, Opcodes.ACC_PRIVATE or Opcodes.ACC_STATIC, "nglDirect", "(IJ)V")
                emitNativeMethod(cw, Opcodes.ACC_PRIVATE or Opcodes.ACC_STATIC, "nglWidened", "(BIJ)V")
                emitNativeMethod(cw, Opcodes.ACC_PRIVATE or Opcodes.ACC_STATIC, "nglFfiFallback", "(FDJ)F")
                val wrapper =
                    cw.visitMethod(
                        Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC,
                        "glDirect",
                        "(Lorg/lwjgl/opengl/ContextCapabilities;I)V",
                        null,
                        null,
                    )
                wrapper.visitCode()
                wrapper.visitVarInsn(Opcodes.ILOAD, 1)
                wrapper.visitVarInsn(Opcodes.ALOAD, 0)
                wrapper.visitFieldInsn(Opcodes.GETFIELD, RebindEngine.CONTEXT_CAPABILITIES, "glDirectEXT", "J")
                wrapper.visitMethodInsn(Opcodes.INVOKESTATIC, "org/lwjgl/opengl/EXTGoodRebind", "nglDirect", "(IJ)V", false)
                wrapper.visitInsn(Opcodes.RETURN)
                wrapper.visitMaxs(3, 2)
                wrapper.visitEnd()
            },
        )

        // 6. STUB: GL extension with non-GL native method -> eliminated from REBIND and downgraded to STUB
        writeClass(
            v2Dir,
            "org/lwjgl/opengl/EXTBadStub",
            classBytes("org/lwjgl/opengl/EXTBadStub") { cw ->
                emitNativeMethod(cw, Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "nPlatformCall", "(I)V")
            },
        )

        // 5. ContextCapabilities with flags for CORE, REBIND, and STUB extensions
        writeClass(
            v2Dir,
            RebindEngine.CONTEXT_CAPABILITIES,
            classBytes(RebindEngine.CONTEXT_CAPABILITIES) { cw ->
                cw.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_FINAL, "GL_CORE_EXT", "Z", null, null).visitEnd()
                cw.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_FINAL, "GL_EXT_good_rebind", "Z", null, null).visitEnd()
                cw.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_FINAL, "GL_EXT_bad_stub", "Z", null, null).visitEnd()
                val initFn = cw.visitMethod(Opcodes.ACC_PRIVATE, "EXT_good_rebind_initNativeFunctionAddresses", "()Z", null, null)
                initFn.visitCode()
                initFn.visitVarInsn(Opcodes.ALOAD, 0)
                initFn.visitLdcInsn("glDirectEXT")
                initFn.visitInsn(Opcodes.POP)
                initFn.visitInsn(Opcodes.LCONST_0)
                initFn.visitFieldInsn(Opcodes.PUTFIELD, RebindEngine.CONTEXT_CAPABILITIES, "glDirectEXT", "J")
                initFn.visitInsn(Opcodes.ICONST_1)
                initFn.visitInsn(Opcodes.IRETURN)
                initFn.visitMaxs(3, 1)
                initFn.visitEnd()
            },
        )

        val g2 = ClassGraph.readMerged(listOf(LabeledBaseline("2.9.4", listOf(v2Dir))))
        val g3 = ClassGraph.read(listOf(v3Dir))
        val result = ShimGenerator(g2, g3).generate(setOf("org/lwjgl/opengl/ManualExt"))

        // Tier counts
        assertEquals(setOf("org/lwjgl/opengl/ManualExt", "org/lwjgl/opengl/ManualExt\$Inner"), result.manualClasses)
        assertEquals(1, result.stats.forwardCount)
        assertEquals(1, result.stats.vendorCount)
        assertEquals(1, result.stats.rebindCount)
        assertTrue(result.stats.capabilitiesEmitted)
        assertEquals(1, result.stats.stubCount)
        assertEquals(1, result.rebindStats.directJni)
        assertEquals(1, result.rebindStats.widenedJni)
        assertEquals(1, result.rebindStats.libffi)
        assertEquals(mapOf("(FDJ)F" to 0), result.ffiDescriptors)
        assertTrue("org/lwjgl/opengl/EXTBadStub" in result.eliminatedRebind)

        // Verify all emitted bytecode passes ASM CheckClassAdapter and carries @LWJGL2Api.
        for ((name, bytes) in result.generatedClasses) {
            val checked = ClassNode()
            ClassReader(bytes).accept(CheckClassAdapter(checked, false), 0)
            assertEquals(Opcodes.V1_8, checked.version, "Expected V1_8 for $name")
            assertTrue(
                ApiAnnotationSupport.hasLwjgl2ApiAnnotation(checked.visibleAnnotations, checked.invisibleAnnotations),
                "Expected @LWJGL2Api on $name",
            )
        }

        // Verify Capability Honesty on ContextCapabilities: STUB flag MUST NEVER appear as LDC driver query.
        val capsNode = ClassNode().also { ClassReader(result.generatedClasses.getValue(RebindEngine.CONTEXT_CAPABILITIES)).accept(it, 0) }
        val ctor = capsNode.methods.single { it.name == "<init>" && it.desc == "()V" }
        val ldcStrings =
            ctor.instructions
                .filterIsInstance<LdcInsnNode>()
                .mapNotNull { it.cst as? String }
                .toSet()
        assertFalse("GL_EXT_bad_stub" in ldcStrings, "STUB extension must never be queried from driver")
        assertTrue("GL_EXT_good_rebind" in ldcStrings, "Surviving REBIND extension should be queried via short-circuit")
        assertTrue("glDirectEXT" in ldcStrings, "Surviving REBIND pointer symbol should be resolved")
    }

    @Test
    fun `ShimFinalizer stamps valid manual shims and rejects API drift, missing constants, and hand-written LWJGL2Api`(
        @TempDir tempDir: Path,
    ) {
        val v2Dir = tempDir.resolve("v2")
        writeClass(
            v2Dir,
            "org/lwjgl/opengl/SampleShim",
            classBytes("org/lwjgl/opengl/SampleShim") { cw ->
                cw.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL, "FLAG", "I", null, 0x200).visitEnd()
                val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "ping", "()V", null, null)
                mv.visitCode()
                mv.visitInsn(Opcodes.RETURN)
                mv.visitMaxs(0, 0)
                mv.visitEnd()
            },
        )
        val g2 = ClassGraph.readMerged(listOf(LabeledBaseline("2.9.4", listOf(v2Dir))))

        // Valid manual shim
        val validBytes =
            classBytes("org/lwjgl/opengl/SampleShim") { cw ->
                cw.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL, "FLAG", "I", null, 0x200).visitEnd()
                val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "ping", "()V", null, null)
                mv.visitCode()
                mv.visitInsn(Opcodes.RETURN)
                mv.visitMaxs(0, 0)
                mv.visitEnd()
            }
        val ok = ShimFinalizer.finalizeShims(listOf(validBytes), g2)
        assertTrue(ok.errors.isEmpty())
        assertEquals(1, ok.publicCount)
        val stamped = ClassNode().also { ClassReader(ok.finalizedClasses.getValue("org/lwjgl/opengl/SampleShim")).accept(it, 0) }
        assertTrue(ApiAnnotationSupport.hasLwjgl2ApiAnnotation(stamped.visibleAnnotations, stamped.invisibleAnnotations))

        // Invalid manual shim: missing constant, extra method, hand-written @LWJGL2Api
        val invalidBytes =
            classBytes("org/lwjgl/opengl/SampleShim") { cw ->
                cw.visitAnnotation(ApiAnnotationSupport.LWJGL2_API_DESC, false).visitEnd()
                val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "leakedHelper", "()V", null, null)
                mv.visitCode()
                mv.visitInsn(Opcodes.RETURN)
                mv.visitMaxs(0, 0)
                mv.visitEnd()
            }
        val failed = ShimFinalizer.finalizeShims(listOf(invalidBytes), g2)
        assertTrue(failed.errors.any { "Hand-written @LWJGL2Api" in it })
        assertTrue(failed.errors.any { "missing LWJGL 2 constant FLAG:I" in it && "0x200" in it })
        assertTrue(failed.errors.any { "extra public/protected method" in it })

        // ShimScaffolder smoke check
        val skeleton = ShimScaffolder.renderSkeleton(g2.nodes.getValue("org/lwjgl/opengl/SampleShim"))
        assertTrue("public static final int FLAG = 0x200;" in skeleton)
        assertTrue("public static void ping()" in skeleton)
    }

    @Test
    fun `VendorClosure enforces pure JVMS linkage safety, JPMS exports, and MANUAL boundary blocking`(
        @TempDir tempDir: Path,
    ) {
        val v2Dir = tempDir.resolve("v2")
        val v3Dir = tempDir.resolve("v3")

        // Shared LWJGL 3 class missing an LWJGL 2 public method (restored by hand-written :patch).
        writeClass(v3Dir, "org/lwjgl/SharedPatched", classBytes("org/lwjgl/SharedPatched") { _ -> })
        writeClass(
            v2Dir,
            "org/lwjgl/SharedPatched",
            classBytes("org/lwjgl/SharedPatched") { cw ->
                val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "getPointerSize", "()I", null, null)
                mv.visitCode()
                mv.visitInsn(Opcodes.ICONST_4)
                mv.visitInsn(Opcodes.IRETURN)
                mv.visitMaxs(1, 0)
                mv.visitEnd()
            },
        )

        // 1. Native STUB class with both a public API and a package-private internal helper.
        writeClass(
            v2Dir,
            "org/lwjgl/opencl/CLStub",
            classBytes("org/lwjgl/opencl/CLStub") { cw ->
                cw.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL, "CL_ERR", "I", null, -1).visitEnd()
                emitNativeMethod(cw, Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "nPublicCall", "()I")
                emitNativeMethod(cw, Opcodes.ACC_STATIC, "getFunctionAddress", "(Ljava/lang/String;)J")
            },
        )

        // 2. Class calling only public STUB API + reading public constant/class literal -> link-safe -> VENDOR (with helper).
        writeClass(
            v2Dir,
            "org/lwjgl/opencl/PublicStubUser\$Helper",
            classBytes("org/lwjgl/opencl/PublicStubUser\$Helper", access = 0) { _ -> },
        )
        writeClass(
            v2Dir,
            "org/lwjgl/opencl/PublicStubUser",
            classBytes("org/lwjgl/opencl/PublicStubUser") { cw ->
                val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "inspect", "()Ljava/lang/Class;", null, null)
                mv.visitCode()
                mv.visitTypeInsn(Opcodes.NEW, "org/lwjgl/opencl/PublicStubUser\$Helper")
                mv.visitInsn(Opcodes.DUP)
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "org/lwjgl/opencl/PublicStubUser\$Helper", "<init>", "()V", false)
                mv.visitInsn(Opcodes.POP)
                mv.visitFieldInsn(Opcodes.GETSTATIC, "org/lwjgl/opencl/CLStub", "CL_ERR", "I")
                mv.visitInsn(Opcodes.POP)
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "org/lwjgl/opencl/CLStub", "nPublicCall", "()I", false)
                mv.visitInsn(Opcodes.POP)
                mv.visitLdcInsn(Type.getObjectType("org/lwjgl/opencl/CLStub"))
                mv.visitInsn(Opcodes.ARETURN)
                mv.visitMaxs(2, 0)
                mv.visitEnd()
            },
        )

        // 3. Class calling package-private method on STUB -> NoSuchMethodError at runtime -> MUST be STUB.
        writeClass(
            v2Dir,
            "org/lwjgl/opencl/PkgStubCaller",
            classBytes("org/lwjgl/opencl/PkgStubCaller") { cw ->
                val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "addr", "()J", null, null)
                mv.visitCode()
                mv.visitLdcInsn("clInit")
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "org/lwjgl/opencl/CLStub", "getFunctionAddress", "(Ljava/lang/String;)J", false)
                mv.visitInsn(Opcodes.LRETURN)
                mv.visitMaxs(2, 0)
                mv.visitEnd()
            },
        )

        // 4. MANUAL class blocking propagation into its package-private LWJGL 2 internals.
        writeClass(
            v2Dir,
            "org/lwjgl/opengl/ManualSigHelper",
            classBytes("org/lwjgl/opengl/ManualSigHelper", access = Opcodes.ACC_INTERFACE or Opcodes.ACC_ABSTRACT) { _ -> },
        )
        writeClass(
            v2Dir,
            "org/lwjgl/opengl/PublicManual",
            classBytes(
                name = "org/lwjgl/opengl/PublicManual",
                interfaces = arrayOf("org/lwjgl/opengl/ManualSigHelper"),
            ) { cw ->
                val pub = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "publicApi", "()I", null, null)
                pub.visitCode()
                pub.visitInsn(Opcodes.ICONST_1)
                pub.visitInsn(Opcodes.IRETURN)
                pub.visitMaxs(1, 0)
                pub.visitEnd()
                val pkg = cw.visitMethod(Opcodes.ACC_STATIC, "legacyInternal", "()V", null, null)
                pkg.visitCode()
                pkg.visitInsn(Opcodes.RETURN)
                pkg.visitMaxs(0, 0)
                pkg.visitEnd()
            },
        )
        writeClass(
            v2Dir,
            "org/lwjgl/opengl/ManualInternalCaller",
            classBytes("org/lwjgl/opengl/ManualInternalCaller") { cw ->
                val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "run", "()V", null, null)
                mv.visitCode()
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "org/lwjgl/opengl/PublicManual", "legacyInternal", "()V", false)
                mv.visitInsn(Opcodes.RETURN)
                mv.visitMaxs(0, 0)
                mv.visitEnd()
            },
        )
        writeClass(
            v2Dir,
            "org/lwjgl/opengl/ManualPublicCaller",
            classBytes("org/lwjgl/opengl/ManualPublicCaller") { cw ->
                val mv =
                    cw.visitMethod(
                        Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC,
                        "describe",
                        "(Lorg/lwjgl/opengl/PublicManual;)Ljava/lang/String;",
                        null,
                        null,
                    )
                mv.visitCode()
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "org/lwjgl/opengl/PublicManual", "publicApi", "()I", false)
                mv.visitInsn(Opcodes.POP)
                mv.visitVarInsn(Opcodes.ALOAD, 0)
                mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "org/lwjgl/opengl/PublicManual", "toString", "()Ljava/lang/String;", false)
                mv.visitInsn(Opcodes.ARETURN)
                mv.visitMaxs(1, 1)
                mv.visitEnd()
            },
        )

        // 5. Class calling a hand-written :patch method on SharedPatched -> MUST VENDOR.
        writeClass(
            v2Dir,
            "org/lwjgl/opencl/api/PatchedMemberUser",
            classBytes("org/lwjgl/opencl/api/PatchedMemberUser") { cw ->
                val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "size", "()I", null, null)
                mv.visitCode()
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "org/lwjgl/SharedPatched", "getPointerSize", "()I", false)
                mv.visitInsn(Opcodes.IRETURN)
                mv.visitMaxs(1, 0)
                mv.visitEnd()
            },
        )

        // 6. Optional third-party library -> VENDOR; non-exported JDK internal (JPMS) & Unsafe -> STUB.
        writeClass(
            v2Dir,
            "org/lwjgl/util/jinput/OptionalPlugin",
            classBytes(
                name = "org/lwjgl/util/jinput/OptionalPlugin",
                interfaces = arrayOf("net/java/games/util/plugins/Plugin"),
            ) { _ -> },
        )
        writeClass(
            v2Dir,
            "org/lwjgl/util/UnexportedJdkUser",
            classBytes("org/lwjgl/util/UnexportedJdkUser") { cw ->
                val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "read", "()Ljava/lang/Object;", null, null)
                mv.visitCode()
                mv.visitTypeInsn(Opcodes.NEW, "com/sun/media/sound/WaveFileReader")
                mv.visitInsn(Opcodes.DUP)
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "com/sun/media/sound/WaveFileReader", "<init>", "()V", false)
                mv.visitInsn(Opcodes.ARETURN)
                mv.visitMaxs(2, 0)
                mv.visitEnd()
            },
        )
        writeClass(
            v2Dir,
            "org/lwjgl/util/UnsafeUser",
            classBytes("org/lwjgl/util/UnsafeUser") { cw ->
                cw.visitField(Opcodes.ACC_PUBLIC, "u", "Lsun/misc/Unsafe;", null, null).visitEnd()
                val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "run", "()V", null, null)
                mv.visitCode()
                mv.visitInsn(Opcodes.RETURN)
                mv.visitMaxs(0, 0)
                mv.visitEnd()
            },
        )

        // 7. Mapped annotation -> VENDOR preserving AnnotationDefault.
        writeClass(
            v2Dir,
            "org/lwjgl/util/mapped/MappedAnno",
            classBytes(
                name = "org/lwjgl/util/mapped/MappedAnno",
                access = Opcodes.ACC_PUBLIC or Opcodes.ACC_INTERFACE or Opcodes.ACC_ABSTRACT or Opcodes.ACC_ANNOTATION,
                interfaces = arrayOf("java/lang/annotation/Annotation"),
            ) { cw ->
                val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_ABSTRACT, "align", "()I", null, null)
                mv.visitAnnotationDefault().apply {
                    visit(null, 4)
                    visitEnd()
                }
                mv.visitEnd()
            },
        )

        // 8. Orphan package-private internal class -> MUST be pruned (neither VENDOR nor STUB).
        writeClass(v2Dir, "org/lwjgl/opengl/OrphanDeadInternal", classBytes("org/lwjgl/opengl/OrphanDeadInternal", access = 0) { _ -> })

        val g2 = ClassGraph.readMerged(listOf(LabeledBaseline("2.9.4", listOf(v2Dir))))
        val g3 = ClassGraph.read(listOf(v3Dir))
        val result = ShimGenerator(g2, g3).generate(setOf("org/lwjgl/opengl/PublicManual"))

        fun isStub(name: String): Boolean {
            val bytes = result.generatedClasses[name] ?: return false
            return bytes.toString(Charsets.ISO_8859_1).contains("LWJGLX stub:")
        }

        // VENDOR classes
        assertTrue("org/lwjgl/opencl/PublicStubUser" in result.generatedClasses && !isStub("org/lwjgl/opencl/PublicStubUser"))
        assertTrue("org/lwjgl/opencl/PublicStubUser\$Helper" in result.generatedClasses)
        assertTrue("org/lwjgl/opengl/ManualPublicCaller" in result.generatedClasses && !isStub("org/lwjgl/opengl/ManualPublicCaller"))
        assertTrue("org/lwjgl/opencl/api/PatchedMemberUser" in result.generatedClasses && !isStub("org/lwjgl/opencl/api/PatchedMemberUser"))
        assertTrue("org/lwjgl/util/jinput/OptionalPlugin" in result.generatedClasses && !isStub("org/lwjgl/util/jinput/OptionalPlugin"))
        assertTrue("org/lwjgl/util/mapped/MappedAnno" in result.generatedClasses)
        val annoNode = ClassNode().also { ClassReader(result.generatedClasses.getValue("org/lwjgl/util/mapped/MappedAnno")).accept(it, 0) }
        assertEquals(4, annoNode.methods.single { it.name == "align" }.annotationDefault, "VENDOR must preserve AnnotationDefault")
        assertTrue("org/lwjgl/opengl/ManualSigHelper" in result.generatedClasses)

        // STUB classes
        assertTrue(isStub("org/lwjgl/opencl/CLStub"))
        assertTrue(isStub("org/lwjgl/opencl/PkgStubCaller"))
        assertTrue(isStub("org/lwjgl/opengl/ManualInternalCaller"))
        assertTrue(isStub("org/lwjgl/util/UnexportedJdkUser"))
        assertTrue(isStub("org/lwjgl/util/UnsafeUser"))

        assertEquals(7, result.stats.vendorCount)
        assertEquals(5, result.stats.stubCount)

        // Pruned orphan internal class
        assertFalse("org/lwjgl/opengl/OrphanDeadInternal" in result.generatedClasses)
    }

    private fun emitNativeMethod(
        cw: ClassWriter,
        access: Int,
        name: String,
        desc: String,
    ) {
        cw.visitMethod(access or Opcodes.ACC_NATIVE, name, desc, null, null).visitEnd()
    }

    private fun classBytes(
        name: String,
        access: Int = Opcodes.ACC_PUBLIC,
        interfaces: Array<String>? = null,
        configure: (ClassWriter) -> Unit,
    ): ByteArray {
        val cw = ClassWriter(0)
        cw.visit(Opcodes.V1_8, access, name, null, "java/lang/Object", interfaces)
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
