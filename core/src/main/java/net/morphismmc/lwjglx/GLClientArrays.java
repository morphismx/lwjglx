package net.morphismmc.lwjglx;

import java.nio.Buffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Thread-local retention table keeping client-side OpenGL vertex array {@link Buffer} references
 * alive across deferred draw calls so direct-buffer cleaners cannot free native memory prematurely.
 */
public final class GLClientArrays {

    private static final int INITIAL_SLOTS = 16;

    private static final ThreadLocal<@Nullable Buffer[]> SLOTS =
            ThreadLocal.withInitial(() -> new @Nullable Buffer[INITIAL_SLOTS]);

    private static final ThreadLocal<Map<Integer, Buffer>> VERTEX_ATTRIBS = ThreadLocal.withInitial(HashMap::new);

    private GLClientArrays() {}

    public static void keep(int slot, @Nullable Buffer buffer) {
        if (slot < 0) {
            throw new IllegalArgumentException("slot must be >= 0: " + slot);
        }
        @Nullable Buffer[] arr = SLOTS.get();
        if (slot >= arr.length) {
            int nextSize = Math.max(slot + 1, arr.length * 2);
            arr = Arrays.copyOf(arr, nextSize);
            SLOTS.set(arr);
        }
        arr[slot] = buffer;
    }

    public static @Nullable Buffer get(int slot) {
        if (slot < 0) {
            throw new IllegalArgumentException("slot must be >= 0: " + slot);
        }
        @Nullable Buffer[] arr = SLOTS.get();
        return slot < arr.length ? arr[slot] : null;
    }

    public static void keepVertexAttrib(int index, @Nullable Buffer buffer) {
        Map<Integer, Buffer> map = VERTEX_ATTRIBS.get();
        if (buffer == null) {
            map.remove(index);
        } else {
            map.put(index, buffer);
        }
    }

    public static @Nullable Buffer getVertexAttrib(int index) {
        return VERTEX_ATTRIBS.get().get(index);
    }

    public static void clear() {
        SLOTS.remove();
        VERTEX_ATTRIBS.remove();
    }
}
