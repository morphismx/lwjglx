package net.morphismmc.lwjglx.patchtool;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.RecordComponentVisitor;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;

/** Class-level merge stamp codec and O(1) header-only idempotency gate using {@link PatchStamp}. */
public final class StampCodec {

    public static final String STAMP_DESC = Type.getDescriptor(PatchStamp.class);
    public static final String VALUE_ELEMENT = "value";

    public enum MergeState {
        UNSTAMPED,
        MERGED,
        STALE
    }

    private static final class AbortScan extends RuntimeException {
        private static final long serialVersionUID = 1L;

        @Override
        public Throwable fillInStackTrace() {
            return this;
        }
    }

    private StampCodec() {}

    public static String sha256Hex(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Checks class-level merge state in O(1) by halting immediately after class annotations. */
    public static MergeState check(byte[] classBytes, String expectedDigest) {
        String recorded = readStamp(classBytes);
        if (recorded == null) {
            return MergeState.UNSTAMPED;
        }
        return Objects.equals(recorded, expectedDigest) ? MergeState.MERGED : MergeState.STALE;
    }

    public static @Nullable String readStamp(byte[] classBytes) {
        String @Nullable [] found = new String[1];
        ClassReader reader = new ClassReader(classBytes);
        try {
            reader.accept(
                    new ClassVisitor(Opcodes.ASM9) {
                        @Override
                        public @Nullable AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                            if (visible || !STAMP_DESC.equals(descriptor)) {
                                return null;
                            }
                            return new AnnotationVisitor(Opcodes.ASM9) {
                                @Override
                                public void visit(@Nullable String name, Object value) {
                                    if (VALUE_ELEMENT.equals(name) && value instanceof String) {
                                        found[0] = (String) value;
                                    }
                                }

                                @Override
                                public void visitEnd() {
                                    throw new AbortScan();
                                }
                            };
                        }

                        @Override
                        public RecordComponentVisitor visitRecordComponent(
                                String name, String descriptor, @Nullable String signature) {
                            throw new AbortScan();
                        }

                        @Override
                        public FieldVisitor visitField(
                                int access,
                                String name,
                                String descriptor,
                                @Nullable String signature,
                                @Nullable Object value) {
                            throw new AbortScan();
                        }

                        @Override
                        public MethodVisitor visitMethod(
                                int access,
                                String name,
                                String descriptor,
                                @Nullable String signature,
                                String @Nullable [] exceptions) {
                            throw new AbortScan();
                        }

                        @Override
                        public void visitEnd() {
                            throw new AbortScan();
                        }
                    },
                    ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        } catch (AbortScan ignored) {
            // Expected early-abort immediately after class-header annotations.
        }
        return found[0];
    }

    public static void stampClass(ClassNode targetNode, String digest) {
        if (targetNode.invisibleAnnotations == null) {
            targetNode.invisibleAnnotations = new ArrayList<>();
        } else {
            targetNode.invisibleAnnotations.removeIf(a -> STAMP_DESC.equals(a.desc));
        }
        AnnotationNode marker = new AnnotationNode(STAMP_DESC);
        marker.values = new ArrayList<>(Arrays.asList(VALUE_ELEMENT, digest));
        targetNode.invisibleAnnotations.add(marker);
    }
}
