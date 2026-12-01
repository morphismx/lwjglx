package net.morphismmc.lwjglx.api;

import net.morphismmc.lwjglx.patchtool.PatchApplier;
import org.jetbrains.annotations.Contract;
import org.jspecify.annotations.Nullable;

/**
 * Classloader-level bytecode transformer entry point for hosts.
 *
 * <p>Hosts must install this transformer upstream of Mixin, AccessTransformer, and any ASM CoreMod
 * so downstream transformers observe the merged LWJGL 2/3 bytecode.
 */
public final class LWJGLXTransformer {

    private static final String LWJGL_PREFIX = "org/lwjgl/";

    private static final class DefaultApplierHolder {
        static final PatchApplier INSTANCE = PatchApplier.fromClassLoader(LWJGLXTransformer.class.getClassLoader());
    }

    private LWJGLXTransformer() {}

    /** Returns {@code true} in O(1) without allocations when {@code internalName} has a patch. */
    @Contract("null -> false")
    public static boolean handles(@Nullable String internalName) {
        return internalName != null
                && internalName.startsWith(LWJGL_PREFIX)
                && DefaultApplierHolder.INSTANCE.handles(internalName);
    }

    /** Applies the pre-baked patch for {@code internalName}, returning {@code classBytes} if none. */
    public static byte[] transform(String internalName, byte[] classBytes) {
        return transform(internalName, classBytes, null);
    }

    /**
     * Applies the pre-baked patch for {@code internalName} using {@code targetLoader} to resolve
     * target superclass constructors when needed.
     */
    public static byte[] transform(String internalName, byte[] classBytes, @Nullable ClassLoader targetLoader) {
        if (!internalName.startsWith(LWJGL_PREFIX)) {
            return classBytes;
        }
        return DefaultApplierHolder.INSTANCE.apply(internalName, classBytes, targetLoader);
    }

    /** Prefix-filtered check against an explicit {@link PatchApplier}. */
    @Contract("_, null -> false")
    public static boolean handles(PatchApplier applier, @Nullable String internalName) {
        return internalName != null && internalName.startsWith(LWJGL_PREFIX) && applier.handles(internalName);
    }

    /** Prefix-filtered transformation using an explicit {@link PatchApplier}. */
    public static byte[] transform(
            PatchApplier applier, String internalName, byte[] classBytes, @Nullable ClassLoader targetLoader) {
        if (!internalName.startsWith(LWJGL_PREFIX)) {
            return classBytes;
        }
        return applier.apply(internalName, classBytes, targetLoader);
    }
}
