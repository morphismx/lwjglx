package org.lwjgl.opengl;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import net.morphismmc.lwjglx.patchtool.Patch;
import org.lwjgl.BufferChecks;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

@Patch(NVTransformFeedback.class)
public final class NVTransformFeedbackPatch {

    private NVTransformFeedbackPatch() {}

    public static String glGetActiveVaryingNV(int program, int index, int bufSize, IntBuffer sizeType) {
        BufferChecks.checkBuffer(sizeType, 2);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer length = stack.callocInt(1);
            IntBuffer size = stack.mallocInt(1);
            IntBuffer type = stack.mallocInt(1);
            ByteBuffer name = stack.malloc(bufSize);
            NVTransformFeedback.glGetActiveVaryingNV(program, index, length, size, type, name);
            int pos = sizeType.position();
            sizeType.put(pos, size.get(0));
            sizeType.put(pos + 1, type.get(0));
            return MemoryUtil.memASCII(name, length.get(0));
        }
    }

    public static String glGetActiveVaryingNV(int program, int index, int bufSize) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer length = stack.callocInt(1);
            IntBuffer size = stack.mallocInt(1);
            IntBuffer type = stack.mallocInt(1);
            ByteBuffer name = stack.malloc(bufSize);
            NVTransformFeedback.glGetActiveVaryingNV(program, index, length, size, type, name);
            return MemoryUtil.memASCII(name, length.get(0));
        }
    }

    public static int glGetActiveVaryingSizeNV(int program, int index) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer size = stack.mallocInt(1);
            IntBuffer type = stack.mallocInt(1);
            ByteBuffer dummy = stack.malloc(1);
            NVTransformFeedback.nglGetActiveVaryingNV(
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

    public static int glGetActiveVaryingTypeNV(int program, int index) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer size = stack.mallocInt(1);
            IntBuffer type = stack.mallocInt(1);
            ByteBuffer dummy = stack.malloc(1);
            NVTransformFeedback.nglGetActiveVaryingNV(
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
}
