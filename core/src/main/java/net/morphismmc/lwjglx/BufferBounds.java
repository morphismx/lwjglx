package net.morphismmc.lwjglx;

import java.nio.Buffer;
import org.jspecify.annotations.Nullable;
import org.lwjgl.PointerBuffer;

/**
 * Pre-call buffer bounds and directness checks emitted by {@code DelegatingMethodEmitter} for
 * {@code CallGuard.BufferBounds}.
 */
public final class BufferBounds {

    private BufferBounds() {}

    public static void check(@Nullable Buffer buffer, int minRemaining) {
        if (buffer == null) {
            throw new IllegalArgumentException("Buffer must not be null");
        }
        if (buffer.remaining() < minRemaining) {
            throw new IllegalArgumentException("Number of remaining buffer elements is "
                    + buffer.remaining()
                    + ", must be at least "
                    + minRemaining);
        }
        if (!buffer.isDirect()) {
            throw new IllegalArgumentException("Buffer must be direct");
        }
    }

    public static void checkSafe(@Nullable Buffer buffer, int minRemaining) {
        if (buffer != null) {
            check(buffer, minRemaining);
        }
    }

    public static void check(@Nullable PointerBuffer buffer, int minRemaining) {
        if (buffer == null) {
            throw new IllegalArgumentException("PointerBuffer must not be null");
        }
        if (buffer.remaining() < minRemaining) {
            throw new IllegalArgumentException("Number of remaining PointerBuffer elements is "
                    + buffer.remaining()
                    + ", must be at least "
                    + minRemaining);
        }
    }

    public static void checkSafe(@Nullable PointerBuffer buffer, int minRemaining) {
        if (buffer != null) {
            check(buffer, minRemaining);
        }
    }
}
