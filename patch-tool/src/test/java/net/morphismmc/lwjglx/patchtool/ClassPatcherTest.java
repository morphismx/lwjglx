package net.morphismmc.lwjglx.patchtool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.util.CheckClassAdapter;

class ClassPatcherTest {

    private static final String TARGET = "org/lwjgl/test/SampleTarget";
    private static final String PATCH_A = "org/lwjgl/test/SampleTargetPatchA";
    private static final String PATCH_B = "org/lwjgl/test/SampleTargetPatchB";

    @Test
    void bakeAndMergeAddsMethodsAndConstantsAndVerifiesBytecode() throws Exception {
        byte[] target = buildClass(TARGET, "java/lang/Object", Opcodes.ACC_PUBLIC, cw -> {
            emitDefaultCtor(cw, "java/lang/Object");
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "existing", "()I", null, null);
            mv.visitCode();
            mv.visitIntInsn(Opcodes.BIPUSH, 7);
            mv.visitInsn(Opcodes.IRETURN);
            mv.visitMaxs(1, 0);
            mv.visitEnd();
        });

        byte[] patchA = buildPatchClass(PATCH_A, TARGET, "java/lang/Object", cw -> {
            cw.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL, "LEGACY_CONST", "I", null, 42)
                    .visitEnd();
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "addedA", "()I", null, null);
            mv.visitCode();
            mv.visitIntInsn(Opcodes.BIPUSH, 10);
            mv.visitInsn(Opcodes.IRETURN);
            mv.visitMaxs(1, 0);
            mv.visitEnd();
        });

        byte[] patchB = buildPatchClass(PATCH_B, TARGET, "java/lang/Object", cw -> {
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "addedB", "()I", null, null);
            mv.visitCode();
            mv.visitIntInsn(Opcodes.BIPUSH, 20);
            mv.visitInsn(Opcodes.IRETURN);
            mv.visitMaxs(1, 0);
            mv.visitEnd();
        });

        ClassPatcher.BakedPatch baked = ClassPatcher.bake(TARGET, Arrays.asList(patchA, patchB));
        assertEquals(TARGET, baked.targetInternalName());
        assertEquals(64, baked.digest().length());
        assertNull(baked.restoredSuperName());

        byte[] merged = ClassPatcher.merge(TARGET, target, baked.bytes(), baked.digest());
        verifyBytecode(merged);
        assertEquals(StampCodec.MergeState.MERGED, StampCodec.check(merged, baked.digest()));

        InMemoryClassLoader loader = new InMemoryClassLoader();
        Class<?> clazz = loader.define(TARGET, merged);
        assertEquals(42, clazz.getField("LEGACY_CONST").getInt(null));
        assertEquals(7, clazz.getMethod("existing").invoke(null));
        assertEquals(10, clazz.getMethod("addedA").invoke(null));
        assertEquals(20, clazz.getMethod("addedB").invoke(null));
    }

    @Test
    void mergeIsIdempotentOnSameDigestAndRejectsStaleDigest() {
        byte[] target = buildClass(
                TARGET, "java/lang/Object", Opcodes.ACC_PUBLIC, cw -> emitDefaultCtor(cw, "java/lang/Object"));
        byte[] patch = buildPatchClass(
                PATCH_A,
                TARGET,
                "java/lang/Object",
                cw -> cw.visitField(
                                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
                                "TOKEN",
                                "Ljava/lang/String;",
                                null,
                                "ok")
                        .visitEnd());

        ClassPatcher.BakedPatch baked = ClassPatcher.bake(TARGET, Collections.singletonList(patch));

        assertEquals(StampCodec.MergeState.UNSTAMPED, StampCodec.check(target, baked.digest()));
        byte[] merged = ClassPatcher.merge(TARGET, target, baked.bytes(), baked.digest());

        byte[] secondMerge = ClassPatcher.merge(TARGET, merged, baked.bytes(), baked.digest());
        assertSame(merged, secondMerge);

        assertEquals(StampCodec.MergeState.STALE, StampCodec.check(merged, "deadbeef"));
        assertThrows(IllegalStateException.class, () -> ClassPatcher.merge(TARGET, merged, baked.bytes(), "deadbeef"));
    }

    @Test
    void bakeRejectsStatefulFieldsAndNonEmptyClinit() {
        byte[] mutableStaticFieldPatch = buildPatchClass(
                PATCH_A,
                TARGET,
                "java/lang/Object",
                cw -> cw.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "state", "I", null, null)
                        .visitEnd());
        assertThrows(
                IllegalStateException.class,
                () -> ClassPatcher.bake(TARGET, Collections.singletonList(mutableStaticFieldPatch)));

        byte[] instanceFieldPatch = buildPatchClass(
                PATCH_A,
                TARGET,
                "java/lang/Object",
                cw -> cw.visitField(Opcodes.ACC_PRIVATE, "x", "I", null, null).visitEnd());
        assertThrows(
                IllegalStateException.class,
                () -> ClassPatcher.bake(TARGET, Collections.singletonList(instanceFieldPatch)));

        byte[] nonEmptyClinitPatch = buildPatchClass(PATCH_A, TARGET, "java/lang/Object", cw -> {
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
            mv.visitCode();
            mv.visitInsn(Opcodes.ICONST_1);
            mv.visitInsn(Opcodes.POP);
            mv.visitInsn(Opcodes.RETURN);
            mv.visitMaxs(1, 0);
            mv.visitEnd();
        });
        assertThrows(
                IllegalStateException.class,
                () -> ClassPatcher.bake(TARGET, Collections.singletonList(nonEmptyClinitPatch)));

        byte[] emptyClinitPatch = buildPatchClass(PATCH_A, TARGET, "java/lang/Object", cw -> {
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
            mv.visitCode();
            mv.visitInsn(Opcodes.RETURN);
            mv.visitMaxs(0, 0);
            mv.visitEnd();
        });
        assertNotNull(ClassPatcher.bake(TARGET, Collections.singletonList(emptyClinitPatch)));
    }

    @Test
    void bakeRejectsMismatchedTargetAndDuplicateMembersAcrossPatches() {
        byte[] wrongTarget = buildPatchClass(PATCH_A, "org/lwjgl/test/Other", "java/lang/Object", cw -> {});
        assertThrows(
                IllegalStateException.class, () -> ClassPatcher.bake(TARGET, Collections.singletonList(wrongTarget)));

        byte[] dupMethodA = buildPatchClass(PATCH_A, TARGET, "java/lang/Object", cw -> {
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "dup", "()V", null, null);
            mv.visitCode();
            mv.visitInsn(Opcodes.RETURN);
            mv.visitMaxs(0, 0);
            mv.visitEnd();
        });
        byte[] dupMethodB = buildPatchClass(PATCH_B, TARGET, "java/lang/Object", cw -> {
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "dup", "()V", null, null);
            mv.visitCode();
            mv.visitInsn(Opcodes.RETURN);
            mv.visitMaxs(0, 0);
            mv.visitEnd();
        });
        assertThrows(
                IllegalStateException.class, () -> ClassPatcher.bake(TARGET, Arrays.asList(dupMethodA, dupMethodB)));
    }

    @Test
    void manglesPrivateAndSyntheticMembersIncludingLambdaHandles() throws Exception {
        byte[] target = buildClass(TARGET, "java/lang/Object", Opcodes.ACC_PUBLIC, cw -> {
            emitDefaultCtor(cw, "java/lang/Object");
            // Target already has a private helper with the exact same name/desc!
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "helper", "()I", null, null);
            mv.visitCode();
            mv.visitIntInsn(Opcodes.BIPUSH, 99);
            mv.visitInsn(Opcodes.IRETURN);
            mv.visitMaxs(1, 0);
            mv.visitEnd();
        });

        byte[] patch = buildPatchClass(PATCH_A, TARGET, "java/lang/Object", cw -> {
            cw.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL, "SECRET", "I", null, 5)
                    .visitEnd();
            MethodVisitor helper =
                    cw.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "helper", "()I", null, null);
            helper.visitCode();
            helper.visitFieldInsn(Opcodes.GETSTATIC, PATCH_A, "SECRET", "I");
            helper.visitIntInsn(Opcodes.BIPUSH, 3);
            helper.visitInsn(Opcodes.IADD);
            helper.visitInsn(Opcodes.IRETURN);
            helper.visitMaxs(2, 0);
            helper.visitEnd();

            MethodVisitor lambdaBody = cw.visitMethod(
                    Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC,
                    "lambda$compute$0",
                    "()I",
                    null,
                    null);
            lambdaBody.visitCode();
            lambdaBody.visitMethodInsn(Opcodes.INVOKESTATIC, PATCH_A, "helper", "()I", false);
            lambdaBody.visitInsn(Opcodes.IRETURN);
            lambdaBody.visitMaxs(1, 0);
            lambdaBody.visitEnd();

            MethodVisitor pub = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "compute", "()I", null, null);
            pub.visitCode();
            Handle metafactory = new Handle(
                    Opcodes.H_INVOKESTATIC,
                    "java/lang/invoke/LambdaMetafactory",
                    "metafactory",
                    "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodHandle;Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/CallSite;",
                    false);
            Handle impl = new Handle(Opcodes.H_INVOKESTATIC, PATCH_A, "lambda$compute$0", "()I", false);
            pub.visitInvokeDynamicInsn(
                    "getAsInt",
                    "()Ljava/util/function/IntSupplier;",
                    metafactory,
                    Type.getMethodType("()I"),
                    impl,
                    Type.getMethodType("()I"));
            pub.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/function/IntSupplier", "getAsInt", "()I", true);
            pub.visitInsn(Opcodes.IRETURN);
            pub.visitMaxs(1, 0);
            pub.visitEnd();
        });

        ClassPatcher.BakedPatch baked = ClassPatcher.bake(TARGET, Collections.singletonList(patch));
        byte[] merged = ClassPatcher.merge(TARGET, target, baked.bytes(), baked.digest());
        verifyBytecode(merged);

        ClassNode mergedNode = readNode(merged);
        assertTrue(mergedNode.methods.stream().anyMatch(m -> m.name.startsWith(ClassPatcher.MANGLED_PREFIX)));
        assertTrue(mergedNode.fields.stream().anyMatch(f -> f.name.startsWith(ClassPatcher.MANGLED_PREFIX)));

        InMemoryClassLoader loader = new InMemoryClassLoader();
        Class<?> clazz = loader.define(TARGET, merged);
        assertEquals(8, clazz.getMethod("compute").invoke(null));
    }

    @Test
    void replaceUpgradesVisibilityAndFailsWhenTargetMethodMissing() throws Exception {
        byte[] target = buildClass(TARGET, "java/lang/Object", Opcodes.ACC_PUBLIC, cw -> {
            emitDefaultCtor(cw, "java/lang/Object");
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_STATIC, "destroy", "()I", null, null);
            mv.visitCode();
            mv.visitInsn(Opcodes.ICONST_1);
            mv.visitInsn(Opcodes.IRETURN);
            mv.visitMaxs(1, 0);
            mv.visitEnd();
        });

        byte[] replacePatch = buildPatchClass(PATCH_A, TARGET, "java/lang/Object", cw -> {
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "destroy", "()I", null, null);
            mv.visitAnnotation(ClassPatcher.REPLACE_DESC, false).visitEnd();
            mv.visitCode();
            mv.visitInsn(Opcodes.ICONST_2);
            mv.visitInsn(Opcodes.IRETURN);
            mv.visitMaxs(1, 0);
            mv.visitEnd();
        });

        ClassPatcher.BakedPatch baked = ClassPatcher.bake(TARGET, Collections.singletonList(replacePatch));
        byte[] merged = ClassPatcher.merge(TARGET, target, baked.bytes(), baked.digest());
        verifyBytecode(merged);

        InMemoryClassLoader loader = new InMemoryClassLoader();
        Class<?> clazz = loader.define(TARGET, merged);
        Method destroy = clazz.getMethod("destroy");
        assertEquals(2, destroy.invoke(null));

        // Missing @Replace target fails fast.
        byte[] targetWithoutDestroy = buildClass(
                TARGET, "java/lang/Object", Opcodes.ACC_PUBLIC, cw -> emitDefaultCtor(cw, "java/lang/Object"));
        assertThrows(
                IllegalStateException.class,
                () -> ClassPatcher.merge(TARGET, targetWithoutDestroy, baked.bytes(), baked.digest()));
    }

    @Test
    void zeroToleranceForUnannotatedMethodAndFieldClashes() {
        byte[] target = buildClass(TARGET, "java/lang/Object", Opcodes.ACC_PUBLIC, cw -> {
            emitDefaultCtor(cw, "java/lang/Object");
            cw.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL, "C", "I", null, 1)
                    .visitEnd();
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "clash", "()V", null, null);
            mv.visitCode();
            mv.visitInsn(Opcodes.RETURN);
            mv.visitMaxs(0, 0);
            mv.visitEnd();
        });

        byte[] methodClash = buildPatchClass(PATCH_A, TARGET, "java/lang/Object", cw -> {
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "clash", "()V", null, null);
            mv.visitCode();
            mv.visitInsn(Opcodes.RETURN);
            mv.visitMaxs(0, 0);
            mv.visitEnd();
        });
        ClassPatcher.BakedPatch bakedMethodClash = ClassPatcher.bake(TARGET, Collections.singletonList(methodClash));
        assertThrows(
                IllegalStateException.class,
                () -> ClassPatcher.merge(TARGET, target, bakedMethodClash.bytes(), bakedMethodClash.digest()));

        byte[] fieldClash = buildPatchClass(
                PATCH_A,
                TARGET,
                "java/lang/Object",
                cw -> cw.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL, "C", "I", null, 2)
                        .visitEnd());
        ClassPatcher.BakedPatch bakedFieldClash = ClassPatcher.bake(TARGET, Collections.singletonList(fieldClash));
        assertThrows(
                IllegalStateException.class,
                () -> ClassPatcher.merge(TARGET, target, bakedFieldClash.bytes(), bakedFieldClash.digest()));
    }

    @Test
    void patchConstructorRetargetsThisSuperAndNestedAllocations() throws Exception {
        String baseName = "org/lwjgl/test/CtorBase";
        byte[] baseBytes = buildClass(baseName, "java/lang/Object", Opcodes.ACC_PUBLIC, cw -> {
            cw.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, "tag", "Ljava/lang/String;", null, null)
                    .visitEnd();
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(Ljava/lang/Object;I)V", null, null);
            mv.visitCode();
            mv.visitVarInsn(Opcodes.ALOAD, 0);
            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
            mv.visitVarInsn(Opcodes.ALOAD, 0);
            mv.visitVarInsn(Opcodes.ILOAD, 2);
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Integer", "toString", "(I)Ljava/lang/String;", false);
            mv.visitFieldInsn(Opcodes.PUTFIELD, baseName, "tag", "Ljava/lang/String;");
            mv.visitInsn(Opcodes.RETURN);
            mv.visitMaxs(2, 3);
            mv.visitEnd();
        });

        byte[] target = buildClass(TARGET, baseName, Opcodes.ACC_PUBLIC, cw -> {
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(Ljava/lang/Object;I)V", null, null);
            mv.visitCode();
            mv.visitVarInsn(Opcodes.ALOAD, 0);
            mv.visitVarInsn(Opcodes.ALOAD, 1);
            mv.visitVarInsn(Opcodes.ILOAD, 2);
            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, baseName, "<init>", "(Ljava/lang/Object;I)V", false);
            mv.visitInsn(Opcodes.RETURN);
            mv.visitMaxs(3, 3);
            mv.visitEnd();
        });

        byte[] patch = buildPatchClass(PATCH_A, TARGET, baseName, cw -> {
            // 1. Nested allocation before super(new Object(), v): verifies findDelegationInit!
            MethodVisitor superCtor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(I)V", null, null);
            superCtor.visitAnnotation(ClassPatcher.PATCH_CTOR_DESC, false).visitEnd();
            superCtor.visitCode();
            superCtor.visitVarInsn(Opcodes.ALOAD, 0);
            superCtor.visitTypeInsn(Opcodes.NEW, "java/lang/Object");
            superCtor.visitInsn(Opcodes.DUP);
            superCtor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
            superCtor.visitVarInsn(Opcodes.ILOAD, 1);
            superCtor.visitMethodInsn(Opcodes.INVOKESPECIAL, baseName, "<init>", "(Ljava/lang/Object;I)V", false);
            superCtor.visitInsn(Opcodes.RETURN);
            superCtor.visitMaxs(4, 2);
            superCtor.visitEnd();

            // 2. this(...) delegation constructor
            MethodVisitor thisCtor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
            thisCtor.visitAnnotation(ClassPatcher.PATCH_CTOR_DESC, false).visitEnd();
            thisCtor.visitCode();
            thisCtor.visitVarInsn(Opcodes.ALOAD, 0);
            thisCtor.visitIntInsn(Opcodes.BIPUSH, 77);
            thisCtor.visitMethodInsn(Opcodes.INVOKESPECIAL, PATCH_A, "<init>", "(I)V", false);
            thisCtor.visitInsn(Opcodes.RETURN);
            thisCtor.visitMaxs(2, 1);
            thisCtor.visitEnd();
        });

        // Verify findDelegationInit directly picks baseName.<init>, NOT java/lang/Object.<init>
        ClassNode patchNode = readNode(patch);
        MethodNode intCtor = patchNode.methods.stream()
                .filter(m -> "<init>".equals(m.name) && "(I)V".equals(m.desc))
                .findFirst()
                .orElseThrow(AssertionError::new);
        MethodInsnNode delegation = ClassPatcher.findDelegationInit(intCtor);
        assertNotNull(delegation);
        assertEquals(baseName, delegation.owner);
        assertEquals("(Ljava/lang/Object;I)V", delegation.desc);

        ClassPatcher.BakedPatch baked = ClassPatcher.bake(TARGET, Collections.singletonList(patch));

        // When superConstructorExists is false, super-delegating ctor is dropped while this-delegating stays.
        byte[] mergedWithoutSuper =
                ClassPatcher.merge(TARGET, target, baked.bytes(), baked.digest(), (sup, desc) -> false);
        ClassNode droppedNode = readNode(mergedWithoutSuper);
        assertFalse(droppedNode.methods.stream().anyMatch(m -> "<init>".equals(m.name) && "(I)V".equals(m.desc)));

        // When superConstructorExists is true, both constructors work at runtime!
        byte[] merged = ClassPatcher.merge(
                TARGET,
                target,
                baked.bytes(),
                baked.digest(),
                (sup, desc) -> baseName.equals(sup) && "(Ljava/lang/Object;I)V".equals(desc));
        verifyBytecode(merged);

        InMemoryClassLoader loader = new InMemoryClassLoader();
        loader.define(baseName, baseBytes);
        Class<?> clazz = loader.define(TARGET, merged);

        Constructor<?> ctorInt = clazz.getConstructor(int.class);
        Object obj1 = ctorInt.newInstance(123);
        assertEquals("123", clazz.getField("tag").get(obj1));

        Object obj2 = clazz.getConstructor().newInstance();
        assertEquals("77", clazz.getField("tag").get(obj2));
    }

    @Test
    void superSentinelRestoresNonInitSuperCallsAtMergeTime() throws Exception {
        String baseName = "org/lwjgl/test/SuperBase";
        String patchBaseName = "org/lwjgl/test/CompileTimeBase";
        byte[] baseBytes = buildClass(baseName, "java/lang/Object", Opcodes.ACC_PUBLIC, cw -> {
            emitDefaultCtor(cw, "java/lang/Object");
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "describe", "()Ljava/lang/String;", null, null);
            mv.visitCode();
            mv.visitLdcInsn("from-real-super");
            mv.visitInsn(Opcodes.ARETURN);
            mv.visitMaxs(1, 1);
            mv.visitEnd();
        });

        byte[] target = buildClass(TARGET, baseName, Opcodes.ACC_PUBLIC, cw -> emitDefaultCtor(cw, baseName));

        // Patch calls super.describe() against its own declared superName; $Super sentinel
        // remaps it to the real target superclass at merge time.
        byte[] patch = buildPatchClass(PATCH_A, TARGET, patchBaseName, cw -> {
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "callSuper", "()Ljava/lang/String;", null, null);
            mv.visitCode();
            mv.visitVarInsn(Opcodes.ALOAD, 0);
            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, patchBaseName, "describe", "()Ljava/lang/String;", false);
            mv.visitInsn(Opcodes.ARETURN);
            mv.visitMaxs(1, 1);
            mv.visitEnd();
        });

        ClassPatcher.BakedPatch baked = ClassPatcher.bake(TARGET, Collections.singletonList(patch));
        byte[] merged = ClassPatcher.merge(TARGET, target, baked.bytes(), baked.digest());
        verifyBytecode(merged);

        InMemoryClassLoader loader = new InMemoryClassLoader();
        loader.define(baseName, baseBytes);
        Class<?> clazz = loader.define(TARGET, merged);
        Object instance = clazz.getConstructor().newInstance();
        assertEquals("from-real-super", clazz.getMethod("callSuper").invoke(instance));
    }

    @Test
    void restoredSuperNameRewritesSuperclassAndObjectSuperInit() throws Exception {
        String restoredBase = "org/lwjgl/test/RestoredProgramBase";
        byte[] baseBytes = buildClass(restoredBase, "java/lang/Object", Opcodes.ACC_PUBLIC, cw -> {
            emitDefaultCtor(cw, "java/lang/Object");
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "baseMarker", "()I", null, null);
            mv.visitCode();
            mv.visitIntInsn(Opcodes.BIPUSH, 55);
            mv.visitInsn(Opcodes.IRETURN);
            mv.visitMaxs(1, 0);
            mv.visitEnd();
        });

        // Target in LWJGL 3 extends java/lang/Object directly.
        byte[] target = buildClass(
                TARGET, "java/lang/Object", Opcodes.ACC_PUBLIC, cw -> emitDefaultCtor(cw, "java/lang/Object"));
        byte[] patch = buildPatchClass(
                PATCH_A,
                TARGET,
                "java/lang/Object",
                cw -> cw.visitField(
                                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL, "GL_PROGRAM", "I", null, 1)
                        .visitEnd());

        ClassPatcher.BakedPatch baked =
                ClassPatcher.bake(TARGET, Collections.singletonList(patch), restoredBase, null, null);
        assertEquals(restoredBase, baked.restoredSuperName());

        byte[] merged = ClassPatcher.merge(TARGET, target, baked.bytes(), baked.digest());
        verifyBytecode(merged);

        InMemoryClassLoader loader = new InMemoryClassLoader();
        Class<?> baseClass = loader.define(restoredBase, baseBytes);
        Class<?> targetClass = loader.define(TARGET, merged);
        assertEquals(baseClass, targetClass.getSuperclass());
        Object instance = targetClass.getConstructor().newInstance();
        assertTrue(baseClass.isInstance(instance));
        assertEquals(55, targetClass.getMethod("baseMarker").invoke(null));
    }

    @Test
    void bakeStampsApiVersionAnnotationOnlyOnPublicMembersDeterministically() {
        String apiDesc = "Lnet/morphismmc/lwjglx/LWJGL2Api;";
        byte[] patch = buildPatchClass(PATCH_A, TARGET, "java/lang/Object", cw -> {
            cw.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL, "PUB_CONST", "I", null, 1)
                    .visitEnd();
            cw.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL, "PRIV_CONST", "I", null, 2)
                    .visitEnd();
            MethodVisitor pub = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "pubMethod", "()V", null, null);
            pub.visitCode();
            pub.visitInsn(Opcodes.RETURN);
            pub.visitMaxs(0, 0);
            pub.visitEnd();
            MethodVisitor priv =
                    cw.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "privMethod", "()V", null, null);
            priv.visitCode();
            priv.visitInsn(Opcodes.RETURN);
            priv.visitMaxs(0, 0);
            priv.visitEnd();
        });

        ClassPatcher.MemberVersionLookup lookup = key -> Arrays.asList("2.9.4-nightly-20150209", "2.9.1", "2.9.1");
        ClassPatcher.BakedPatch baked1 =
                ClassPatcher.bake(TARGET, Collections.singletonList(patch), null, apiDesc, lookup);
        ClassPatcher.BakedPatch baked2 =
                ClassPatcher.bake(TARGET, Collections.singletonList(patch), null, apiDesc, lookup);
        assertEquals(baked1.digest(), baked2.digest());

        ClassNode node = readNode(baked1.bytes());
        FieldNode pubField = node.fields.stream()
                .filter(f -> "PUB_CONST".equals(f.name))
                .findFirst()
                .orElseThrow(AssertionError::new);
        assertEquals(
                Arrays.asList("2.9.1", "2.9.4-nightly-20150209"),
                readStringArrayAnnotation(pubField.invisibleAnnotations, apiDesc));

        FieldNode privField = node.fields.stream()
                .filter(f -> f.name.startsWith(ClassPatcher.MANGLED_PREFIX))
                .findFirst()
                .orElseThrow(AssertionError::new);
        assertNull(readStringArrayAnnotation(privField.invisibleAnnotations, apiDesc));

        MethodNode pubMethod = node.methods.stream()
                .filter(m -> "pubMethod".equals(m.name))
                .findFirst()
                .orElseThrow(AssertionError::new);
        assertEquals(
                Arrays.asList("2.9.1", "2.9.4-nightly-20150209"),
                readStringArrayAnnotation(pubMethod.invisibleAnnotations, apiDesc));

        MethodNode privMethod = node.methods.stream()
                .filter(m -> m.name.startsWith(ClassPatcher.MANGLED_PREFIX))
                .findFirst()
                .orElseThrow(AssertionError::new);
        assertNull(readStringArrayAnnotation(privMethod.invisibleAnnotations, apiDesc));
    }

    @Test
    void mergeRejectsPreJava7Targets() {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V1_6, Opcodes.ACC_PUBLIC, TARGET, null, "java/lang/Object", null);
        emitDefaultCtor(cw, "java/lang/Object");
        cw.visitEnd();
        byte[] oldTarget = cw.toByteArray();

        byte[] patch = buildPatchClass(
                PATCH_A,
                TARGET,
                "java/lang/Object",
                p -> p.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL, "K", "I", null, 1)
                        .visitEnd());
        ClassPatcher.BakedPatch baked = ClassPatcher.bake(TARGET, Collections.singletonList(patch));

        assertThrows(
                IllegalStateException.class,
                () -> ClassPatcher.merge(TARGET, oldTarget, baked.bytes(), baked.digest()));
    }

    @Test
    void patchManifestAndPatchApplierRoundTrip(@TempDir Path tempDir) throws Exception {
        byte[] target = buildClass(
                TARGET, "java/lang/Object", Opcodes.ACC_PUBLIC, cw -> emitDefaultCtor(cw, "java/lang/Object"));
        byte[] patch = buildPatchClass(
                PATCH_A,
                TARGET,
                "java/lang/Object",
                cw -> cw.visitField(
                                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL, "APPLIED", "I", null, 9)
                        .visitEnd());
        ClassPatcher.BakedPatch baked = ClassPatcher.bake(TARGET, Collections.singletonList(patch));

        Map<String, String> manifest = new LinkedHashMap<>();
        manifest.put(TARGET, baked.digest());
        String serialized = PatchManifest.write(manifest);
        assertEquals(manifest, PatchManifest.read(serialized));
        assertThrows(IllegalStateException.class, () -> PatchManifest.read("invalid-line"));

        Path indexPath = tempDir.resolve(PatchManifest.INDEX_RESOURCE);
        Path bakedPath = tempDir.resolve(PatchManifest.patchResourcePath(TARGET));
        Files.createDirectories(indexPath.getParent());
        Files.createDirectories(bakedPath.getParent());
        Files.write(indexPath, serialized.getBytes(StandardCharsets.UTF_8));
        Files.write(bakedPath, baked.bytes());

        PatchApplier applier = PatchApplier.fromDirectory(tempDir);
        assertTrue(applier.handles(TARGET));
        assertFalse(applier.handles(null));
        assertFalse(applier.handles("org/lwjgl/Unknown"));
        assertEquals(Collections.singleton(TARGET), applier.targets());
        assertEquals(baked.digest(), applier.expectedDigest(TARGET));

        byte[] merged = applier.apply(TARGET, target);
        verifyBytecode(merged);
        InMemoryClassLoader loader = new InMemoryClassLoader();
        Class<?> clazz = loader.define(TARGET, merged);
        Field field = clazz.getField("APPLIED");
        assertEquals(9, field.getInt(null));

        // Unmanaged target passes through untouched.
        assertSame(target, applier.apply("org/lwjgl/Untouched", target));
    }

    @Test
    void findDelegationInitHandlesBranchingConstructor() {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, PATCH_A, null, "java/lang/Object", null);
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(Z)V", null, null);
        mv.visitCode();
        Label elseLbl = new Label();
        Label joinLbl = new Label();
        mv.visitVarInsn(Opcodes.ILOAD, 1);
        mv.visitJumpInsn(Opcodes.IFEQ, elseLbl);
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitJumpInsn(Opcodes.GOTO, joinLbl);
        mv.visitLabel(elseLbl);
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitLabel(joinLbl);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(1, 2);
        mv.visitEnd();
        cw.visitEnd();

        ClassNode node = readNode(cw.toByteArray());
        MethodInsnNode delegation = ClassPatcher.findDelegationInit(node.methods.get(0));
        assertNotNull(delegation);
        assertEquals("java/lang/Object", delegation.owner);
    }

    private interface ClassConfigurator {
        void configure(ClassWriter cw);
    }

    private static byte[] buildClass(String name, String superName, int access, ClassConfigurator configurator) {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V1_8, access, name, null, superName, null);
        configurator.configure(cw);
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildPatchClass(
            String patchName, String targetInternalName, String superName, ClassConfigurator configurator) {
        return buildClass(patchName, superName, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, cw -> {
            AnnotationVisitor av = cw.visitAnnotation(ClassPatcher.PATCH_DESC, false);
            av.visit("value", Type.getObjectType(targetInternalName));
            av.visitEnd();
            configurator.configure(cw);
        });
    }

    private static void emitDefaultCtor(ClassWriter cw, String superName) {
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, superName, "<init>", "()V", false);
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(1, 1);
        mv.visitEnd();
    }

    private static ClassNode readNode(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        return node;
    }

    @SuppressWarnings("unchecked")
    private static List<String> readStringArrayAnnotation(List<AnnotationNode> annotations, String desc) {
        if (annotations == null) {
            return null;
        }
        for (AnnotationNode ann : annotations) {
            if (desc.equals(ann.desc) && ann.values != null) {
                for (int i = 0; i + 1 < ann.values.size(); i += 2) {
                    if ("value".equals(ann.values.get(i))) {
                        return (List<String>) ann.values.get(i + 1);
                    }
                }
            }
        }
        return null;
    }

    private static void verifyBytecode(byte[] bytes) {
        StringWriter sw = new StringWriter();
        CheckClassAdapter.verify(new ClassReader(bytes), false, new PrintWriter(sw));
        String output = sw.toString();
        assertTrue(output.isEmpty(), "ASM CheckClassAdapter verification failed:\n" + output);
    }

    private static final class InMemoryClassLoader extends ClassLoader {
        private final Map<String, Class<?>> defined = new HashMap<>();

        InMemoryClassLoader() {
            super(ClassPatcherTest.class.getClassLoader());
        }

        Class<?> define(String internalName, byte[] bytes) {
            String binaryName = internalName.replace('/', '.');
            Class<?> clazz = defineClass(binaryName, bytes, 0, bytes.length);
            defined.put(binaryName, clazz);
            return clazz;
        }

        @Override
        protected Class<?> findClass(String name) throws ClassNotFoundException {
            Class<?> c = defined.get(name);
            if (c != null) {
                return c;
            }
            return super.findClass(name);
        }
    }
}
