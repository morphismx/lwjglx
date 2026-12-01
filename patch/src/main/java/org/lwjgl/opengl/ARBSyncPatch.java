package org.lwjgl.opengl;

import net.morphismmc.lwjglx.patchtool.Patch;

@Patch(ARBSync.class)
public final class ARBSyncPatch {

    private ARBSyncPatch() {}

    public static int glGetSync(GLSync sync, int pname) {
        return ARBSync.glGetSynci(sync.getPointer(), pname, null);
    }

    public static int glGetSynci(GLSync sync, int pname) {
        return ARBSync.glGetSynci(sync.getPointer(), pname, null);
    }
}
