package org.lwjgl.opengl;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import net.morphismmc.lwjglx.NativeViews;
import net.morphismmc.lwjglx.patchtool.Patch;
import org.lwjgl.BufferChecks;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

@Patch(ARBVertexShader.class)
public final class ARBVertexShaderPatch {

    private ARBVertexShaderPatch() {}

    public static String glGetActiveAttribARB(int programObj, int index, int maxLength, IntBuffer sizeType) {
        BufferChecks.checkBuffer(sizeType, 2);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer size = stack.mallocInt(1);
            IntBuffer type = stack.mallocInt(1);
            String name = ARBVertexShader.glGetActiveAttribARB(programObj, index, maxLength, size, type);
            int pos = sizeType.position();
            sizeType.put(pos, size.get(0));
            sizeType.put(pos + 1, type.get(0));
            return name;
        }
    }

    public static String glGetActiveAttribARB(int programObj, int index, int maxLength) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            return ARBVertexShader.glGetActiveAttribARB(
                    programObj, index, maxLength, stack.mallocInt(1), stack.mallocInt(1));
        }
    }

    public static int glGetActiveAttribSizeARB(int programObj, int index) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer size = stack.mallocInt(1);
            IntBuffer type = stack.mallocInt(1);
            ByteBuffer dummy = stack.malloc(1);
            ARBVertexShader.nglGetActiveAttribARB(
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

    public static int glGetActiveAttribTypeARB(int programObj, int index) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer size = stack.mallocInt(1);
            IntBuffer type = stack.mallocInt(1);
            ByteBuffer dummy = stack.malloc(1);
            ARBVertexShader.nglGetActiveAttribARB(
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

    public static ByteBuffer glGetVertexAttribPointerARB(int index, int pname, long result_size) {
        return NativeViews.byteBufferSafe(ARBVertexShader.glGetVertexAttribPointerARB(index, pname), result_size);
    }
}
