package org.lwjgl.opengl;

import net.morphismmc.lwjglx.DebugCallbacks;
import net.morphismmc.lwjglx.patchtool.Patch;

@Patch(AMDDebugOutput.class)
public final class AMDDebugOutputPatch {

    private AMDDebugOutputPatch() {}

    public static void glDebugMessageCallbackAMD(AMDDebugOutputCallback callback) {
        GLDebugMessageAMDCallback nativeCallback =
                callback == null ? null : GLDebugMessageAMDCallback.create(callback.getCallbackI());
        DebugCallbacks.set(DebugCallbacks.SLOT_AMD, nativeCallback);
        AMDDebugOutput.glDebugMessageCallbackAMD(nativeCallback, 0L);
    }
}
