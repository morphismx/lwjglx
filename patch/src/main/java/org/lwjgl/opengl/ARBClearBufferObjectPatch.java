package org.lwjgl.opengl;

import java.nio.ByteBuffer;
import net.morphismmc.lwjglx.patchtool.Patch;

@Patch(ARBClearBufferObject.class)
public final class ARBClearBufferObjectPatch {

    private ARBClearBufferObjectPatch() {}

    public static void glClearBufferSubData(
            int target, int internalformat, long offset, int format, int type, ByteBuffer data) {
        long size = data == null ? 0L : data.remaining();
        ARBClearBufferObject.glClearBufferSubData(target, internalformat, offset, size, format, type, data);
    }

    public static void glClearNamedBufferSubDataEXT(
            int buffer, int internalformat, long offset, int format, int type, ByteBuffer data) {
        long size = data == null ? 0L : data.remaining();
        ARBClearBufferObject.glClearNamedBufferSubDataEXT(buffer, internalformat, offset, size, format, type, data);
    }
}
