package net.morphismmc.lwjglx.patchtool.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import net.morphismmc.lwjglx.patchtool.ClassPatcher;
import net.morphismmc.lwjglx.patchtool.PatchManifest;
import net.morphismmc.lwjglx.patchtool.StampCodec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;

class PatchToolCliTest {

    private static final String TARGET = "org/lwjgl/test/SampleTarget";
    private static final String PATCH = "org/lwjgl/test/SampleTargetPatch";

    @Test
    void picocliBakeMergePatchJarsAndVerifyCtorsRoundTrip(@TempDir Path tempDir) throws Exception {
        Path patchClassFile = tempDir.resolve("patches dir/SampleTargetPatch.class");
        Files.createDirectories(patchClassFile.getParent());
        Files.write(patchClassFile, samplePatchBytes(true));

        // 0. Standard Picocli --help succeeds with exit code 0; invalid args return 2.
        assertEquals(0, PatchToolCli.execute("--help"));
        assertEquals(2, PatchToolCli.execute("unknown-subcommand"));

        // 1. verify-ctors via Picocli @argfile (including a path with spaces).
        Path verifyArgs = tempDir.resolve("verify.args");
        Files.writeString(
                verifyArgs,
                "--patch \"" + patchClassFile.toAbsolutePath().toString().replace('\\', '/') + "\"\n",
                StandardCharsets.UTF_8);
        assertEquals(0, PatchToolCli.execute("verify-ctors", "@" + verifyArgs.toAbsolutePath()));

        // 2. bake via Picocli options writes baked .class + patch.index + @LWJGL2Api provenance.
        Path bakedDir = tempDir.resolve("baked");
        Path bakeSpec = tempDir.resolve("bake.spec");
        Files.writeString(
                bakeSpec,
                "TARGET\t"
                        + TARGET
                        + "\t\n"
                        + "PATCH\t"
                        + patchClassFile.toAbsolutePath()
                        + "\n"
                        + "VERSION\textra()I\t2.9.1,2.9.4-nightly-20150209\n"
                        + "END\n",
                StandardCharsets.UTF_8);
        assertEquals(
                0,
                PatchToolCli.execute(
                        "bake",
                        "--output-dir",
                        bakedDir.toAbsolutePath().toString(),
                        "--api-annotation-desc",
                        "Lnet/morphismmc/lwjglx/LWJGL2Api;",
                        "--spec",
                        bakeSpec.toAbsolutePath().toString()));

        Path indexPath = bakedDir.resolve(PatchManifest.INDEX_RESOURCE);
        assertTrue(Files.isRegularFile(indexPath));
        String digest = PatchManifest.read(Files.readString(indexPath, StandardCharsets.UTF_8))
                .get(TARGET);
        assertNotNull(digest);

        // 3. Create synthetic signed Multi-Release target jar and run patch-jars via Picocli @argfile.
        Path inputJar = tempDir.resolve("lwjgl-sample.jar");
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(inputJar))) {
            putEntry(jos, TARGET + ".class", sampleTargetBytes(Opcodes.V1_8));
            putEntry(jos, "META-INF/versions/17/" + TARGET + ".class", sampleTargetBytes(Opcodes.V17));
            putEntry(jos, "META-INF/FAKE.SF", "Signature-Version: 1.0\n".getBytes(StandardCharsets.UTF_8));
        }

        Path notice = tempDir.resolve("NOTICE");
        Files.writeString(notice, "LWJGLX Notice\n", StandardCharsets.UTF_8);

        Path patchedDir = tempDir.resolve("patched");
        Path patchJarsArgs = tempDir.resolve("patch-jars.args");
        Files.writeString(
                patchJarsArgs,
                "--baked-dir \""
                        + bakedDir.toAbsolutePath().toString().replace('\\', '/')
                        + "\"\n--output-dir \""
                        + patchedDir.toAbsolutePath().toString().replace('\\', '/')
                        + "\"\n--notice \""
                        + notice.toAbsolutePath().toString().replace('\\', '/')
                        + "\"\n--input-jar \""
                        + inputJar.toAbsolutePath().toString().replace('\\', '/')
                        + "\"\n",
                StandardCharsets.UTF_8);
        assertEquals(0, PatchToolCli.execute("patch-jars", "@" + patchJarsArgs.toAbsolutePath()));

        Path outJar = patchedDir.resolve("lwjglx-patched-lwjgl-sample.jar");
        assertTrue(Files.isRegularFile(outJar));
        try (JarFile jf = new JarFile(outJar.toFile(), false)) {
            assertEquals("true", jf.getManifest().getMainAttributes().getValue("LWJGLX-Patched"));
            assertNull(jf.getEntry("META-INF/FAKE.SF"), "Original signature must be stripped");
            assertNotNull(jf.getEntry("META-INF/NOTICE"), "NOTICE must be packaged");

            byte[] mergedBase =
                    jf.getInputStream(jf.getEntry(TARGET + ".class")).readAllBytes();
            assertEquals(StampCodec.MergeState.MERGED, StampCodec.check(mergedBase, digest));
            ClassNode node = new ClassNode();
            new ClassReader(mergedBase).accept(node, 0);
            assertTrue(node.methods.stream().anyMatch(m -> "extra".equals(m.name) && "()I".equals(m.desc)));

            byte[] mergedMr17 = jf.getInputStream(jf.getEntry("META-INF/versions/17/" + TARGET + ".class"))
                    .readAllBytes();
            assertEquals(StampCodec.MergeState.MERGED, StampCodec.check(mergedMr17, digest));
        }

        // 4. merge subcommand via direct Picocli flags produces stamped merged class file.
        Path mergedDir = tempDir.resolve("merged");
        assertEquals(
                0,
                PatchToolCli.execute(
                        "merge",
                        "--baked-dir",
                        bakedDir.toAbsolutePath().toString(),
                        "--output-dir",
                        mergedDir.toAbsolutePath().toString(),
                        "--input",
                        inputJar.toAbsolutePath().toString()));
        byte[] mergedFromDir = Files.readAllBytes(mergedDir.resolve(TARGET + ".class"));
        assertEquals(StampCodec.MergeState.MERGED, StampCodec.check(mergedFromDir, digest));
    }

    @Test
    void verifyCtorsRejectsUnannotatedPublicConstructor(@TempDir Path tempDir) throws Exception {
        Path badPatch = tempDir.resolve("BadPatch.class");
        Files.write(badPatch, samplePatchBytes(false));
        assertNotEquals(
                0,
                PatchToolCli.execute(
                        "verify-ctors", "--patch", badPatch.toAbsolutePath().toString()));
    }

    private static byte[] sampleTargetBytes(int version) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        cw.visit(version, Opcodes.ACC_PUBLIC, TARGET, null, "java/lang/Object", null);
        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] samplePatchBytes(boolean annotateCtor) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, PATCH, null, "java/lang/Object", null);
        AnnotationVisitor patchAnn = cw.visitAnnotation(ClassPatcher.PATCH_DESC, false);
        patchAnn.visit("value", Type.getObjectType(TARGET));
        patchAnn.visitEnd();

        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(I)V", null, null);
        if (annotateCtor) {
            ctor.visitAnnotation(ClassPatcher.PATCH_CTOR_DESC, false).visitEnd();
        }
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();

        MethodVisitor extra = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "extra", "()I", null, null);
        extra.visitCode();
        extra.visitIntInsn(Opcodes.BIPUSH, 42);
        extra.visitInsn(Opcodes.IRETURN);
        extra.visitMaxs(0, 0);
        extra.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static void putEntry(JarOutputStream jos, String name, byte[] bytes) throws Exception {
        jos.putNextEntry(new JarEntry(name));
        jos.write(bytes);
        jos.closeEntry();
    }
}
