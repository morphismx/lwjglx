package org.lwjgl.opengl;

import java.nio.ByteBuffer;
import net.morphismmc.lwjglx.NativeViews;
import net.morphismmc.lwjglx.patchtool.Patch;
import org.lwjgl.BufferUtils;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

@Patch(ARBVertexProgram.class)
public final class ARBVertexProgramPatch {

    private ARBVertexProgramPatch() {}

    public static void glProgramStringARB(int target, int format, CharSequence string) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer encoded = stack.UTF8(string, false);
            ARBVertexProgram.glProgramStringARB(target, format, encoded);
        }
    }

    public static String glGetProgramStringARB(int target, int pname) {
        int len = ARBVertexProgram.glGetProgramiARB(target, ARBVertexProgram.GL_PROGRAM_LENGTH_ARB);
        if (len <= 0) {
            return "";
        }
        ByteBuffer buf = BufferUtils.createByteBuffer(len);
        ARBVertexProgram.glGetProgramStringARB(target, pname, buf);
        return MemoryUtil.memASCII(buf, len);
    }

    public static ByteBuffer glGetVertexAttribPointerARB(int index, int pname, long result_size) {
        return NativeViews.byteBufferSafe(ARBVertexProgram.glGetVertexAttribPointerARB(index, pname), result_size);
    }
}
