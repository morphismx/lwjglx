package org.lwjgl.opengl;

import java.nio.Buffer;
import net.morphismmc.lwjglx.NativeViews;
import net.morphismmc.lwjglx.patchtool.Patch;

@Patch(APPLETextureRange.class)
public final class APPLETextureRangePatch {

    private APPLETextureRangePatch() {}

    public static Buffer glGetTexParameterPointervAPPLE(int target, int pname, long result_size) {
        return NativeViews.byteBufferSafe(APPLETextureRange.glGetTexParameterPointervAPPLE(target, pname), result_size);
    }
}
