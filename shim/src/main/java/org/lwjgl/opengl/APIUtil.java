package org.lwjgl.opengl;

import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import org.lwjgl.BufferUtils;
import org.lwjgl.system.MemoryUtil;

final class APIUtil {

    private static final int INITIAL_BUFFER_SIZE = 256;
    private static final int INITIAL_LENGTHS_SIZE = 4;
    private static final int BUFFERS_SIZE = 32;

    private static final class Scratch {
        ByteBuffer buffer = BufferUtils.createByteBuffer(INITIAL_BUFFER_SIZE);
        IntBuffer lengths = BufferUtils.createIntBuffer(INITIAL_LENGTHS_SIZE);
        final IntBuffer ints = BufferUtils.createIntBuffer(BUFFERS_SIZE);
        final LongBuffer longs = BufferUtils.createLongBuffer(BUFFERS_SIZE);
        final FloatBuffer floats = BufferUtils.createFloatBuffer(BUFFERS_SIZE);
        final DoubleBuffer doubles = BufferUtils.createDoubleBuffer(BUFFERS_SIZE);
    }

    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    private APIUtil() {}

    static ByteBuffer getBufferByte(ContextCapabilities caps, int size) {
        Scratch s = SCRATCH.get();
        ByteBuffer buf = s.buffer;
        if (buf.capacity() < size) {
            int nextSize = buf.capacity() << 1;
            while (nextSize < size) {
                nextSize <<= 1;
            }
            buf = BufferUtils.createByteBuffer(nextSize);
            s.buffer = buf;
        } else {
            buf.clear();
        }
        return buf;
    }

    private static ByteBuffer getBufferByteOffset(int size) {
        Scratch s = SCRATCH.get();
        ByteBuffer buf = s.buffer;
        if (buf.capacity() < size) {
            int nextSize = buf.capacity() << 1;
            while (nextSize < size) {
                nextSize <<= 1;
            }
            ByteBuffer next = BufferUtils.createByteBuffer(nextSize);
            buf.flip();
            next.put(buf);
            s.buffer = next;
            return next;
        }
        buf.position(buf.limit());
        buf.limit(buf.capacity());
        return buf;
    }

    static IntBuffer getBufferInt(ContextCapabilities caps) {
        IntBuffer buf = SCRATCH.get().ints;
        buf.clear();
        return buf;
    }

    static LongBuffer getBufferLong(ContextCapabilities caps) {
        LongBuffer buf = SCRATCH.get().longs;
        buf.clear();
        return buf;
    }

    static FloatBuffer getBufferFloat(ContextCapabilities caps) {
        FloatBuffer buf = SCRATCH.get().floats;
        buf.clear();
        return buf;
    }

    static DoubleBuffer getBufferDouble(ContextCapabilities caps) {
        DoubleBuffer buf = SCRATCH.get().doubles;
        buf.clear();
        return buf;
    }

    static IntBuffer getLengths(ContextCapabilities caps) {
        return getLengths(caps, 1);
    }

    static IntBuffer getLengths(ContextCapabilities caps, int size) {
        Scratch s = SCRATCH.get();
        IntBuffer buf = s.lengths;
        if (buf.capacity() < size) {
            int nextSize = buf.capacity();
            while (nextSize < size) {
                nextSize <<= 1;
            }
            buf = BufferUtils.createIntBuffer(nextSize);
            s.lengths = buf;
        } else {
            buf.clear();
        }
        return buf;
    }

    private static ByteBuffer encode(ByteBuffer buffer, CharSequence string) {
        for (int i = 0; i < string.length(); i++) {
            char c = string.charAt(i);
            buffer.put(c == '\u0080' ? (byte) 0x80 : (byte) c);
        }
        return buffer;
    }

    static String getString(ContextCapabilities caps, ByteBuffer buffer) {
        int len = buffer.remaining();
        char[] chars = new char[len];
        for (int i = 0; i < len; i++) {
            chars[i] = (char) (buffer.get(buffer.position() + i) & 0xFF);
        }
        return new String(chars);
    }

    static long getBuffer(ContextCapabilities caps, CharSequence string) {
        ByteBuffer buf = encode(getBufferByte(caps, string.length()), string);
        buf.flip();
        return MemoryUtil.memAddress0(buf);
    }

    static long getBuffer(ContextCapabilities caps, CharSequence string, int offset) {
        ByteBuffer buf = encode(getBufferByteOffset(offset + string.length()), string);
        buf.flip();
        return MemoryUtil.memAddress(buf);
    }

    static long getBufferNT(ContextCapabilities caps, CharSequence string) {
        ByteBuffer buf = encode(getBufferByte(caps, string.length() + 1), string);
        buf.put((byte) 0);
        buf.flip();
        return MemoryUtil.memAddress0(buf);
    }

    static int getTotalLength(CharSequence[] strings) {
        int length = 0;
        for (CharSequence string : strings) {
            length += string.length();
        }
        return length;
    }

    static long getBuffer(ContextCapabilities caps, CharSequence[] strings) {
        ByteBuffer buf = getBufferByte(caps, getTotalLength(strings));
        for (CharSequence string : strings) {
            encode(buf, string);
        }
        buf.flip();
        return MemoryUtil.memAddress0(buf);
    }

    static long getBufferNT(ContextCapabilities caps, CharSequence[] strings) {
        ByteBuffer buf = getBufferByte(caps, getTotalLength(strings) + strings.length);
        for (CharSequence string : strings) {
            encode(buf, string);
            buf.put((byte) 0);
        }
        buf.flip();
        return MemoryUtil.memAddress0(buf);
    }

    static long getLengths(ContextCapabilities caps, CharSequence[] strings) {
        IntBuffer buf = getLengths(caps, strings.length);
        for (CharSequence string : strings) {
            buf.put(string.length());
        }
        buf.flip();
        return MemoryUtil.memAddress0(buf);
    }

    static long getInt(ContextCapabilities caps, int value) {
        IntBuffer buf = getBufferInt(caps);
        buf.put(0, value);
        return MemoryUtil.memAddress0(buf);
    }

    static long getBufferByte0(ContextCapabilities caps) {
        return MemoryUtil.memAddress0(SCRATCH.get().buffer);
    }
}
