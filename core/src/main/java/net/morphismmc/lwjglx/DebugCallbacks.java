package net.morphismmc.lwjglx;

import java.util.WeakHashMap;
import org.jspecify.annotations.Nullable;
import org.lwjgl.opengl.GL;

/**
 * Retains strong references to active OpenGL debug callback wrappers per OpenGL context so GC does
 * not collect the underlying native closure while the driver holds its function pointer.
 */
public final class DebugCallbacks {

    public static final int SLOT_KHR = 0;
    public static final int SLOT_ARB = 1;
    public static final int SLOT_AMD = 2;
    private static final int SLOT_COUNT = 3;

    private static final Object FALLBACK_CONTEXT_KEY = new Object();
    private static final WeakHashMap<Object, @Nullable Object[]> BY_CONTEXT = new WeakHashMap<>();

    private DebugCallbacks() {}

    public static void set(int slot, @Nullable Object callback) {
        checkSlot(slot);
        Object key = currentContextKey();
        synchronized (BY_CONTEXT) {
            @Nullable Object[] slots = BY_CONTEXT.get(key);
            if (slots == null) {
                if (callback == null) {
                    return;
                }
                slots = new @Nullable Object[SLOT_COUNT];
                BY_CONTEXT.put(key, slots);
            }
            slots[slot] = callback;
        }
    }

    public static @Nullable Object get(int slot) {
        checkSlot(slot);
        Object key = currentContextKey();
        synchronized (BY_CONTEXT) {
            @Nullable Object[] slots = BY_CONTEXT.get(key);
            return slots == null ? null : slots[slot];
        }
    }

    public static void clearCurrentContext() {
        Object key = currentContextKey();
        synchronized (BY_CONTEXT) {
            BY_CONTEXT.remove(key);
        }
    }

    public static void clearAll() {
        synchronized (BY_CONTEXT) {
            BY_CONTEXT.clear();
        }
    }

    private static void checkSlot(int slot) {
        if (slot < 0 || slot >= SLOT_COUNT) {
            throw new IllegalArgumentException("Invalid debug callback slot: " + slot);
        }
    }

    private static Object currentContextKey() {
        try {
            Object caps = GL.getCapabilities();
            return caps != null ? caps : FALLBACK_CONTEXT_KEY;
        } catch (IllegalStateException | UnsatisfiedLinkError | NoClassDefFoundError ignored) {
            return FALLBACK_CONTEXT_KEY;
        }
    }
}
