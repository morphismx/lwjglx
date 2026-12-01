package org.lwjgl.opengl;

import java.nio.LongBuffer;
import net.morphismmc.lwjglx.patchtool.Patch;

@Patch(NVVertexBufferUnifiedMemory.class)
public final class NVVertexBufferUnifiedMemoryPatch {

    private NVVertexBufferUnifiedMemoryPatch() {}

    public static void glGetIntegeruNV(int value, int index, LongBuffer result) {
        NVVertexBufferUnifiedMemory.glGetIntegerui64i_vNV(value, index, result);
    }
}
