package org.lwjgl.opengl;

import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.nio.ShortBuffer;
import net.morphismmc.lwjglx.patchtool.Patch;
import org.lwjgl.LWJGLUtil;

@Patch(GLChecks.class)
public final class GLChecksPatch {

    private GLChecksPatch() {}

    public static void ensureArrayVBOdisabled(ContextCapabilities caps) {
        if (Boolean.getBoolean("lwjglx.glChecks") && GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING) != 0) {
            throw new OpenGLException("Cannot use Buffers when Array Buffer Object is enabled");
        }
    }

    public static void ensureArrayVBOenabled(ContextCapabilities caps) {
        if (Boolean.getBoolean("lwjglx.glChecks") && GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING) == 0) {
            throw new OpenGLException("Cannot use offsets when Array Buffer Object is disabled");
        }
    }

    public static void ensureElementVBOdisabled(ContextCapabilities caps) {
        if (Boolean.getBoolean("lwjglx.glChecks") && GL11.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING) != 0) {
            throw new OpenGLException("Cannot use Buffers when Element Array Buffer Object is enabled");
        }
    }

    public static void ensureElementVBOenabled(ContextCapabilities caps) {
        if (Boolean.getBoolean("lwjglx.glChecks") && GL11.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING) == 0) {
            throw new OpenGLException("Cannot use offsets when Element Array Buffer Object is disabled");
        }
    }

    public static void ensurePackPBOdisabled(ContextCapabilities caps) {
        if (Boolean.getBoolean("lwjglx.glChecks") && GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING) != 0) {
            throw new OpenGLException("Cannot use Buffers when Pixel Pack Buffer Object is enabled");
        }
    }

    public static void ensurePackPBOenabled(ContextCapabilities caps) {
        if (Boolean.getBoolean("lwjglx.glChecks") && GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING) == 0) {
            throw new OpenGLException("Cannot use offsets when Pixel Pack Buffer Object is disabled");
        }
    }

    public static void ensureUnpackPBOdisabled(ContextCapabilities caps) {
        if (Boolean.getBoolean("lwjglx.glChecks") && GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING) != 0) {
            throw new OpenGLException("Cannot use Buffers when Pixel Unpack Buffer Object is enabled");
        }
    }

    public static void ensureUnpackPBOenabled(ContextCapabilities caps) {
        if (Boolean.getBoolean("lwjglx.glChecks") && GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING) == 0) {
            throw new OpenGLException("Cannot use offsets when Pixel Unpack Buffer Object is disabled");
        }
    }

    public static void ensureIndirectBOdisabled(ContextCapabilities caps) {
        if (Boolean.getBoolean("lwjglx.glChecks") && GL11.glGetInteger(GL40.GL_DRAW_INDIRECT_BUFFER_BINDING) != 0) {
            throw new OpenGLException("Cannot use Buffers when Draw Indirect Object is enabled");
        }
    }

    public static void ensureIndirectBOenabled(ContextCapabilities caps) {
        if (Boolean.getBoolean("lwjglx.glChecks") && GL11.glGetInteger(GL40.GL_DRAW_INDIRECT_BUFFER_BINDING) == 0) {
            throw new OpenGLException("Cannot use offsets when Draw Indirect Object is disabled");
        }
    }

    public static int calculateImageStorage(Buffer buffer, int format, int type, int width, int height, int depth) {
        if (!LWJGLUtil.CHECKS) {
            return 0;
        }
        return (calculateBytesPerPixel(format, type) * width * height * depth) >> elementSizeExponent(buffer);
    }

    private static int elementSizeExponent(Buffer buf) {
        if (buf instanceof ByteBuffer) {
            return 0;
        }
        if (buf instanceof ShortBuffer || buf instanceof CharBuffer) {
            return 1;
        }
        if (buf instanceof FloatBuffer || buf instanceof IntBuffer) {
            return 2;
        }
        if (buf instanceof LongBuffer || buf instanceof DoubleBuffer) {
            return 3;
        }
        return 0;
    }

    private static int calculateBytesPerPixel(int format, int type) {
        int bpe;
        switch (type) {
            case GL11.GL_UNSIGNED_BYTE:
            case GL11.GL_BYTE:
                bpe = 1;
                break;
            case GL11.GL_UNSIGNED_SHORT:
            case GL11.GL_SHORT:
            case GL30.GL_HALF_FLOAT:
                bpe = 2;
                break;
            case GL11.GL_UNSIGNED_INT:
            case GL11.GL_INT:
            case GL11.GL_FLOAT:
                bpe = 4;
                break;
            case GL12.GL_UNSIGNED_BYTE_3_3_2:
            case GL12.GL_UNSIGNED_BYTE_2_3_3_REV:
                return 1;
            case GL12.GL_UNSIGNED_SHORT_5_6_5:
            case GL12.GL_UNSIGNED_SHORT_5_6_5_REV:
            case GL12.GL_UNSIGNED_SHORT_4_4_4_4:
            case GL12.GL_UNSIGNED_SHORT_4_4_4_4_REV:
            case GL12.GL_UNSIGNED_SHORT_5_5_5_1:
            case GL12.GL_UNSIGNED_SHORT_1_5_5_5_REV:
                return 2;
            case GL12.GL_UNSIGNED_INT_8_8_8_8:
            case GL12.GL_UNSIGNED_INT_8_8_8_8_REV:
            case GL12.GL_UNSIGNED_INT_10_10_10_2:
            case GL12.GL_UNSIGNED_INT_2_10_10_10_REV:
            case GL30.GL_UNSIGNED_INT_24_8:
            case GL30.GL_UNSIGNED_INT_10F_11F_11F_REV:
            case GL30.GL_UNSIGNED_INT_5_9_9_9_REV:
                return 4;
            default:
                return 0;
        }

        int epp;
        switch (format) {
            case GL11.GL_LUMINANCE:
            case GL11.GL_ALPHA:
            case GL11.GL_RED:
            case GL11.GL_GREEN:
            case GL11.GL_BLUE:
            case GL11.GL_DEPTH_COMPONENT:
            case GL11.GL_STENCIL_INDEX:
            case GL11.GL_COLOR_INDEX:
            case GL30.GL_RED_INTEGER:
            case GL30.GL_GREEN_INTEGER:
            case GL30.GL_BLUE_INTEGER:
            case GL30.GL_ALPHA_INTEGER:
                epp = 1;
                break;
            case GL11.GL_LUMINANCE_ALPHA:
            case GL30.GL_RG:
            case GL30.GL_RG_INTEGER:
            case GL30.GL_DEPTH_STENCIL:
                epp = 2;
                break;
            case GL11.GL_RGB:
            case GL12.GL_BGR:
            case GL30.GL_RGB_INTEGER:
            case GL30.GL_BGR_INTEGER:
                epp = 3;
                break;
            case GL11.GL_RGBA:
            case GL12.GL_BGRA:
            case GL30.GL_RGBA_INTEGER:
            case GL30.GL_BGRA_INTEGER:
                epp = 4;
                break;
            default:
                return 0;
        }
        return bpe * epp;
    }
}
