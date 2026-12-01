package org.lwjgl.opengl;

import java.nio.ByteBuffer;
import net.morphismmc.lwjglx.patchtool.Patch;
import org.lwjgl.BufferChecks;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

@Patch(ARBSeparateShaderObjects.class)
public final class ARBSeparateShaderObjectsPatch {

    private ARBSeparateShaderObjectsPatch() {}

    public static int glCreateShaderProgram(int type, ByteBuffer string) {
        BufferChecks.checkDirect(string);
        BufferChecks.checkNullTerminated(string);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            return ARBSeparateShaderObjects.glCreateShaderProgramv(type, stack.pointers(MemoryUtil.memAddress(string)));
        }
    }

    public static int glCreateShaderProgram(int type, int count, ByteBuffer strings) {
        BufferChecks.checkDirect(strings);
        BufferChecks.checkNullTerminated(strings, count);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer ptrs = stack.mallocPointer(count);
            long base = MemoryUtil.memAddress0(strings);
            int pos = strings.position();
            int limit = strings.limit();
            for (int i = 0; i < count; i++) {
                ptrs.put(i, base + pos);
                while (pos < limit && strings.get(pos) != 0) {
                    pos++;
                }
                pos++;
            }
            return ARBSeparateShaderObjects.glCreateShaderProgramv(type, ptrs);
        }
    }

    public static int glCreateShaderProgram(int type, ByteBuffer[] strings) {
        BufferChecks.checkArray(strings, 1);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer ptrs = stack.mallocPointer(strings.length);
            for (int i = 0; i < strings.length; i++) {
                BufferChecks.checkDirect(strings[i]);
                BufferChecks.checkNullTerminated(strings[i]);
                ptrs.put(i, MemoryUtil.memAddress(strings[i]));
            }
            return ARBSeparateShaderObjects.glCreateShaderProgramv(type, ptrs);
        }
    }
}
