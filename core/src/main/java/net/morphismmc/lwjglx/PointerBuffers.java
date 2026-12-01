package net.morphismmc.lwjglx;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.jspecify.annotations.Nullable;
import org.lwjgl.BufferUtils;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.Pointer;

/**
 * Runtime support for {@link PointerBuffer} address extraction, direct allocation, and backing
 * {@link ByteBuffer} views used by generated delegates and {@code PointerBufferPatch}.
 */
public final class PointerBuffers {

    private PointerBuffers() {}

    public static long address(PointerBuffer buffer) {
        return MemoryUtil.memAddress(buffer);
    }

    public static long addressSafe(@Nullable PointerBuffer buffer) {
        return MemoryUtil.memAddressSafe(buffer);
    }

    public static ByteBuffer allocate(int capacity) {
        if (capacity < 0) {
            throw new IllegalArgumentException("PointerBuffer capacity must be >= 0: " + capacity);
        }
        return BufferUtils.createByteBuffer(Math.multiplyExact(capacity, Pointer.POINTER_SIZE));
    }

    public static ByteBuffer requireDirect(@Nullable ByteBuffer source) {
        if (source == null) {
            throw new IllegalArgumentException("ByteBuffer source must not be null");
        }
        if (!source.isDirect()) {
            throw new IllegalArgumentException("ByteBuffer source must be direct");
        }
        return source;
    }

    public static long currentAddress(@Nullable ByteBuffer source) {
        return MemoryUtil.memAddress(requireDirect(source));
    }

    public static int pointerCount(@Nullable ByteBuffer source) {
        ByteBuffer direct = requireDirect(source);
        int remaining = direct.remaining();
        if (Pointer.POINTER_SIZE == 8 && (remaining & 7) != 0) {
            throw new IllegalArgumentException(
                    "Remaining bytes (" + remaining + ") must be a multiple of pointer size (8)");
        }
        if (Pointer.POINTER_SIZE == 4 && (remaining & 3) != 0) {
            throw new IllegalArgumentException(
                    "Remaining bytes (" + remaining + ") must be a multiple of pointer size (4)");
        }
        return remaining >> Pointer.POINTER_SHIFT;
    }

    public static ByteBuffer backingByteBuffer(PointerBuffer buffer) {
        int byteCapacity = Math.multiplyExact(buffer.capacity(), Pointer.POINTER_SIZE);
        ByteBuffer view = MemoryUtil.memByteBuffer(buffer.address0(), byteCapacity);
        view.order(ByteOrder.nativeOrder());
        view.limit(buffer.limit() * Pointer.POINTER_SIZE);
        view.position(buffer.position() * Pointer.POINTER_SIZE);
        return view;
    }
}
