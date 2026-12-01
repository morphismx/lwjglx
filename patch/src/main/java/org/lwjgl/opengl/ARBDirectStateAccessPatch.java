package org.lwjgl.opengl;

import java.nio.ByteBuffer;
import net.morphismmc.lwjglx.NativeViews;
import net.morphismmc.lwjglx.patchtool.Patch;

@Patch(ARBDirectStateAccess.class)
public final class ARBDirectStateAccessPatch {

    private ARBDirectStateAccessPatch() {}

    public static void glClearNamedFramebufferfi(int framebuffer, int buffer, float depth, int stencil) {
        ARBDirectStateAccess.glClearNamedFramebufferfi(framebuffer, buffer, 0, depth, stencil);
    }

    public static ByteBuffer glGetNamedBufferPointer(int buffer, int pname) {
        long size = ARBDirectStateAccess.glGetNamedBufferParameteri(buffer, GL15.GL_BUFFER_SIZE);
        return NativeViews.byteBufferSafe(ARBDirectStateAccess.glGetNamedBufferPointer(buffer, pname), size);
    }
}
