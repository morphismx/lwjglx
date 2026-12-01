package org.lwjgl.opengl;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import net.morphismmc.lwjglx.NativeViews;
import net.morphismmc.lwjglx.patchtool.Patch;
import org.lwjgl.BufferChecks;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.Pointer;

@Patch(GL20.class)
public final class GL20Patch {

    private GL20Patch() {}

    public static void glShaderSource(int shader, ByteBuffer string) {
        BufferChecks.checkDirect(string);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer strings = stack.pointers(MemoryUtil.memAddress(string));
            IntBuffer lengths = stack.ints(string.remaining());
            GL20.glShaderSource(shader, strings, lengths);
        }
    }

    public static String glGetActiveAttrib(int program, int index, int maxLength, IntBuffer sizeType) {
        BufferChecks.checkBuffer(sizeType, 2);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer size = stack.mallocInt(1);
            IntBuffer type = stack.mallocInt(1);
            String name = GL20.glGetActiveAttrib(program, index, maxLength, size, type);
            int pos = sizeType.position();
            sizeType.put(pos, size.get(0));
            sizeType.put(pos + 1, type.get(0));
            return name;
        }
    }

    public static String glGetActiveAttrib(int program, int index, int maxLength) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            return GL20.glGetActiveAttrib(program, index, maxLength, stack.mallocInt(1), stack.mallocInt(1));
        }
    }

    public static int glGetActiveAttribSize(int program, int index) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer size = stack.mallocInt(1);
            IntBuffer type = stack.mallocInt(1);
            ByteBuffer dummy = stack.malloc(1);
            GL20.nglGetActiveAttrib(
                    program,
                    index,
                    0,
                    0L,
                    MemoryUtil.memAddress(size),
                    MemoryUtil.memAddress(type),
                    MemoryUtil.memAddress(dummy));
            return size.get(0);
        }
    }

    public static int glGetActiveAttribType(int program, int index) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer size = stack.mallocInt(1);
            IntBuffer type = stack.mallocInt(1);
            ByteBuffer dummy = stack.malloc(1);
            GL20.nglGetActiveAttrib(
                    program,
                    index,
                    0,
                    0L,
                    MemoryUtil.memAddress(size),
                    MemoryUtil.memAddress(type),
                    MemoryUtil.memAddress(dummy));
            return type.get(0);
        }
    }

    public static String glGetActiveUniform(int program, int index, int maxLength, IntBuffer sizeType) {
        BufferChecks.checkBuffer(sizeType, 2);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer size = stack.mallocInt(1);
            IntBuffer type = stack.mallocInt(1);
            String name = GL20.glGetActiveUniform(program, index, maxLength, size, type);
            int pos = sizeType.position();
            sizeType.put(pos, size.get(0));
            sizeType.put(pos + 1, type.get(0));
            return name;
        }
    }

    public static String glGetActiveUniform(int program, int index, int maxLength) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            return GL20.glGetActiveUniform(program, index, maxLength, stack.mallocInt(1), stack.mallocInt(1));
        }
    }

    public static int glGetActiveUniformSize(int program, int index) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer size = stack.mallocInt(1);
            IntBuffer type = stack.mallocInt(1);
            ByteBuffer dummy = stack.malloc(1);
            GL20.nglGetActiveUniform(
                    program,
                    index,
                    0,
                    0L,
                    MemoryUtil.memAddress(size),
                    MemoryUtil.memAddress(type),
                    MemoryUtil.memAddress(dummy));
            return size.get(0);
        }
    }

    public static int glGetActiveUniformType(int program, int index) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer size = stack.mallocInt(1);
            IntBuffer type = stack.mallocInt(1);
            ByteBuffer dummy = stack.malloc(1);
            GL20.nglGetActiveUniform(
                    program,
                    index,
                    0,
                    0L,
                    MemoryUtil.memAddress(size),
                    MemoryUtil.memAddress(type),
                    MemoryUtil.memAddress(dummy));
            return type.get(0);
        }
    }

    public static ByteBuffer glGetVertexAttribPointer(int index, int pname, long result_size) {
        return NativeViews.byteBufferSafe(GL20.glGetVertexAttribPointer(index, pname), result_size);
    }

    public static void glGetVertexAttribPointer(int index, int pname, ByteBuffer pointer) {
        BufferChecks.checkBuffer(pointer, Pointer.POINTER_SIZE);
        GL20.nglGetVertexAttribPointerv(index, pname, MemoryUtil.memAddress(pointer));
    }
}
