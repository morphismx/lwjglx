package org.lwjgl.opengl;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import net.morphismmc.lwjglx.patchtool.Patch;

@Patch(NVExplicitMultisample.class)
public final class NVExplicitMultisamplePatch {

    private NVExplicitMultisamplePatch() {}

    public static boolean glGetBooleanIndexedEXT(int target, int index) {
        return EXTDrawBuffers2.glGetBooleanIndexedEXT(target, index);
    }

    public static void glGetBooleanIndexedEXT(int target, int index, ByteBuffer data) {
        EXTDrawBuffers2.glGetBooleanIndexedvEXT(target, index, data);
    }

    public static int glGetIntegerIndexedEXT(int target, int index) {
        return EXTDrawBuffers2.glGetIntegerIndexedEXT(target, index);
    }

    public static void glGetIntegerIndexedEXT(int target, int index, IntBuffer data) {
        EXTDrawBuffers2.glGetIntegerIndexedvEXT(target, index, data);
    }
}
