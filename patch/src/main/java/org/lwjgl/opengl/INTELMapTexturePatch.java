package org.lwjgl.opengl;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import net.morphismmc.lwjglx.patchtool.Patch;

@Patch(INTELMapTexture.class)
public final class INTELMapTexturePatch {

    private INTELMapTexturePatch() {}

    public static ByteBuffer glMapTexture2DINTEL(
            int texture,
            int level,
            long length,
            int access,
            IntBuffer stride,
            IntBuffer layout,
            ByteBuffer old_buffer) {
        return INTELMapTexture.glMapTexture2DINTEL(texture, level, access, stride, layout, length, old_buffer);
    }
}
