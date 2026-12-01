package org.lwjgl.opengl;

import net.morphismmc.lwjglx.patchtool.Patch;

@Patch(GL32.class)
public final class GL32Patch {

    private GL32Patch() {}

    public static int glGetSync(GLSync sync, int pname) {
        return GL32.glGetSynci(sync.getPointer(), pname, null);
    }

    public static int glGetSynci(GLSync sync, int pname) {
        return GL32.glGetSynci(sync.getPointer(), pname, null);
    }
}
