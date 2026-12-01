package org.lwjgl.opengl;

import java.nio.ByteBuffer;
import net.morphismmc.lwjglx.DebugCallbacks;
import net.morphismmc.lwjglx.patchtool.Patch;

@Patch(GL43.class)
public final class GL43Patch {

    private GL43Patch() {}

    public static void glClearBufferSubData(
            int target, int internalformat, long offset, int format, int type, ByteBuffer data) {
        long size = data == null ? 0L : data.remaining();
        GL43.glClearBufferSubData(target, internalformat, offset, size, format, type, data);
    }

    public static void glDebugMessageCallback(KHRDebugCallback callback) {
        GLDebugMessageCallback nativeCallback =
                callback == null ? null : GLDebugMessageCallback.create(callback.getCallbackI());
        DebugCallbacks.set(DebugCallbacks.SLOT_KHR, nativeCallback);
        GL43.glDebugMessageCallback(nativeCallback, 0L);
    }
}
