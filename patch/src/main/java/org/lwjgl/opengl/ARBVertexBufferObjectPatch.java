package org.lwjgl.opengl;

import java.nio.ByteBuffer;
import net.morphismmc.lwjglx.NativeViews;
import net.morphismmc.lwjglx.patchtool.Patch;

@Patch(ARBVertexBufferObject.class)
public final class ARBVertexBufferObjectPatch {

    private ARBVertexBufferObjectPatch() {}

    public static ByteBuffer glGetBufferPointerARB(int target, int pname) {
        long size = ARBVertexBufferObject.glGetBufferParameteriARB(target, ARBVertexBufferObject.GL_BUFFER_SIZE_ARB);
        return NativeViews.byteBufferSafe(ARBVertexBufferObject.glGetBufferPointerARB(target, pname), size);
    }
}
