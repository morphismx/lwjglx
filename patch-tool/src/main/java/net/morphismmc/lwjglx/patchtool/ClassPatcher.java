package net.morphismmc.lwjglx.patchtool;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiPredicate;
import org.jetbrains.annotations.Contract;
import org.jspecify.annotations.Nullable;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.SimpleRemapper;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.MultiANewArrayInsnNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * Pure-ASM bytecode patch baker and single-pass streaming merger.
 *
 * <p>Build time: {@link #bake} combines one or more {@link Patch}-annotated classes targeting the
 * same class into a single canonical {@link BakedPatch}, auto-mangling all private and
 * compiler-synthetic members, rewriting {@code super} calls through a sentinel owner, stamping
 * optional API provenance annotations, and rejecting stateful fields or non-empty static
 * initializers.
 *
 * <p>Merge time: {@link #merge} checks the class-header {@link PatchStamp} in O(1) via {@link
 * StampCodec}, then streams the target class through {@link ClassWriter} copying untouched target
 * methods verbatim without recomputing stack map frames or maxs.
 */
public final class ClassPatcher {

    public static final String PATCH_DESC = Type.getDescriptor(Patch.class);
    public static final String REPLACE_DESC = Type.getDescriptor(Replace.class);
    public static final String PATCH_CTOR_DESC = Type.getDescriptor(PatchConstructor.class);

    public static final String MANGLED_PREFIX = "lwjglx$";
    private static final String JAVA_LANG_OBJECT = "java/lang/Object";
    private static final String BAKED_OWNER_PREFIX = "net/morphismmc/lwjglx/patch/baked/";
    private static final String SUPER_SENTINEL = "net/morphismmc/lwjglx/patch/baked/$Super";

    /** Lookup callback supplying sorted version strings for public/protected patched members. */
    @FunctionalInterface
    public interface MemberVersionLookup {
        /**
         * Returns LWJGL 2 origin versions for a member ({@code name + ":" + desc} for fields,
         * {@code name + desc} for methods), or {@code null}/empty to omit the annotation.
         */
        @Nullable
        List<String> versionsFor(String memberKey);
    }

    /** Canonical 1:1 pre-baked patch artifact ready for streaming merge. */
    public static final class BakedPatch {
        private final String targetInternalName;
        private final byte[] bytes;
        private final String digest;
        private final @Nullable String restoredSuperName;

        public BakedPatch(String targetInternalName, byte[] bytes, String digest, @Nullable String restoredSuperName) {
            this.targetInternalName = targetInternalName;
            this.bytes = bytes.clone();
            this.digest = digest;
            this.restoredSuperName = restoredSuperName;
        }

        public String targetInternalName() {
            return targetInternalName;
        }

        public byte[] bytes() {
            return bytes.clone();
        }

        public String digest() {
            return digest;
        }

        public @Nullable String restoredSuperName() {
            return restoredSuperName;
        }
    }

    private ClassPatcher() {}

    public static BakedPatch bake(String targetInternalName, List<byte[]> orderedPatchClasses) {
        return bake(targetInternalName, orderedPatchClasses, null, null, null);
    }

    public static BakedPatch bake(
            String targetInternalName,
            List<byte[]> orderedPatchClasses,
            @Nullable String restoredSuperName,
            @Nullable String apiAnnotationDesc,
            @Nullable MemberVersionLookup memberApiVersions) {
        if (targetInternalName == null || targetInternalName.isEmpty()) {
            throw new IllegalArgumentException("targetInternalName must not be empty");
        }
        if (orderedPatchClasses == null || orderedPatchClasses.isEmpty()) {
            throw new IllegalArgumentException("orderedPatchClasses must not be empty for " + targetInternalName);
        }

        String normalizedRestoredSuper =
                (restoredSuperName == null || restoredSuperName.isEmpty() || JAVA_LANG_OBJECT.equals(restoredSuperName))
                        ? null
                        : restoredSuperName;

        String bakedOwner = BAKED_OWNER_PREFIX + targetInternalName;
        ClassNode baked = new ClassNode();
        baked.version = Opcodes.V1_8;
        baked.access = Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL | Opcodes.ACC_SUPER;
        baked.name = bakedOwner;
        baked.superName = normalizedRestoredSuper != null ? normalizedRestoredSuper : JAVA_LANG_OBJECT;

        Set<String> fieldKeys = new HashSet<>();
        Set<String> methodKeys = new HashSet<>();

        for (byte[] raw : orderedPatchClasses) {
            ClassNode source = new ClassNode();
            new ClassReader(raw).accept(source, 0);

            String declaredTarget = readDeclaredTarget(source);
            if (!targetInternalName.equals(declaredTarget)) {
                throw new IllegalStateException("Patch "
                        + source.name
                        + " declares target "
                        + declaredTarget
                        + " but was baked for "
                        + targetInternalName);
            }

            validateStateless(source);
            Map<String, String> mangled = manglePrivateAndSyntheticMembers(source);
            Set<String> mangledNames = new HashSet<>(mangled.values());
            markSuperCalls(source);

            ClassNode remapped = new ClassNode();
            source.accept(new ClassRemapper(remapped, new SimpleRemapper(Opcodes.ASM9, source.name, bakedOwner)));

            for (FieldNode field : remapped.fields) {
                boolean wasMangled = mangledNames.contains(field.name);
                String key = field.name + ":" + field.desc;
                if (apiAnnotationDesc != null
                        && memberApiVersions != null
                        && !wasMangled
                        && isPublicApiMember(field.access)) {
                    List<String> versions = memberApiVersions.versionsFor(key);
                    if (versions != null && !versions.isEmpty()) {
                        field.invisibleAnnotations =
                                addVersionAnnotationIfAbsent(field.invisibleAnnotations, apiAnnotationDesc, versions);
                    }
                }
                if (!fieldKeys.add(key)) {
                    throw new IllegalStateException(
                            "Duplicate field " + key + " across patches for " + targetInternalName);
                }
                baked.fields.add(field);
            }

            for (MethodNode method : remapped.methods) {
                if ("<clinit>".equals(method.name)) {
                    continue;
                }
                if ("<init>".equals(method.name) && !hasAnnotation(method.invisibleAnnotations, PATCH_CTOR_DESC)) {
                    continue;
                }
                boolean wasMangled = mangledNames.contains(method.name);
                String key = method.name + method.desc;
                if (apiAnnotationDesc != null
                        && memberApiVersions != null
                        && !wasMangled
                        && isPublicApiMember(method.access)) {
                    List<String> versions = memberApiVersions.versionsFor(key);
                    if (versions != null && !versions.isEmpty()) {
                        method.invisibleAnnotations =
                                addVersionAnnotationIfAbsent(method.invisibleAnnotations, apiAnnotationDesc, versions);
                    }
                }
                if (!methodKeys.add(key)) {
                    throw new IllegalStateException(
                            "Duplicate method " + key + " across patches for " + targetInternalName);
                }
                baked.methods.add(method);
            }
        }

        ClassWriter writer = new ClassWriter(0);
        baked.accept(writer);
        byte[] bytes = writer.toByteArray();
        return new BakedPatch(targetInternalName, bytes, StampCodec.sha256Hex(bytes), normalizedRestoredSuper);
    }

    public static byte[] merge(
            String targetInternalName, byte[] targetBytes, byte[] bakedPatchBytes, String expectedDigest) {
        return merge(targetInternalName, targetBytes, bakedPatchBytes, expectedDigest, (ClassLoader) null);
    }

    public static byte[] merge(
            String targetInternalName,
            byte[] targetBytes,
            byte[] bakedPatchBytes,
            String expectedDigest,
            @Nullable ClassLoader targetLoader) {
        ClassLoader effective = targetLoader != null ? targetLoader : ClassPatcher.class.getClassLoader();
        ClassLoader resolvedLoader = effective != null ? effective : ClassLoader.getSystemClassLoader();
        return merge(
                targetInternalName,
                targetBytes,
                bakedPatchBytes,
                expectedDigest,
                (superInternalName, desc) -> loaderSuperHasConstructor(resolvedLoader, superInternalName, desc));
    }

    public static byte[] merge(
            String targetInternalName,
            byte[] targetBytes,
            byte[] bakedPatchBytes,
            String expectedDigest,
            BiPredicate<String, String> superConstructorExists) {
        StampCodec.MergeState state = StampCodec.check(targetBytes, expectedDigest);
        if (state == StampCodec.MergeState.MERGED) {
            return targetBytes;
        }
        if (state == StampCodec.MergeState.STALE) {
            throw new IllegalStateException("lwjglx: "
                    + targetInternalName
                    + " was merged by a different patch digest — refusing to merge over it");
        }

        ClassNode rawBaked = new ClassNode();
        new ClassReader(bakedPatchBytes).accept(rawBaked, 0);
        String restoredSuperName =
                (rawBaked.superName == null || JAVA_LANG_OBJECT.equals(rawBaked.superName)) ? null : rawBaked.superName;

        ClassNode baked = new ClassNode();
        rawBaked.accept(new ClassRemapper(baked, new SimpleRemapper(Opcodes.ASM9, rawBaked.name, targetInternalName)));

        ClassReader reader = new ClassReader(targetBytes);
        ClassWriter writer = new ClassWriter(reader, 0);

        Map<String, FieldNode> bakedFields = new LinkedHashMap<>();
        for (FieldNode field : baked.fields) {
            stripMergeAnnotations(field.invisibleAnnotations);
            bakedFields.put(field.name + ":" + field.desc, field);
        }

        Map<String, MethodNode> ctorMethods = new LinkedHashMap<>();
        Map<String, MethodNode> replaceMethods = new LinkedHashMap<>();
        Map<String, MethodNode> addMethods = new LinkedHashMap<>();
        Set<String> matchedReplaces = new HashSet<>();

        reader.accept(
                new ClassVisitor(Opcodes.ASM9, writer) {
                    private String targetName = "";
                    private String targetSuperName = JAVA_LANG_OBJECT;
                    private boolean rewriteObjectSuperInit;

                    @Override
                    public void visit(
                            int version,
                            int access,
                            String name,
                            @Nullable String signature,
                            @Nullable String superName,
                            String @Nullable [] interfaces) {
                        if (version < Opcodes.V1_7) {
                            throw new IllegalStateException(
                                    "Target " + name + " class version " + version + " lacks stack map frames");
                        }
                        this.targetName = name;
                        String declaredSuper = superName != null ? superName : JAVA_LANG_OBJECT;
                        if (restoredSuperName != null && JAVA_LANG_OBJECT.equals(declaredSuper)) {
                            this.targetSuperName = restoredSuperName;
                            this.rewriteObjectSuperInit = true;
                        } else {
                            this.targetSuperName = declaredSuper;
                            this.rewriteObjectSuperInit = false;
                        }

                        for (MethodNode method : baked.methods) {
                            boolean isReplace = removeAnnotation(method.invisibleAnnotations, REPLACE_DESC);
                            boolean isCtor = removeAnnotation(method.invisibleAnnotations, PATCH_CTOR_DESC);
                            stripMergeAnnotations(method.invisibleAnnotations);
                            restoreNonInitSuperCalls(method, this.targetSuperName);

                            String key = method.name + method.desc;
                            if (isCtor) {
                                if (retargetConstructor(
                                        method, this.targetName, this.targetSuperName, superConstructorExists)) {
                                    ctorMethods.put(key, method);
                                }
                            } else if (isReplace) {
                                replaceMethods.put(key, method);
                            } else {
                                addMethods.put(key, method);
                            }
                        }

                        super.visit(
                                version,
                                access,
                                name,
                                signature,
                                this.rewriteObjectSuperInit ? restoredSuperName : superName,
                                interfaces);
                    }

                    @Override
                    public FieldVisitor visitField(
                            int access,
                            String name,
                            String descriptor,
                            @Nullable String signature,
                            @Nullable Object value) {
                        String key = name + ":" + descriptor;
                        if (bakedFields.containsKey(key)) {
                            throw new IllegalStateException("Field clash merging into " + targetName + ": " + key);
                        }
                        return super.visitField(access, name, descriptor, signature, value);
                    }

                    @Override
                    public @Nullable MethodVisitor visitMethod(
                            int access,
                            String name,
                            String descriptor,
                            @Nullable String signature,
                            String @Nullable [] exceptions) {
                        String key = name + descriptor;
                        if (replaceMethods.containsKey(key)) {
                            matchedReplaces.add(key);
                            return null;
                        }
                        if (ctorMethods.containsKey(key)) {
                            return null;
                        }
                        if (addMethods.containsKey(key)) {
                            throw new IllegalStateException("Method clash merging into "
                                    + targetName
                                    + ": "
                                    + key
                                    + " (declare @Replace or make private)");
                        }
                        MethodVisitor mv = super.visitMethod(access, name, descriptor, signature, exceptions);
                        if (mv != null
                                && rewriteObjectSuperInit
                                && restoredSuperName != null
                                && "<init>".equals(name)) {
                            return new ObjectSuperInitRewriter(mv, restoredSuperName);
                        }
                        return mv;
                    }

                    @Override
                    public void visitEnd() {
                        if (matchedReplaces.size() != replaceMethods.size()) {
                            for (String key : replaceMethods.keySet()) {
                                if (!matchedReplaces.contains(key)) {
                                    throw new IllegalStateException(
                                            "@Replace target method missing on " + targetName + ": " + key);
                                }
                            }
                        }
                        AnnotationVisitor stamp = super.visitAnnotation(StampCodec.STAMP_DESC, false);
                        if (stamp != null) {
                            stamp.visit(StampCodec.VALUE_ELEMENT, expectedDigest);
                            stamp.visitEnd();
                        }
                        for (FieldNode field : bakedFields.values()) {
                            field.accept(cv);
                        }
                        for (MethodNode method : ctorMethods.values()) {
                            method.accept(cv);
                        }
                        for (MethodNode method : replaceMethods.values()) {
                            method.accept(cv);
                        }
                        for (MethodNode method : addMethods.values()) {
                            method.accept(cv);
                        }
                        super.visitEnd();
                    }
                },
                0);

        return writer.toByteArray();
    }

    /** Reads the target class internal name declared via {@link Patch} on {@code node}. */
    public static @Nullable String readDeclaredTarget(ClassNode node) {
        String target = findPatchTarget(node.invisibleAnnotations);
        if (target != null) {
            return target;
        }
        return findPatchTarget(node.visibleAnnotations);
    }

    /**
     * Locates the constructor delegation {@code INVOKESPECIAL <init>} operating on {@code
     * uninitializedThis} (local 0 at entry), handling nested allocations such as {@code super(new
     * Foo())}.
     */
    public static @Nullable MethodInsnNode findDelegationInit(MethodNode ctor) {
        int n = ctor.instructions.size();
        if (n == 0) {
            return null;
        }
        Map<LabelNode, Integer> labelIndices = new HashMap<>();
        for (int i = 0; i < n; i++) {
            AbstractInsnNode insn = ctor.instructions.get(i);
            if (insn instanceof LabelNode) {
                labelIndices.put((LabelNode) insn, i);
            }
        }

        int maxLocals = Math.max(1, ctor.maxLocals);
        FrameState entry = new FrameState(new boolean[maxLocals], new ArrayList<>());
        entry.locals[0] = true; // uninitializedThis

        Map<Integer, FrameState> visited = new HashMap<>();
        ArrayDeque<Integer> worklist = new ArrayDeque<>();
        visited.put(0, entry);
        worklist.add(0);

        Map<Integer, List<Integer>> handlersByInsn = new HashMap<>();
        if (ctor.tryCatchBlocks != null) {
            for (TryCatchBlockNode tcb : ctor.tryCatchBlocks) {
                Integer startIdx = labelIndices.get(tcb.start);
                Integer endIdx = labelIndices.get(tcb.end);
                Integer handlerIdx = labelIndices.get(tcb.handler);
                if (startIdx != null && endIdx != null && handlerIdx != null) {
                    for (int i = startIdx; i < endIdx; i++) {
                        handlersByInsn
                                .computeIfAbsent(i, k -> new ArrayList<>())
                                .add(handlerIdx);
                    }
                }
            }
        }

        while (!worklist.isEmpty()) {
            int pc = worklist.poll();
            FrameState visitedState = visited.get(pc);
            if (visitedState == null) {
                continue;
            }
            FrameState state = visitedState.copy();
            AbstractInsnNode insn = ctor.instructions.get(pc);

            List<Integer> catchTargets = handlersByInsn.get(pc);
            if (catchTargets != null && insn.getOpcode() >= 0) {
                for (int handlerPc : catchTargets) {
                    FrameState handlerState =
                            new FrameState(Arrays.copyOf(state.locals, state.locals.length), new ArrayList<>());
                    handlerState.stack.add(false);
                    enqueue(handlerPc, handlerState, visited, worklist);
                }
            }

            if (insn.getOpcode() < 0) {
                if (pc + 1 < n) {
                    enqueue(pc + 1, state, visited, worklist);
                }
                continue;
            }

            MethodInsnNode found = stepInstruction(insn, state);
            if (found != null) {
                return found;
            }

            int op = insn.getOpcode();
            if (op == Opcodes.GOTO) {
                JumpInsnNode jump = (JumpInsnNode) insn;
                Integer target = labelIndices.get(jump.label);
                if (target != null) {
                    enqueue(target, state, visited, worklist);
                }
            } else if (insn instanceof JumpInsnNode) {
                JumpInsnNode jump = (JumpInsnNode) insn;
                Integer target = labelIndices.get(jump.label);
                if (target != null) {
                    enqueue(target, state.copy(), visited, worklist);
                }
                if (pc + 1 < n) {
                    enqueue(pc + 1, state, visited, worklist);
                }
            } else if (insn instanceof TableSwitchInsnNode) {
                TableSwitchInsnNode sw = (TableSwitchInsnNode) insn;
                enqueueLabel(sw.dflt, state, labelIndices, visited, worklist);
                for (LabelNode lbl : sw.labels) {
                    enqueueLabel(lbl, state, labelIndices, visited, worklist);
                }
            } else if (insn instanceof LookupSwitchInsnNode) {
                LookupSwitchInsnNode sw = (LookupSwitchInsnNode) insn;
                enqueueLabel(sw.dflt, state, labelIndices, visited, worklist);
                for (LabelNode lbl : sw.labels) {
                    enqueueLabel(lbl, state, labelIndices, visited, worklist);
                }
            } else if (op != Opcodes.RETURN
                    && op != Opcodes.IRETURN
                    && op != Opcodes.LRETURN
                    && op != Opcodes.FRETURN
                    && op != Opcodes.DRETURN
                    && op != Opcodes.ARETURN
                    && op != Opcodes.ATHROW) {
                if (pc + 1 < n) {
                    enqueue(pc + 1, state, visited, worklist);
                }
            }
        }
        return null;
    }

    private static final class ObjectSuperInitRewriter extends MethodVisitor {
        private final String restoredSuperName;
        private boolean rewritten;

        ObjectSuperInitRewriter(MethodVisitor mv, String restoredSuperName) {
            super(Opcodes.ASM9, mv);
            this.restoredSuperName = restoredSuperName;
        }

        @Override
        public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
            if (!rewritten
                    && opcode == Opcodes.INVOKESPECIAL
                    && JAVA_LANG_OBJECT.equals(owner)
                    && "<init>".equals(name)
                    && "()V".equals(descriptor)
                    && !isInterface) {
                rewritten = true;
                super.visitMethodInsn(opcode, restoredSuperName, name, descriptor, false);
                return;
            }
            super.visitMethodInsn(opcode, owner, name, descriptor, isInterface);
        }
    }

    private static void enqueueLabel(
            LabelNode label,
            FrameState state,
            Map<LabelNode, Integer> labelIndices,
            Map<Integer, FrameState> visited,
            ArrayDeque<Integer> worklist) {
        Integer idx = labelIndices.get(label);
        if (idx != null) {
            enqueue(idx, state.copy(), visited, worklist);
        }
    }

    private static void enqueue(
            int pc, FrameState state, Map<Integer, FrameState> visited, ArrayDeque<Integer> worklist) {
        FrameState existing = visited.get(pc);
        if (existing == null) {
            visited.put(pc, state);
            worklist.add(pc);
            return;
        }
        boolean changed = false;
        int len = Math.min(existing.locals.length, state.locals.length);
        for (int i = 0; i < len; i++) {
            boolean merged = existing.locals[i] || state.locals[i];
            if (merged != existing.locals[i]) {
                existing.locals[i] = merged;
                changed = true;
            }
        }
        int stackLen = Math.min(existing.stack.size(), state.stack.size());
        for (int i = 0; i < stackLen; i++) {
            boolean merged = existing.stack.get(i) || state.stack.get(i);
            if (merged != existing.stack.get(i)) {
                existing.stack.set(i, merged);
                changed = true;
            }
        }
        if (changed) {
            worklist.add(pc);
        }
    }

    private static @Nullable MethodInsnNode stepInstruction(AbstractInsnNode insn, FrameState state) {
        int op = insn.getOpcode();
        switch (op) {
            case Opcodes.NOP:
            case Opcodes.INEG:
            case Opcodes.LNEG:
            case Opcodes.FNEG:
            case Opcodes.DNEG:
            case Opcodes.IINC:
            case Opcodes.I2F:
            case Opcodes.F2I:
            case Opcodes.I2B:
            case Opcodes.I2C:
            case Opcodes.I2S:
            case Opcodes.L2D:
            case Opcodes.D2L:
            case Opcodes.GOTO:
            case Opcodes.RETURN:
                return null;
            case Opcodes.ACONST_NULL:
            case Opcodes.ICONST_M1:
            case Opcodes.ICONST_0:
            case Opcodes.ICONST_1:
            case Opcodes.ICONST_2:
            case Opcodes.ICONST_3:
            case Opcodes.ICONST_4:
            case Opcodes.ICONST_5:
            case Opcodes.FCONST_0:
            case Opcodes.FCONST_1:
            case Opcodes.FCONST_2:
            case Opcodes.BIPUSH:
            case Opcodes.SIPUSH:
            case Opcodes.ILOAD:
            case Opcodes.FLOAD:
            case Opcodes.NEW:
                state.push(false);
                return null;
            case Opcodes.LCONST_0:
            case Opcodes.LCONST_1:
            case Opcodes.DCONST_0:
            case Opcodes.DCONST_1:
            case Opcodes.LLOAD:
            case Opcodes.DLOAD:
                state.push(false);
                state.push(false);
                return null;
            case Opcodes.LDC: {
                Object cst = ((LdcInsnNode) insn).cst;
                state.push(false);
                if (cst instanceof Long || cst instanceof Double) {
                    state.push(false);
                }
                return null;
            }
            case Opcodes.ALOAD: {
                int var = ((VarInsnNode) insn).var;
                state.push(var < state.locals.length && state.locals[var]);
                return null;
            }
            case Opcodes.ASTORE: {
                int var = ((VarInsnNode) insn).var;
                boolean v = state.pop();
                state.setLocal(var, v);
                return null;
            }
            case Opcodes.ISTORE:
            case Opcodes.FSTORE: {
                int var = ((VarInsnNode) insn).var;
                state.pop();
                state.setLocal(var, false);
                return null;
            }
            case Opcodes.LSTORE:
            case Opcodes.DSTORE: {
                int var = ((VarInsnNode) insn).var;
                state.pop();
                state.pop();
                state.setLocal(var, false);
                state.setLocal(var + 1, false);
                return null;
            }
            case Opcodes.POP:
            case Opcodes.IFEQ:
            case Opcodes.IFNE:
            case Opcodes.IFLT:
            case Opcodes.IFGE:
            case Opcodes.IFGT:
            case Opcodes.IFLE:
            case Opcodes.IFNULL:
            case Opcodes.IFNONNULL:
            case Opcodes.TABLESWITCH:
            case Opcodes.LOOKUPSWITCH:
            case Opcodes.IRETURN:
            case Opcodes.FRETURN:
            case Opcodes.ARETURN:
            case Opcodes.ATHROW:
            case Opcodes.MONITORENTER:
            case Opcodes.MONITOREXIT:
                state.pop();
                return null;
            case Opcodes.POP2:
            case Opcodes.LRETURN:
            case Opcodes.DRETURN:
            case Opcodes.IF_ICMPEQ:
            case Opcodes.IF_ICMPNE:
            case Opcodes.IF_ICMPLT:
            case Opcodes.IF_ICMPGE:
            case Opcodes.IF_ICMPGT:
            case Opcodes.IF_ICMPLE:
            case Opcodes.IF_ACMPEQ:
            case Opcodes.IF_ACMPNE:
                state.pop();
                state.pop();
                return null;
            case Opcodes.DUP: {
                boolean a = state.pop();
                state.push(a);
                state.push(a);
                return null;
            }
            case Opcodes.DUP_X1: {
                boolean a = state.pop();
                boolean b = state.pop();
                state.push(a);
                state.push(b);
                state.push(a);
                return null;
            }
            case Opcodes.DUP_X2: {
                boolean a = state.pop();
                boolean b = state.pop();
                boolean c = state.pop();
                state.push(a);
                state.push(c);
                state.push(b);
                state.push(a);
                return null;
            }
            case Opcodes.DUP2: {
                boolean a = state.pop();
                boolean b = state.pop();
                state.push(b);
                state.push(a);
                state.push(b);
                state.push(a);
                return null;
            }
            case Opcodes.DUP2_X1: {
                boolean a = state.pop();
                boolean b = state.pop();
                boolean c = state.pop();
                state.push(b);
                state.push(a);
                state.push(c);
                state.push(b);
                state.push(a);
                return null;
            }
            case Opcodes.DUP2_X2: {
                boolean a = state.pop();
                boolean b = state.pop();
                boolean c = state.pop();
                boolean d = state.pop();
                state.push(b);
                state.push(a);
                state.push(d);
                state.push(c);
                state.push(b);
                state.push(a);
                return null;
            }
            case Opcodes.SWAP: {
                boolean a = state.pop();
                boolean b = state.pop();
                state.push(a);
                state.push(b);
                return null;
            }
            case Opcodes.ARRAYLENGTH:
            case Opcodes.NEWARRAY:
            case Opcodes.ANEWARRAY:
            case Opcodes.CHECKCAST:
            case Opcodes.INSTANCEOF:
                state.pop();
                state.push(false);
                return null;
            case Opcodes.I2L:
            case Opcodes.I2D:
            case Opcodes.F2L:
            case Opcodes.F2D:
                state.pop();
                state.push(false);
                state.push(false);
                return null;
            case Opcodes.L2I:
            case Opcodes.L2F:
            case Opcodes.D2I:
            case Opcodes.D2F:
            case Opcodes.IALOAD:
            case Opcodes.FALOAD:
            case Opcodes.AALOAD:
            case Opcodes.BALOAD:
            case Opcodes.CALOAD:
            case Opcodes.SALOAD:
            case Opcodes.IADD:
            case Opcodes.ISUB:
            case Opcodes.IMUL:
            case Opcodes.IDIV:
            case Opcodes.IREM:
            case Opcodes.ISHL:
            case Opcodes.ISHR:
            case Opcodes.IUSHR:
            case Opcodes.IAND:
            case Opcodes.IOR:
            case Opcodes.IXOR:
            case Opcodes.FADD:
            case Opcodes.FSUB:
            case Opcodes.FMUL:
            case Opcodes.FDIV:
            case Opcodes.FREM:
            case Opcodes.FCMPL:
            case Opcodes.FCMPG:
                state.pop();
                state.pop();
                state.push(false);
                return null;
            case Opcodes.LALOAD:
            case Opcodes.DALOAD:
                state.pop();
                state.pop();
                state.push(false);
                state.push(false);
                return null;
            case Opcodes.LADD:
            case Opcodes.LSUB:
            case Opcodes.LMUL:
            case Opcodes.LDIV:
            case Opcodes.LREM:
            case Opcodes.LAND:
            case Opcodes.LOR:
            case Opcodes.LXOR:
            case Opcodes.DADD:
            case Opcodes.DSUB:
            case Opcodes.DMUL:
            case Opcodes.DDIV:
            case Opcodes.DREM:
                state.popN(4);
                state.push(false);
                state.push(false);
                return null;
            case Opcodes.LSHL:
            case Opcodes.LSHR:
            case Opcodes.LUSHR:
                state.popN(3);
                state.push(false);
                state.push(false);
                return null;
            case Opcodes.LCMP:
            case Opcodes.DCMPL:
            case Opcodes.DCMPG:
                state.popN(4);
                state.push(false);
                return null;
            case Opcodes.IASTORE:
            case Opcodes.FASTORE:
            case Opcodes.AASTORE:
            case Opcodes.BASTORE:
            case Opcodes.CASTORE:
            case Opcodes.SASTORE:
                state.popN(3);
                return null;
            case Opcodes.LASTORE:
            case Opcodes.DASTORE:
                state.popN(4);
                return null;
            case Opcodes.GETSTATIC: {
                int size = Type.getType(((FieldInsnNode) insn).desc).getSize();
                state.pushFalseN(size);
                return null;
            }
            case Opcodes.PUTSTATIC: {
                int size = Type.getType(((FieldInsnNode) insn).desc).getSize();
                state.popN(size);
                return null;
            }
            case Opcodes.GETFIELD: {
                state.pop();
                int size = Type.getType(((FieldInsnNode) insn).desc).getSize();
                state.pushFalseN(size);
                return null;
            }
            case Opcodes.PUTFIELD: {
                int size = Type.getType(((FieldInsnNode) insn).desc).getSize();
                state.popN(size + 1);
                return null;
            }
            case Opcodes.MULTIANEWARRAY: {
                state.popN(((MultiANewArrayInsnNode) insn).dims);
                state.push(false);
                return null;
            }
            case Opcodes.INVOKEDYNAMIC: {
                Type mt = Type.getMethodType(((InvokeDynamicInsnNode) insn).desc);
                state.popArgs(mt);
                state.pushFalseN(mt.getReturnType().getSize());
                return null;
            }
            case Opcodes.INVOKEVIRTUAL:
            case Opcodes.INVOKESPECIAL:
            case Opcodes.INVOKESTATIC:
            case Opcodes.INVOKEINTERFACE: {
                MethodInsnNode call = (MethodInsnNode) insn;
                Type mt = Type.getMethodType(call.desc);
                state.popArgs(mt);
                if (op != Opcodes.INVOKESTATIC) {
                    boolean receiverIsThis = state.pop();
                    if (op == Opcodes.INVOKESPECIAL && "<init>".equals(call.name) && receiverIsThis) {
                        return call;
                    }
                }
                state.pushFalseN(mt.getReturnType().getSize());
                return null;
            }
            default:
                throw new IllegalStateException("Unsupported opcode in constructor analysis: " + op);
        }
    }

    private static final class FrameState {
        boolean[] locals;
        final List<Boolean> stack;

        FrameState(boolean[] locals, List<Boolean> stack) {
            this.locals = locals;
            this.stack = stack;
        }

        FrameState copy() {
            return new FrameState(Arrays.copyOf(locals, locals.length), new ArrayList<>(stack));
        }

        void setLocal(int index, boolean val) {
            if (index >= locals.length) {
                locals = Arrays.copyOf(locals, index + 1);
            }
            locals[index] = val;
        }

        void push(boolean val) {
            stack.add(val);
        }

        void pushFalseN(int count) {
            for (int i = 0; i < count; i++) {
                stack.add(false);
            }
        }

        boolean pop() {
            if (stack.isEmpty()) {
                return false;
            }
            return stack.remove(stack.size() - 1);
        }

        void popN(int count) {
            for (int i = 0; i < count; i++) {
                pop();
            }
        }

        void popArgs(Type methodType) {
            Type[] args = methodType.getArgumentTypes();
            for (int i = args.length - 1; i >= 0; i--) {
                popN(args[i].getSize());
            }
        }
    }

    private static void validateStateless(ClassNode source) {
        for (FieldNode field : source.fields) {
            if (!isCompileConstant(field)) {
                throw new IllegalStateException("Patch "
                        + source.name
                        + " declares non-constant field "
                        + field.name
                        + " : "
                        + field.desc
                        + "; move state to runtime");
            }
        }
        for (MethodNode method : source.methods) {
            if ("<clinit>".equals(method.name) && !isEmptyClinit(method)) {
                throw new IllegalStateException("Patch "
                        + source.name
                        + " declares a non-empty <clinit>; move static initialization to"
                        + " runtime");
            }
        }
    }

    private static boolean isCompileConstant(FieldNode f) {
        return (f.access & Opcodes.ACC_STATIC) != 0
                && (f.access & Opcodes.ACC_FINAL) != 0
                && f.value != null
                && ("Z".equals(f.desc)
                        || "B".equals(f.desc)
                        || "C".equals(f.desc)
                        || "S".equals(f.desc)
                        || "I".equals(f.desc)
                        || "J".equals(f.desc)
                        || "F".equals(f.desc)
                        || "D".equals(f.desc)
                        || "Ljava/lang/String;".equals(f.desc));
    }

    private static boolean isEmptyClinit(MethodNode clinit) {
        for (AbstractInsnNode insn : clinit.instructions) {
            int op = insn.getOpcode();
            if (op >= 0 && op != Opcodes.RETURN) {
                return false;
            }
        }
        return true;
    }

    private static @Nullable String findPatchTarget(@Nullable List<AnnotationNode> annotations) {
        if (annotations == null) {
            return null;
        }
        for (AnnotationNode annotation : annotations) {
            if (!PATCH_DESC.equals(annotation.desc) || annotation.values == null) {
                continue;
            }
            for (int i = 0; i + 1 < annotation.values.size(); i += 2) {
                if ("value".equals(annotation.values.get(i))) {
                    Object value = annotation.values.get(i + 1);
                    if (value instanceof Type) {
                        return ((Type) value).getInternalName();
                    }
                    if (value instanceof String) {
                        return ((String) value).replace('.', '/');
                    }
                }
            }
        }
        return null;
    }

    private static Map<String, String> manglePrivateAndSyntheticMembers(ClassNode source) {
        Map<String, String> renames = new HashMap<>();
        String ownerTag = source.name.replace('/', '$');
        int counter = 0;
        for (MethodNode method : source.methods) {
            if (!method.name.startsWith("<") && (method.access & (Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC)) != 0) {
                renames.put(
                        method.name + method.desc,
                        MANGLED_PREFIX + ownerTag + '$' + sanitizeName(method.name) + '$' + counter++);
            }
        }
        for (FieldNode field : source.fields) {
            if ((field.access & (Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC)) != 0) {
                renames.put(
                        field.name + ":" + field.desc,
                        MANGLED_PREFIX + ownerTag + '$' + sanitizeName(field.name) + '$' + counter++);
            }
        }
        if (renames.isEmpty()) {
            return renames;
        }
        for (MethodNode method : source.methods) {
            String renamed = renames.get(method.name + method.desc);
            if (renamed != null) {
                method.name = renamed;
            }
            rewriteMangledCallSites(method, renames, source.name);
        }
        for (FieldNode field : source.fields) {
            String renamed = renames.get(field.name + ":" + field.desc);
            if (renamed != null) {
                field.name = renamed;
            }
        }
        return renames;
    }

    private static String sanitizeName(String name) {
        return name.replace('$', '_');
    }

    private static void rewriteMangledCallSites(MethodNode method, Map<String, String> renames, String selfName) {
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode) insn;
                if (call.owner.equals(selfName)) {
                    String renamed = renames.get(call.name + call.desc);
                    if (renamed != null) {
                        call.name = renamed;
                    }
                }
            } else if (insn instanceof FieldInsnNode) {
                FieldInsnNode access = (FieldInsnNode) insn;
                if (access.owner.equals(selfName)) {
                    String renamed = renames.get(access.name + ":" + access.desc);
                    if (renamed != null) {
                        access.name = renamed;
                    }
                }
            } else if (insn instanceof InvokeDynamicInsnNode) {
                Object[] args = ((InvokeDynamicInsnNode) insn).bsmArgs;
                if (args != null) {
                    for (int i = 0; i < args.length; i++) {
                        if (args[i] instanceof Handle) {
                            args[i] = renameHandle((Handle) args[i], renames, selfName);
                        }
                    }
                }
            } else if (insn instanceof LdcInsnNode) {
                LdcInsnNode ldc = (LdcInsnNode) insn;
                if (ldc.cst instanceof Handle) {
                    ldc.cst = renameHandle((Handle) ldc.cst, renames, selfName);
                }
            }
        }
    }

    private static Handle renameHandle(Handle handle, Map<String, String> renames, String selfName) {
        if (!handle.getOwner().equals(selfName)) {
            return handle;
        }
        String renamed = renames.get(handle.getName() + handle.getDesc());
        if (renamed == null) {
            renamed = renames.get(handle.getName() + ":" + handle.getDesc());
        }
        if (renamed == null) {
            return handle;
        }
        return new Handle(handle.getTag(), handle.getOwner(), renamed, handle.getDesc(), handle.isInterface());
    }

    private static void markSuperCalls(ClassNode source) {
        String sourceSuper = source.superName != null ? source.superName : JAVA_LANG_OBJECT;
        for (MethodNode method : source.methods) {
            if ("<clinit>".equals(method.name)) {
                continue;
            }
            if ("<init>".equals(method.name)) {
                if (!hasAnnotation(method.invisibleAnnotations, PATCH_CTOR_DESC)) {
                    continue;
                }
                MethodInsnNode delegation = findDelegationInit(method);
                if (delegation == null) {
                    throw new IllegalStateException("@PatchConstructor "
                            + source.name
                            + "."
                            + method.name
                            + method.desc
                            + " has no delegation <init> on uninitializedThis");
                }
                if (sourceSuper.equals(delegation.owner)) {
                    delegation.owner = SUPER_SENTINEL;
                }
            }
            for (AbstractInsnNode insn : method.instructions) {
                if (insn instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) insn;
                    if (call.getOpcode() == Opcodes.INVOKESPECIAL
                            && !"<init>".equals(call.name)
                            && sourceSuper.equals(call.owner)) {
                        call.owner = SUPER_SENTINEL;
                    }
                }
            }
        }
    }

    private static void restoreNonInitSuperCalls(MethodNode method, String targetSuperName) {
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode) insn;
                if (call.getOpcode() == Opcodes.INVOKESPECIAL
                        && !"<init>".equals(call.name)
                        && SUPER_SENTINEL.equals(call.owner)) {
                    call.owner = targetSuperName;
                }
            }
        }
    }

    private static boolean retargetConstructor(
            MethodNode ctor,
            String targetName,
            String targetSuperName,
            BiPredicate<String, String> superConstructorExists) {
        MethodInsnNode delegation = findDelegationInit(ctor);
        if (delegation == null) {
            return false;
        }
        if (delegation.owner.equals(targetName)) {
            return true;
        }
        if (delegation.owner.equals(SUPER_SENTINEL)) {
            delegation.owner = targetSuperName;
        }
        return delegation.owner.equals(targetSuperName)
                && superConstructorExists.test(targetSuperName, delegation.desc);
    }

    private static boolean loaderSuperHasConstructor(
            @Nullable ClassLoader loader, String superInternalName, String desc) {
        if (JAVA_LANG_OBJECT.equals(superInternalName)) {
            return "()V".equals(desc);
        }
        ClassLoader effective = loader != null ? loader : ClassLoader.getSystemClassLoader();
        try (InputStream in = effective.getResourceAsStream(superInternalName + ".class")) {
            if (in == null) {
                return false;
            }
            ClassNode superNode = new ClassNode();
            new ClassReader(readAll(in))
                    .accept(superNode, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            for (MethodNode method : superNode.methods) {
                if ("<init>".equals(method.name) && desc.equals(method.desc)) {
                    return true;
                }
            }
            return false;
        } catch (IOException e) {
            return false;
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(4096);
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static boolean isPublicApiMember(int access) {
        return (access & (Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED)) != 0 && (access & Opcodes.ACC_SYNTHETIC) == 0;
    }

    private static List<AnnotationNode> addVersionAnnotationIfAbsent(
            @Nullable List<AnnotationNode> annotations, String desc, List<String> versions) {
        List<AnnotationNode> list = annotations != null ? annotations : new ArrayList<>();
        if (hasAnnotation(list, desc)) {
            return list;
        }
        TreeSet<String> sortedUnique = new TreeSet<>(versions);
        AnnotationNode node = new AnnotationNode(desc);
        node.values = new ArrayList<>(Arrays.asList("value", new ArrayList<>(sortedUnique)));
        list.add(node);
        return list;
    }

    @Contract("null, _ -> false")
    private static boolean hasAnnotation(@Nullable List<AnnotationNode> annotations, String desc) {
        if (annotations == null) {
            return false;
        }
        for (AnnotationNode annotation : annotations) {
            if (desc.equals(annotation.desc)) {
                return true;
            }
        }
        return false;
    }

    @Contract("null, _ -> false")
    private static boolean removeAnnotation(@Nullable List<AnnotationNode> annotations, String desc) {
        if (annotations == null) {
            return false;
        }
        boolean removed = false;
        for (Iterator<AnnotationNode> it = annotations.iterator(); it.hasNext(); ) {
            if (desc.equals(it.next().desc)) {
                it.remove();
                removed = true;
            }
        }
        return removed;
    }

    private static void stripMergeAnnotations(@Nullable List<AnnotationNode> annotations) {
        if (annotations == null) {
            return;
        }
        annotations.removeIf(
                a -> PATCH_DESC.equals(a.desc) || REPLACE_DESC.equals(a.desc) || PATCH_CTOR_DESC.equals(a.desc));
    }
}
