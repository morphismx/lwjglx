package org.lwjgl.opengl;

import net.morphismmc.lwjglx.DebugCallbacks;
import net.morphismmc.lwjglx.patchtool.Patch;

@Patch(KHRDebug.class)
public final class KHRDebugPatch {

    private KHRDebugPatch() {}

    public static void glDebugMessageCallback(KHRDebugCallback callback) {
        GLDebugMessageCallback nativeCallback =
                callback == null ? null : GLDebugMessageCallback.create(callback.getCallbackI());
        DebugCallbacks.set(DebugCallbacks.SLOT_KHR, nativeCallback);
        KHRDebug.glDebugMessageCallback(nativeCallback, 0L);
    }
}
