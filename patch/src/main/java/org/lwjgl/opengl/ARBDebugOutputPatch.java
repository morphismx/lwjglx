package org.lwjgl.opengl;

import net.morphismmc.lwjglx.DebugCallbacks;
import net.morphismmc.lwjglx.patchtool.Patch;

@Patch(ARBDebugOutput.class)
public final class ARBDebugOutputPatch {

    private ARBDebugOutputPatch() {}

    public static void glDebugMessageCallbackARB(ARBDebugOutputCallback callback) {
        GLDebugMessageARBCallback nativeCallback =
                callback == null ? null : GLDebugMessageARBCallback.create(callback.getCallbackI());
        DebugCallbacks.set(DebugCallbacks.SLOT_ARB, nativeCallback);
        ARBDebugOutput.glDebugMessageCallbackARB(nativeCallback, 0L);
    }
}
