package org.lwjgl.opengl;

import java.nio.ByteBuffer;
import net.morphismmc.lwjglx.NativeViews;
import net.morphismmc.lwjglx.patchtool.Patch;

@Patch(GL15.class)
public final class GL15Patch {

    private GL15Patch() {}

    public static ByteBuffer glGetBufferPointer(int target, int pname) {
        long size = GL15.glGetBufferParameteri(target, GL15.GL_BUFFER_SIZE);
        return NativeViews.byteBufferSafe(GL15.glGetBufferPointer(target, pname), size);
    }
}
