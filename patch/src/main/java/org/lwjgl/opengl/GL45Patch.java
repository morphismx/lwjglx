package org.lwjgl.opengl;

import java.nio.ByteBuffer;
import net.morphismmc.lwjglx.NativeViews;
import net.morphismmc.lwjglx.patchtool.Patch;

@Patch(GL45.class)
public final class GL45Patch {

    private GL45Patch() {}

    public static void glClearNamedFramebufferfi(int framebuffer, int buffer, float depth, int stencil) {
        GL45.glClearNamedFramebufferfi(framebuffer, buffer, 0, depth, stencil);
    }

    public static ByteBuffer glGetNamedBufferPointer(int buffer, int pname) {
        long size = GL45.glGetNamedBufferParameteri(buffer, GL15.GL_BUFFER_SIZE);
        return NativeViews.byteBufferSafe(GL45.glGetNamedBufferPointer(buffer, pname), size);
    }
}
