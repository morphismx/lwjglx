package org.lwjgl.opengl;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import net.morphismmc.lwjglx.patchtool.Patch;
import org.lwjgl.BufferChecks;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

@Patch(ARBShaderObjects.class)
public final class ARBShaderObjectsPatch {

    private ARBShaderObjectsPatch() {}

    public static void glShaderSourceARB(int shader, ByteBuffer string) {
        BufferChecks.checkDirect(string);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer strings = stack.pointers(MemoryUtil.memAddress(string));
            IntBuffer lengths = stack.ints(string.remaining());
            ARBShaderObjects.glShaderSourceARB(shader, strings, lengths);
        }
    }

    public static float glGetObjectParameterfARB(int obj, int pname) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FloatBuffer params = stack.mallocFloat(1);
            ARBShaderObjects.glGetObjectParameterfvARB(obj, pname, params);
            return params.get(0);
        }
    }

    public static String glGetActiveUniformARB(int programObj, int index, int maxLength, IntBuffer sizeType) {
        BufferChecks.checkBuffer(sizeType, 2);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer size = stack.mallocInt(1);
            IntBuffer type = stack.mallocInt(1);
            String name = ARBShaderObjects.glGetActiveUniformARB(programObj, index, maxLength, size, type);
            int pos = sizeType.position();
            sizeType.put(pos, size.get(0));
            sizeType.put(pos + 1, type.get(0));
            return name;
        }
    }

    public static String glGetActiveUniformARB(int programObj, int index, int maxLength) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            return ARBShaderObjects.glGetActiveUniformARB(
                    programObj, index, maxLength, stack.mallocInt(1), stack.mallocInt(1));
        }
    }

    public static int glGetActiveUniformSizeARB(int programObj, int index) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer size = stack.mallocInt(1);
            IntBuffer type = stack.mallocInt(1);
            ByteBuffer dummy = stack.malloc(1);
            ARBShaderObjects.nglGetActiveUniformARB(
                    programObj,
                    index,
                    0,
                    0L,
                    MemoryUtil.memAddress(size),
                    MemoryUtil.memAddress(type),
                    MemoryUtil.memAddress(dummy));
            return size.get(0);
        }
    }

    public static int glGetActiveUniformTypeARB(int programObj, int index) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer size = stack.mallocInt(1);
            IntBuffer type = stack.mallocInt(1);
            ByteBuffer dummy = stack.malloc(1);
            ARBShaderObjects.nglGetActiveUniformARB(
                    programObj,
                    index,
                    0,
                    0L,
                    MemoryUtil.memAddress(size),
                    MemoryUtil.memAddress(type),
                    MemoryUtil.memAddress(dummy));
            return type.get(0);
        }
    }
}
