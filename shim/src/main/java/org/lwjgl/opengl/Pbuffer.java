package org.lwjgl.opengl;

import net.morphismmc.lwjglx.api.LWJGLX;
import net.morphismmc.lwjglx.api.WindowBridge;
import org.lwjgl.LWJGLException;

public final class Pbuffer extends DrawableGL {

    public static final int PBUFFER_SUPPORTED = 1 << 0;
    public static final int RENDER_TEXTURE_SUPPORTED = 1 << 1;
    public static final int RENDER_TEXTURE_RECTANGLE_SUPPORTED = 1 << 2;
    public static final int RENDER_DEPTH_TEXTURE_SUPPORTED = 1 << 3;

    public static final int MIPMAP_LEVEL = 0x207B;
    public static final int CUBE_MAP_FACE = 0x207C;
    public static final int TEXTURE_CUBE_MAP_POSITIVE_X = 0x207D;
    public static final int TEXTURE_CUBE_MAP_NEGATIVE_X = 0x207E;
    public static final int TEXTURE_CUBE_MAP_POSITIVE_Y = 0x207F;
    public static final int TEXTURE_CUBE_MAP_NEGATIVE_Y = 0x2080;
    public static final int TEXTURE_CUBE_MAP_POSITIVE_Z = 0x2081;
    public static final int TEXTURE_CUBE_MAP_NEGATIVE_Z = 0x2082;

    public static final int FRONT_LEFT_BUFFER = 0x2083;
    public static final int FRONT_RIGHT_BUFFER = 0x2084;
    public static final int BACK_LEFT_BUFFER = 0x2085;
    public static final int BACK_RIGHT_BUFFER = 0x2086;
    public static final int DEPTH_BUFFER = 0x20A7;

    private final int width;
    private final int height;

    public Pbuffer(int width, int height, PixelFormat pixel_format, Drawable shared_drawable) throws LWJGLException {
        this(width, height, pixel_format, null, shared_drawable, null);
    }

    public Pbuffer(
            int width, int height, PixelFormat pixel_format, RenderTexture renderTexture, Drawable shared_drawable)
            throws LWJGLException {
        this(width, height, pixel_format, renderTexture, shared_drawable, null);
    }

    public Pbuffer(
            int width,
            int height,
            PixelFormat pixel_format,
            RenderTexture renderTexture,
            Drawable shared_drawable,
            ContextAttribs attribs)
            throws LWJGLException {
        if (pixel_format == null) {
            throw new NullPointerException("Pixel format must be non-null");
        }
        WindowBridge bridge = LWJGLX.findWindowBridge();
        if (bridge == null) {
            throw new LWJGLException("WindowBridge has not been registered");
        }
        this.width = width;
        this.height = height;
        this.pixel_format = pixel_format;
        this.sharedContext = bridge.createSharedContext();
    }

    public synchronized boolean isBufferLost() {
        checkDestroyed();
        return false;
    }

    public static int getCapabilities() {
        return LWJGLX.hasWindowBridge() ? PBUFFER_SUPPORTED : 0;
    }

    public synchronized void setAttrib(int attrib, int value) {
        checkDestroyed();
    }

    public synchronized void bindTexImage(int buffer) {
        checkDestroyed();
    }

    public synchronized void releaseTexImage(int buffer) {
        checkDestroyed();
    }

    public synchronized int getHeight() {
        checkDestroyed();
        return height;
    }

    public synchronized int getWidth() {
        checkDestroyed();
        return width;
    }
}
