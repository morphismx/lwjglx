package org.lwjgl.opengl;

import java.nio.ByteBuffer;
import net.morphismmc.lwjglx.NativeViews;
import net.morphismmc.lwjglx.patchtool.Patch;

@Patch(GL11.class)
public final class GL11Patch {

    private GL11Patch() {}

    public static ByteBuffer glGetPointer(int pname, long result_size) {
        return NativeViews.byteBufferSafe(GL11.glGetPointer(pname), result_size);
    }
}
