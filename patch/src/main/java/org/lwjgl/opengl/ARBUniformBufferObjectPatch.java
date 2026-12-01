package org.lwjgl.opengl;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import net.morphismmc.lwjglx.patchtool.Patch;
import org.lwjgl.BufferChecks;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

@Patch(ARBUniformBufferObject.class)
public final class ARBUniformBufferObjectPatch {

    private ARBUniformBufferObjectPatch() {}

    public static void glGetUniformIndices(int program, ByteBuffer uniformNames, IntBuffer uniformIndices) {
        int count = uniformIndices.remaining();
        BufferChecks.checkDirect(uniformNames);
        BufferChecks.checkNullTerminated(uniformNames, count);
        BufferChecks.checkDirect(uniformIndices);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer ptrs = stack.mallocPointer(count);
            long base = MemoryUtil.memAddress0(uniformNames);
            int pos = uniformNames.position();
            int limit = uniformNames.limit();
            for (int i = 0; i < count; i++) {
                ptrs.put(i, base + pos);
                while (pos < limit && uniformNames.get(pos) != 0) {
                    pos++;
                }
                pos++;
            }
            ARBUniformBufferObject.glGetUniformIndices(program, ptrs, uniformIndices);
        }
    }
}
