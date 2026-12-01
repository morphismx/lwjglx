package org.lwjgl;

import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.CharBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.nio.ShortBuffer;
import java.nio.charset.StandardCharsets;

public final class MemoryUtil {

    private MemoryUtil() {}

    public static long getAddress0(Buffer buffer) {
        return org.lwjgl.system.MemoryUtil.memAddress0(buffer);
    }

    public static long getAddress0Safe(Buffer buffer) {
        return buffer == null ? 0L : org.lwjgl.system.MemoryUtil.memAddress0(buffer);
    }

    public static long getAddress0(PointerBuffer buffer) {
        return buffer.address0();
    }

    public static long getAddress0Safe(PointerBuffer buffer) {
        return buffer == null ? 0L : buffer.address0();
    }

    public static long getAddress(ByteBuffer buffer) {
        return org.lwjgl.system.MemoryUtil.memAddress(buffer);
    }

    public static long getAddress(ByteBuffer buffer, int position) {
        return org.lwjgl.system.MemoryUtil.memAddress(buffer, position);
    }

    public static long getAddress(ShortBuffer buffer) {
        return org.lwjgl.system.MemoryUtil.memAddress(buffer);
    }

    public static long getAddress(ShortBuffer buffer, int position) {
        return org.lwjgl.system.MemoryUtil.memAddress(buffer, position);
    }

    public static long getAddress(CharBuffer buffer) {
        return org.lwjgl.system.MemoryUtil.memAddress(buffer);
    }

    public static long getAddress(CharBuffer buffer, int position) {
        return org.lwjgl.system.MemoryUtil.memAddress(buffer, position);
    }

    public static long getAddress(IntBuffer buffer) {
        return org.lwjgl.system.MemoryUtil.memAddress(buffer);
    }

    public static long getAddress(IntBuffer buffer, int position) {
        return org.lwjgl.system.MemoryUtil.memAddress(buffer, position);
    }

    public static long getAddress(FloatBuffer buffer) {
        return org.lwjgl.system.MemoryUtil.memAddress(buffer);
    }

    public static long getAddress(FloatBuffer buffer, int position) {
        return org.lwjgl.system.MemoryUtil.memAddress(buffer, position);
    }

    public static long getAddress(LongBuffer buffer) {
        return org.lwjgl.system.MemoryUtil.memAddress(buffer);
    }

    public static long getAddress(LongBuffer buffer, int position) {
        return org.lwjgl.system.MemoryUtil.memAddress(buffer, position);
    }

    public static long getAddress(DoubleBuffer buffer) {
        return org.lwjgl.system.MemoryUtil.memAddress(buffer);
    }

    public static long getAddress(DoubleBuffer buffer, int position) {
        return org.lwjgl.system.MemoryUtil.memAddress(buffer, position);
    }

    public static long getAddress(PointerBuffer buffer) {
        return org.lwjgl.system.MemoryUtil.memAddress(buffer);
    }

    public static long getAddress(PointerBuffer buffer, int position) {
        return buffer.address(position);
    }

    public static long getAddressSafe(ByteBuffer buffer) {
        return org.lwjgl.system.MemoryUtil.memAddressSafe(buffer);
    }

    public static long getAddressSafe(ByteBuffer buffer, int position) {
        return buffer == null ? 0L : org.lwjgl.system.MemoryUtil.memAddress(buffer, position);
    }

    public static long getAddressSafe(ShortBuffer buffer) {
        return org.lwjgl.system.MemoryUtil.memAddressSafe(buffer);
    }

    public static long getAddressSafe(ShortBuffer buffer, int position) {
        return buffer == null ? 0L : org.lwjgl.system.MemoryUtil.memAddress(buffer, position);
    }

    public static long getAddressSafe(CharBuffer buffer) {
        return org.lwjgl.system.MemoryUtil.memAddressSafe(buffer);
    }

    public static long getAddressSafe(CharBuffer buffer, int position) {
        return buffer == null ? 0L : org.lwjgl.system.MemoryUtil.memAddress(buffer, position);
    }

    public static long getAddressSafe(IntBuffer buffer) {
        return org.lwjgl.system.MemoryUtil.memAddressSafe(buffer);
    }

    public static long getAddressSafe(IntBuffer buffer, int position) {
        return buffer == null ? 0L : org.lwjgl.system.MemoryUtil.memAddress(buffer, position);
    }

    public static long getAddressSafe(FloatBuffer buffer) {
        return org.lwjgl.system.MemoryUtil.memAddressSafe(buffer);
    }

    public static long getAddressSafe(FloatBuffer buffer, int position) {
        return buffer == null ? 0L : org.lwjgl.system.MemoryUtil.memAddress(buffer, position);
    }

    public static long getAddressSafe(LongBuffer buffer) {
        return org.lwjgl.system.MemoryUtil.memAddressSafe(buffer);
    }

    public static long getAddressSafe(LongBuffer buffer, int position) {
        return buffer == null ? 0L : org.lwjgl.system.MemoryUtil.memAddress(buffer, position);
    }

    public static long getAddressSafe(DoubleBuffer buffer) {
        return org.lwjgl.system.MemoryUtil.memAddressSafe(buffer);
    }

    public static long getAddressSafe(DoubleBuffer buffer, int position) {
        return buffer == null ? 0L : org.lwjgl.system.MemoryUtil.memAddress(buffer, position);
    }

    public static long getAddressSafe(PointerBuffer buffer) {
        return org.lwjgl.system.MemoryUtil.memAddressSafe(buffer);
    }

    public static long getAddressSafe(PointerBuffer buffer, int position) {
        return buffer == null ? 0L : buffer.address(position);
    }

    public static ByteBuffer encodeASCII(CharSequence text) {
        if (text == null) {
            return null;
        }
        int len = text.length();
        ByteBuffer buf = ByteBuffer.allocateDirect(len + 1).order(ByteOrder.nativeOrder());
        for (int i = 0; i < len; i++) {
            buf.put((byte) text.charAt(i));
        }
        buf.put((byte) 0);
        buf.flip();
        return buf;
    }

    public static ByteBuffer encodeUTF8(CharSequence text) {
        if (text == null) {
            return null;
        }
        byte[] bytes = text.toString().getBytes(StandardCharsets.UTF_8);
        ByteBuffer buf = ByteBuffer.allocateDirect(bytes.length + 1).order(ByteOrder.nativeOrder());
        buf.put(bytes);
        buf.put((byte) 0);
        buf.flip();
        return buf;
    }

    public static ByteBuffer encodeUTF16(CharSequence text) {
        if (text == null) {
            return null;
        }
        int len = text.length();
        ByteBuffer buf = ByteBuffer.allocateDirect((len + 1) * 2).order(ByteOrder.nativeOrder());
        for (int i = 0; i < len; i++) {
            buf.putChar(text.charAt(i));
        }
        buf.putChar('\0');
        buf.flip();
        return buf;
    }

    public static String decodeASCII(ByteBuffer buffer) {
        if (buffer == null) {
            return null;
        }
        return org.lwjgl.system.MemoryUtil.memASCII(buffer);
    }

    public static String decodeUTF8(ByteBuffer buffer) {
        if (buffer == null) {
            return null;
        }
        return org.lwjgl.system.MemoryUtil.memUTF8(buffer);
    }

    public static String decodeUTF16(ByteBuffer buffer) {
        if (buffer == null) {
            return null;
        }
        return org.lwjgl.system.MemoryUtil.memUTF16(buffer);
    }
}
