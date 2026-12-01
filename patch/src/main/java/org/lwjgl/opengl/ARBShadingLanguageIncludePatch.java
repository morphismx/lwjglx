package org.lwjgl.opengl;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import net.morphismmc.lwjglx.patchtool.Patch;
import org.lwjgl.BufferChecks;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

@Patch(ARBShadingLanguageInclude.class)
public final class ARBShadingLanguageIncludePatch {

    private ARBShadingLanguageIncludePatch() {}

    public static void glCompileShaderIncludeARB(int shader, int count, ByteBuffer path) {
        BufferChecks.checkDirect(path);
        BufferChecks.checkNullTerminated(path, count);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer ptrs = stack.mallocPointer(count);
            long base = MemoryUtil.memAddress0(path);
            int pos = path.position();
            int limit = path.limit();
            for (int i = 0; i < count; i++) {
                ptrs.put(i, base + pos);
                while (pos < limit && path.get(pos) != 0) {
                    pos++;
                }
                pos++;
            }
            ARBShadingLanguageInclude.glCompileShaderIncludeARB(shader, ptrs, (IntBuffer) null);
        }
    }

    public static void glCompileShaderIncludeARB(int shader, CharSequence[] path) {
        BufferChecks.checkArray(path);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer ptrs = stack.mallocPointer(path.length);
            IntBuffer lengths = stack.mallocInt(path.length);
            for (int i = 0; i < path.length; i++) {
                ByteBuffer encoded = stack.UTF8(path[i], false);
                ptrs.put(i, MemoryUtil.memAddress(encoded));
                lengths.put(i, encoded.remaining());
            }
            ARBShadingLanguageInclude.glCompileShaderIncludeARB(shader, ptrs, lengths);
        }
    }
}
