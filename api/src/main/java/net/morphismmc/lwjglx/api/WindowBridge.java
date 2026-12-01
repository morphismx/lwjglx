package net.morphismmc.lwjglx.api;

import java.nio.ByteBuffer;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Backend-neutral host bridge for window management, OpenGL contexts, and keyboard/mouse input.
 *
 * <p>Coordinate conventions: client-area top-left is {@code (0, 0)}, {@code X+} points right,
 * {@code Y+} points down. Window dimensions and mouse coordinates use framebuffer physical pixels
 * (1:1 with {@code glViewport}); only desktop window position ({@link #x()}, {@link #y()}, {@link
 * #position(int, int)}) uses desktop logical coordinates.
 */
public interface WindowBridge {

    // --- 1. Window geometry and state ---

    /** Returns the native window handle (or a non-zero synthetic handle in headless mode). */
    long handle();

    /** Returns the framebuffer width in physical pixels ({@code >= 1}). */
    int width();

    /** Returns the framebuffer height in physical pixels ({@code >= 1}). */
    int height();

    /** Resizes the window using framebuffer physical pixels (host converts via content scale). */
    void size(int width, int height);

    /** Returns {@code framebufferWidth / logicalWidth}. */
    default float contentScaleX() {
        return 1.0f;
    }

    /** Returns {@code framebufferHeight / logicalHeight}. */
    default float contentScaleY() {
        return 1.0f;
    }

    /** Returns the client-area top-left X coordinate in desktop logical space. */
    int x();

    /** Returns the client-area top-left Y coordinate in desktop logical space. */
    int y();

    /** Moves the window client-area top-left corner to desktop logical coordinates {@code (x, y)}. */
    void position(int x, int y);

    String title();

    void title(String title);

    boolean closeRequested();

    boolean focused();

    boolean visible();

    boolean resizable();

    void resizable(boolean resizable);

    /** Reads and clears the resize dirty flag. */
    boolean consumeResized();

    /** Reads and clears the repaint/expose dirty flag. */
    boolean consumeExposed();

    /** Applies tightly packed 32-bit RGBA icons and returns how many icons the host accepted. */
    int applyIcons(ByteBuffer... rgbaIcons);

    // --- 2. Fullscreen, video modes, and vertical sync ---

    boolean fullscreen();

    void fullscreen(boolean fullscreen);

    void fullscreen(VideoMode mode);

    /** Returns available display modes; the first element should be the desktop default mode. */
    List<VideoMode> videoModes();

    void vsync(boolean vsync);

    // --- 3. OpenGL context adoption, binding, and shared contexts ---

    ContextResult adoptContext(ContextRequest request);

    /** Atomically binds the OS OpenGL context and calls {@code GL.setCapabilities(...)}. */
    void makeCurrent();

    /** Atomically calls {@code GL.setCapabilities(null)} and detaches the OS OpenGL context. */
    void releaseContext();

    void swapBuffers();

    SharedContext createSharedContext();

    // --- 4. Event pump and keyboard/mouse input ---

    void pump();

    /** Polls the next queued keyboard event, or returns {@code null} if the queue is empty. */
    @Nullable
    KeyEvent pollKeyEvent();

    int queuedKeyEvents();

    boolean keyDown(PhysicalKey key);

    void textInput(boolean enabled);

    /** Polls the next queued mouse event, or returns {@code null} if the queue is empty. */
    @Nullable
    MouseEvent pollMouseEvent();

    int queuedMouseEvents();

    boolean mouseButtonDown(MouseButton button);

    /** Returns cursor X in framebuffer physical pixels, top-left origin {@code [0, width)}. */
    float mouseX();

    /** Returns cursor Y in framebuffer physical pixels, top-left origin {@code [0, height)}. */
    float mouseY();

    /** Moves the cursor to top-left origin framebuffer coordinates {@code (x, y)}. */
    void mousePosition(float x, float y);

    /** Consumes and resets accumulated relative mouse dX (right is positive). */
    float consumeMouseDeltaX();

    /** Consumes and resets accumulated relative mouse dY (down is positive). */
    float consumeMouseDeltaY();

    /** Consumes and resets accumulated scroll wheel ticks (up/away is positive, 1.0 = 1 notch). */
    float consumeMouseWheel();

    boolean mouseGrabbed();

    void mouseGrabbed(boolean grabbed);

    boolean mouseInside();
}
