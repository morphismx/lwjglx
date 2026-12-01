package org.lwjgl.opengl;

import java.nio.ByteBuffer;
import net.morphismmc.lwjglx.GLNativeDispatch;
import net.morphismmc.lwjglx.NativeViews;
import net.morphismmc.lwjglx.patchtool.Patch;
import org.lwjgl.BufferUtils;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

@Patch(EXTDirectStateAccess.class)
public final class EXTDirectStateAccessPatch {

    private EXTDirectStateAccessPatch() {}

    public static ByteBuffer glGetNamedBufferPointerEXT(int buffer, int pname) {
        long size = EXTDirectStateAccess.glGetNamedBufferParameteriEXT(buffer, GL15.GL_BUFFER_SIZE);
        long fn = GLNativeDispatch.getFunctionAddress(GL.getFunctionProvider(), "glGetNamedBufferPointervEXT");
        if (fn != 0L) {
            return GLNativeDispatch.getPointerv(buffer, pname, size, fn);
        }
        return NativeViews.byteBufferSafe(GL45.glGetNamedBufferPointer(buffer, pname), size);
    }

    public static void glNamedProgramStringEXT(int program, int target, int format, CharSequence string) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer encoded = stack.UTF8(string, false);
            EXTDirectStateAccess.glNamedProgramStringEXT(program, target, format, encoded);
        }
    }

    public static String glGetNamedProgramStringEXT(int program, int target, int pname) {
        int len = EXTDirectStateAccess.glGetNamedProgramiEXT(program, target, ARBVertexProgram.GL_PROGRAM_LENGTH_ARB);
        if (len <= 0) {
            return "";
        }
        ByteBuffer buf = BufferUtils.createByteBuffer(len);
        EXTDirectStateAccess.glGetNamedProgramStringEXT(program, target, pname, buf);
        return MemoryUtil.memASCII(buf, len);
    }

    public static ByteBuffer glGetPointerEXT(int pname, int index, long result_size) {
        return NativeViews.byteBufferSafe(EXTDirectStateAccess.glGetPointeriEXT(pname, index), result_size);
    }

    public static ByteBuffer glGetPointerIndexedEXT(int target, int index, long result_size) {
        return NativeViews.byteBufferSafe(EXTDirectStateAccess.glGetPointerIndexedEXT(target, index), result_size);
    }

    public static ByteBuffer glGetVertexArrayPointerEXT(int vaobj, int pname, long result_size) {
        return NativeViews.byteBufferSafe(EXTDirectStateAccess.glGetVertexArrayPointerEXT(vaobj, pname), result_size);
    }

    public static ByteBuffer glGetVertexArrayPointerEXT(int vaobj, int index, int pname, long result_size) {
        return NativeViews.byteBufferSafe(
                EXTDirectStateAccess.glGetVertexArrayPointeriEXT(vaobj, index, pname), result_size);
    }

    public static ByteBuffer glGetVertexArrayPointeri_EXT(int vaobj, int index, int pname, long result_size) {
        return NativeViews.byteBufferSafe(
                EXTDirectStateAccess.glGetVertexArrayPointeriEXT(vaobj, index, pname), result_size);
    }
}
