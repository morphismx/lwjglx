package org.lwjgl.opengl;

import net.morphismmc.lwjglx.api.LWJGLX;
import net.morphismmc.lwjglx.api.SharedContext;
import net.morphismmc.lwjglx.api.WindowBridge;
import org.lwjgl.LWJGLException;
import org.lwjgl.PointerBuffer;

abstract class DrawableGL implements DrawableLWJGL {

    protected PixelFormat pixel_format;
    protected PeerInfo peer_info;
    protected ContextGL context;

    SharedContext sharedContext;
    boolean mainDisplayDrawable;
    private volatile boolean destroyed;
    private volatile Thread currentThread;

    protected DrawableGL() {}

    @Override
    public void setPixelFormat(PixelFormatLWJGL pf) throws LWJGLException {
        if (pf instanceof PixelFormat) {
            this.pixel_format = (PixelFormat) pf;
        }
    }

    @Override
    public void setPixelFormat(PixelFormatLWJGL pf, ContextAttribs attribs) throws LWJGLException {
        setPixelFormat(pf);
    }

    @Override
    public PixelFormatLWJGL getPixelFormat() {
        return pixel_format;
    }

    @Override
    public ContextGL getContext() {
        return context;
    }

    @Override
    public ContextGL createSharedContext() throws LWJGLException {
        checkDestroyed();
        return context;
    }

    @Override
    public void checkGLError() {
        Util.checkGLError();
    }

    @Override
    public void setSwapInterval(int swapInterval) {
        WindowBridge bridge = LWJGLX.findWindowBridge();
        if (bridge != null) {
            bridge.vsync(swapInterval != 0);
        }
    }

    @Override
    public void swapBuffers() throws LWJGLException {
        checkDestroyed();
        if (mainDisplayDrawable) {
            LWJGLX.windowBridge().swapBuffers();
        }
    }

    @Override
    public void initContext(float r, float g, float b) {
        GL11.glClearColor(r, g, b, 0.0f);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
    }

    @Override
    public boolean isCurrent() throws LWJGLException {
        checkDestroyed();
        return currentThread == Thread.currentThread();
    }

    @Override
    public void makeCurrent() throws LWJGLException {
        checkDestroyed();
        if (sharedContext != null) {
            sharedContext.makeCurrent();
            currentThread = Thread.currentThread();
            GLContext.trySyncCurrentContext(this);
        } else if (mainDisplayDrawable) {
            LWJGLX.windowBridge().makeCurrent();
            currentThread = Thread.currentThread();
            GLContext.trySyncCurrentContext(this);
        }
    }

    @Override
    public void releaseContext() throws LWJGLException {
        checkDestroyed();
        GLContext.clearCurrentContext();
        if (sharedContext != null) {
            sharedContext.releaseContext();
        } else if (mainDisplayDrawable) {
            WindowBridge bridge = LWJGLX.findWindowBridge();
            if (bridge != null) {
                bridge.releaseContext();
            }
        }
        if (currentThread == Thread.currentThread()) {
            currentThread = null;
        }
    }

    @Override
    public void destroy() {
        if (destroyed) {
            return;
        }
        destroyed = true;
        if (currentThread == Thread.currentThread()) {
            GLContext.clearCurrentContext();
            currentThread = null;
        }
        if (sharedContext != null) {
            sharedContext.close();
            sharedContext = null;
        }
    }

    @Override
    public void setCLSharingProperties(PointerBuffer properties) throws LWJGLException {
        throw new UnsupportedOperationException("OpenCL-OpenGL sharing is not supported by LWJGLX");
    }

    protected final void checkDestroyed() {
        if (destroyed) {
            throw new IllegalStateException("The Drawable has no context available.");
        }
    }
}
