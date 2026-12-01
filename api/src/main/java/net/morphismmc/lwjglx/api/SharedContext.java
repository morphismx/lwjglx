package net.morphismmc.lwjglx.api;

/** Host-managed OpenGL context sharing objects with the main {@link WindowBridge} context. */
public interface SharedContext extends AutoCloseable {

    long handle();

    /** Activates this shared context on the current thread and synchronizes {@code GL.setCapabilities(...)}. */
    void makeCurrent();

    /** Detaches this shared context from the current thread and calls {@code GL.setCapabilities(null)}. */
    void releaseContext();

    @Override
    void close();
}
