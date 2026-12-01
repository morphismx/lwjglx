package org.lwjgl.opengl;

import net.morphismmc.lwjglx.patchtool.Patch;

@Patch(ARBSparseTexture.class)
public final class ARBSparseTexturePatch {

    private ARBSparseTexturePatch() {}

    public static void glTexturePageCommitmentEXT(
            int texture,
            int target,
            int level,
            int xoffset,
            int yoffset,
            int zoffset,
            int width,
            int height,
            int depth,
            boolean commit) {
        ARBSparseTexture.glTexturePageCommitmentEXT(
                texture, level, xoffset, yoffset, zoffset, width, height, depth, commit);
    }
}
