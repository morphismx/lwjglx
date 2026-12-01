package org.lwjgl.opengl;

import java.nio.IntBuffer;
import net.morphismmc.lwjglx.patchtool.Patch;

@Patch(ARBViewportArray.class)
public final class ARBViewportArrayPatch {

    private ARBViewportArrayPatch() {}

    public static void glEnableIndexedEXT(int target, int index) {
        EXTDrawBuffers2.glEnableIndexedEXT(target, index);
    }

    public static void glDisableIndexedEXT(int target, int index) {
        EXTDrawBuffers2.glDisableIndexedEXT(target, index);
    }

    public static boolean glIsEnabledIndexedEXT(int target, int index) {
        return EXTDrawBuffers2.glIsEnabledIndexedEXT(target, index);
    }

    public static int glGetIntegerIndexedEXT(int target, int index) {
        return EXTDrawBuffers2.glGetIntegerIndexedEXT(target, index);
    }

    public static void glGetIntegerIndexedEXT(int target, int index, IntBuffer data) {
        EXTDrawBuffers2.glGetIntegerIndexedvEXT(target, index, data);
    }
}
