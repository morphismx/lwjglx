package org.lwjgl.opengl;

import net.morphismmc.lwjglx.patchtool.Patch;

@Patch(EXTVertexAttrib64bit.class)
public final class EXTVertexAttrib64bitPatch {

    private EXTVertexAttrib64bitPatch() {}

    public static void glVertexAttribLPointerEXT(int index, int size, int stride, long buffer_buffer_offset) {
        EXTVertexAttrib64bit.glVertexAttribLPointerEXT(index, size, GL11.GL_DOUBLE, stride, buffer_buffer_offset);
    }
}
