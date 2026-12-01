package org.lwjgl.opengl;

import java.util.WeakHashMap;
import org.lwjgl.LWJGLException;

public final class GLContext {

    private static final ThreadLocal<ContextCapabilities> CURRENT_CAPABILITIES = new ThreadLocal<ContextCapabilities>();
    private static final WeakHashMap<Object, ContextCapabilities> CAPABILITY_CACHE =
            new WeakHashMap<Object, ContextCapabilities>();

    public GLContext() {}

    public static ContextCapabilities getCapabilities() {
        ContextCapabilities caps = CURRENT_CAPABILITIES.get();
        if (caps != null) {
            return caps;
        }
        try {
            GLCapabilities caps3 = GL.getCapabilities();
            if (caps3 != null) {
                caps = getOrCreateForKey(caps3);
                CURRENT_CAPABILITIES.set(caps);
                return caps;
            }
        } catch (IllegalStateException ignored) {
            // Fall through to LWJGL 2 error below.
        }
        throw new RuntimeException("No OpenGL context found in the current thread.");
    }

    public static synchronized void useContext(Object context) throws LWJGLException {
        useContext(context, false);
    }

    public static synchronized void useContext(Object context, boolean forward) throws LWJGLException {
        if (context == null) {
            CURRENT_CAPABILITIES.remove();
            return;
        }
        ContextCapabilities cached = CAPABILITY_CACHE.get(context);
        if (cached != null) {
            CURRENT_CAPABILITIES.set(cached);
            return;
        }
        try {
            try {
                GL.getCapabilities();
            } catch (IllegalStateException missingCaps) {
                GL.createCapabilities(forward);
            }
            ContextCapabilities created = new ContextCapabilities();
            CAPABILITY_CACHE.put(context, created);
            CURRENT_CAPABILITIES.set(created);
        } catch (Throwable t) {
            throw new LWJGLException("Failed to initialize OpenGL capabilities for context", t);
        }
    }

    public static synchronized void loadOpenGLLibrary() throws LWJGLException {
        // LWJGL 3 manages OpenGL library loading automatically.
    }

    public static synchronized void unloadOpenGLLibrary() {
        // LWJGL 3 manages OpenGL library unloading automatically.
    }

    static void trySyncCurrentContext(Object contextKey) {
        try {
            GLCapabilities caps3 = GL.getCapabilities();
            if (caps3 == null) {
                CURRENT_CAPABILITIES.remove();
                return;
            }
            ContextCapabilities caps = getOrCreateForKey(contextKey != null ? contextKey : caps3);
            CURRENT_CAPABILITIES.set(caps);
        } catch (IllegalStateException | UnsatisfiedLinkError | NoClassDefFoundError ignored) {
            // Headless or mock WindowBridge without an active native OpenGL driver.
            CURRENT_CAPABILITIES.remove();
        }
    }

    static void clearCurrentContext() {
        CURRENT_CAPABILITIES.remove();
    }

    private static synchronized ContextCapabilities getOrCreateForKey(Object key) {
        ContextCapabilities cached = CAPABILITY_CACHE.get(key);
        if (cached == null) {
            cached = new ContextCapabilities();
            CAPABILITY_CACHE.put(key, cached);
        }
        return cached;
    }
}
