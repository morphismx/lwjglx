package org.lwjgl.opengl;

import java.nio.ByteBuffer;
import net.morphismmc.lwjglx.patchtool.Patch;
import org.lwjgl.BufferChecks;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

@Patch(GL30.class)
public final class GL30Patch {

    private GL30Patch() {}

    public static void glTransformFeedbackVaryings(int program, int count, ByteBuffer varyings, int bufferMode) {
        BufferChecks.checkDirect(varyings);
        BufferChecks.checkNullTerminated(varyings, count);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer ptrs = stack.mallocPointer(count);
            long base = MemoryUtil.memAddress0(varyings);
            int pos = varyings.position();
            int limit = varyings.limit();
            for (int i = 0; i < count; i++) {
                ptrs.put(i, base + pos);
                while (pos < limit && varyings.get(pos) != 0) {
                    pos++;
                }
                pos++;
            }
            GL30.glTransformFeedbackVaryings(program, ptrs, bufferMode);
        }
    }
}
