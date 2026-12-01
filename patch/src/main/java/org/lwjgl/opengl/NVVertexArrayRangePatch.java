package org.lwjgl.opengl;

import java.nio.ByteBuffer;
import net.morphismmc.lwjglx.patchtool.Patch;
import org.lwjgl.BufferUtils;

@Patch(NVVertexArrayRange.class)
public final class NVVertexArrayRangePatch {

    private NVVertexArrayRangePatch() {}

    public static ByteBuffer glAllocateMemoryNV(int size, float readFrequency, float writeFrequency, float priority) {
        return BufferUtils.createByteBuffer(size);
    }

    public static void glFreeMemoryNV(ByteBuffer pointer) {
        // Direct ByteBuffer allocated via BufferUtils is GC-managed.
    }
}
