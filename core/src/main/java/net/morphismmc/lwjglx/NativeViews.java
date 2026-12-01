package net.morphismmc.lwjglx;

import java.nio.ByteBuffer;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;

/** Safe native memory view helpers used by generated delegating methods and manual patches. */
public final class NativeViews {

    private NativeViews() {}

    /**
     * Wraps a native memory region as a direct {@link ByteBuffer}, returning {@code null} when
     * {@code address == 0L}.
     */
    public static @Nullable ByteBuffer byteBufferSafe(long address, long length) {
        if (address == 0L) {
            return null;
        }
        return MemoryUtil.memByteBuffer(address, checkLength(length));
    }

    /** Wraps a non-null native memory region as a direct {@link ByteBuffer}. */
    public static ByteBuffer byteBuffer(long address, long length) {
        if (address == 0L) {
            throw new IllegalStateException("Native buffer address is NULL");
        }
        return MemoryUtil.memByteBuffer(address, checkLength(length));
    }

    private static int checkLength(long length) {
        if (length < 0L || length > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid native buffer length: " + length);
        }
        return (int) length;
    }
}
