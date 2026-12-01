package org.lwjgl.opengl;

import java.nio.FloatBuffer;
import net.morphismmc.lwjglx.patchtool.Patch;

@Patch(NVPathRendering.class)
public final class NVPathRenderingPatch {

    private NVPathRenderingPatch() {}

    public static void glPathTexGenNV(int texCoordSet, int genMode, FloatBuffer coeffs) {
        int components = 0;
        if (coeffs != null) {
            int perComponent = coeffsPerComponent(genMode);
            components = perComponent > 0 ? coeffs.remaining() / perComponent : 0;
        }
        NVPathRendering.glPathTexGenNV(texCoordSet, genMode, components, coeffs);
    }

    private static int coeffsPerComponent(int genMode) {
        switch (genMode) {
            case GL11.GL_NONE:
                return 0;
            case NVPathRendering.GL_CONSTANT_NV:
                return 1;
            case GL11.GL_OBJECT_LINEAR:
            case NVPathRendering.GL_PATH_OBJECT_BOUNDING_BOX_NV:
                return 3;
            case GL11.GL_EYE_LINEAR:
                return 4;
            default:
                throw new IllegalArgumentException("Unsupported path texgen mode: " + genMode);
        }
    }
}
