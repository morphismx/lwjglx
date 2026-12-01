package org.lwjgl.opengl;

import java.awt.Canvas;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.locks.LockSupport;
import net.morphismmc.lwjglx.api.ContextRequest;
import net.morphismmc.lwjglx.api.ContextResult;
import net.morphismmc.lwjglx.api.LWJGLX;
import net.morphismmc.lwjglx.api.VideoMode;
import net.morphismmc.lwjglx.api.WindowBridge;
import org.lwjgl.LWJGLException;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

public final class Display {

    private static final class DisplayDrawable extends DrawableGL {
        DisplayDrawable() {
            this.mainDisplayDrawable = true;
        }
    }

    private static final DisplayDrawable DRAWABLE = new DisplayDrawable();
    private static final Field PIXEL_FORMAT_FLOATING_POINT_PACKED = findPixelFormatField("floating_point_packed");
    private static final Field PIXEL_FORMAT_COLOR_SAMPLES = findPixelFormatField("colorSamples");

    private static DisplayMode currentMode;
    private static Canvas parent;
    private static String pendingTitle = "Game";
    private static boolean pendingFullscreen;
    private static boolean pendingResizable;
    private static boolean hasPendingLocation;
    private static int pendingX;
    private static int pendingY;
    private static int pendingSwapInterval;
    private static ByteBuffer[] cachedIcons;
    private static float initialR;
    private static float initialG;
    private static float initialB;

    private static boolean created;
    private static boolean resized;
    private static long nextSyncNanos;

    private Display() {}

    public static Drawable getDrawable() {
        return DRAWABLE;
    }

    public static DisplayMode[] getAvailableDisplayModes() throws LWJGLException {
        WindowBridge bridge = LWJGLX.findWindowBridge();
        if (bridge == null) {
            return new DisplayMode[] {getDesktopDisplayMode()};
        }
        List<VideoMode> modes = bridge.videoModes();
        if (modes == null || modes.isEmpty()) {
            return new DisplayMode[] {new DisplayMode(bridge.width(), bridge.height(), 32, 60)};
        }
        DisplayMode[] result = new DisplayMode[modes.size()];
        for (int i = 0; i < modes.size(); i++) {
            VideoMode vm = modes.get(i);
            result[i] = new DisplayMode(vm.width(), vm.height(), vm.bitsPerPixel(), vm.refreshRate());
        }
        return result;
    }

    public static DisplayMode getDesktopDisplayMode() {
        WindowBridge bridge = LWJGLX.findWindowBridge();
        if (bridge != null) {
            List<VideoMode> modes = bridge.videoModes();
            if (modes != null && !modes.isEmpty()) {
                VideoMode first = modes.get(0);
                return new DisplayMode(first.width(), first.height(), first.bitsPerPixel(), first.refreshRate());
            }
            return new DisplayMode(bridge.width(), bridge.height(), 32, 60);
        }
        return new DisplayMode(854, 480, 32, 60);
    }

    public static DisplayMode getDisplayMode() {
        if (currentMode == null) {
            currentMode = getDesktopDisplayMode();
        }
        return currentMode;
    }

    public static void setDisplayMode(DisplayMode mode) throws LWJGLException {
        if (mode == null) {
            throw new NullPointerException("mode must be non-null");
        }
        currentMode = mode;
        if (created) {
            WindowBridge bridge = LWJGLX.windowBridge();
            if (bridge.fullscreen()) {
                bridge.fullscreen(toVideoMode(mode));
            } else {
                bridge.size(mode.getWidth(), mode.getHeight());
            }
        }
    }

    public static void setDisplayConfiguration(float gamma, float brightness, float contrast) throws LWJGLException {
        // Host manages monitor gamma/brightness ramps.
    }

    public static void sync(int fps) {
        if (fps <= 0) {
            return;
        }
        long periodNanos = 1_000_000_000L / fps;
        long now = System.nanoTime();
        if (nextSyncNanos == 0L || now - nextSyncNanos > periodNanos * 2L) {
            nextSyncNanos = now + periodNanos;
            return;
        }
        long target = nextSyncNanos;
        nextSyncNanos = target + periodNanos;
        long remaining = target - now;
        if (remaining <= 0L) {
            return;
        }
        try {
            while ((remaining = target - System.nanoTime()) > 2_000_000L) {
                Thread.sleep(1L);
            }
            while ((remaining = target - System.nanoTime()) > 0L) {
                LockSupport.parkNanos(Math.min(remaining, 100_000L));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public static String getTitle() {
        WindowBridge bridge = LWJGLX.findWindowBridge();
        if (created && bridge != null) {
            return bridge.title();
        }
        return pendingTitle;
    }

    public static Canvas getParent() {
        return parent;
    }

    public static void setParent(Canvas parentCanvas) throws LWJGLException {
        parent = parentCanvas;
    }

    public static void setFullscreen(boolean fullscreen) throws LWJGLException {
        pendingFullscreen = fullscreen;
        if (created) {
            WindowBridge bridge = LWJGLX.windowBridge();
            if (fullscreen && currentMode != null && currentMode.isFullscreenCapable()) {
                bridge.fullscreen(toVideoMode(currentMode));
            } else {
                bridge.fullscreen(fullscreen);
            }
        }
    }

    public static void setDisplayModeAndFullscreen(DisplayMode mode) throws LWJGLException {
        if (mode == null) {
            throw new NullPointerException("mode must be non-null");
        }
        currentMode = mode;
        boolean goFullscreen = mode.isFullscreenCapable();
        pendingFullscreen = goFullscreen;
        if (created) {
            WindowBridge bridge = LWJGLX.windowBridge();
            if (goFullscreen) {
                bridge.fullscreen(toVideoMode(mode));
            } else {
                bridge.fullscreen(false);
                bridge.size(mode.getWidth(), mode.getHeight());
            }
        }
    }

    public static boolean isFullscreen() {
        if (created) {
            return LWJGLX.windowBridge().fullscreen();
        }
        return pendingFullscreen;
    }

    public static void setTitle(String newTitle) {
        String title = newTitle == null ? "" : newTitle;
        pendingTitle = title;
        if (created) {
            LWJGLX.windowBridge().title(title);
        }
    }

    public static boolean isCloseRequested() {
        if (!created) {
            throw new IllegalStateException("Cannot determine close requested state of uncreated window");
        }
        return LWJGLX.windowBridge().closeRequested();
    }

    public static boolean isVisible() {
        if (!created) {
            throw new IllegalStateException("Cannot determine visibility state of uncreated window");
        }
        return LWJGLX.windowBridge().visible();
    }

    public static boolean isActive() {
        if (!created) {
            throw new IllegalStateException("Cannot determine focused state of uncreated window");
        }
        return LWJGLX.windowBridge().focused();
    }

    public static boolean isDirty() {
        if (!created) {
            throw new IllegalStateException("Cannot determine dirty state of uncreated window");
        }
        return LWJGLX.windowBridge().consumeExposed();
    }

    public static void processMessages() {
        if (!created) {
            throw new IllegalStateException("Display not created");
        }
        WindowBridge bridge = LWJGLX.windowBridge();
        bridge.pump();
        if (bridge.consumeResized()) {
            resized = true;
        }
        if (Keyboard.isCreated()) {
            Keyboard.poll();
        }
        if (Mouse.isCreated()) {
            Mouse.poll();
        }
    }

    public static void swapBuffers() throws LWJGLException {
        if (!created) {
            throw new IllegalStateException("Display not created");
        }
        LWJGLX.windowBridge().swapBuffers();
    }

    public static void update() {
        update(true);
    }

    public static void update(boolean processMessages) {
        if (!created) {
            throw new IllegalStateException("Display not created");
        }
        try {
            swapBuffers();
        } catch (LWJGLException e) {
            throw new RuntimeException(e);
        }
        if (processMessages) {
            processMessages();
        }
    }

    public static void releaseContext() throws LWJGLException {
        DRAWABLE.releaseContext();
    }

    public static boolean isCurrent() throws LWJGLException {
        return DRAWABLE.isCurrent();
    }

    public static void makeCurrent() throws LWJGLException {
        DRAWABLE.makeCurrent();
    }

    public static void create() throws LWJGLException {
        create(new PixelFormat(), null, (ContextAttribs) null);
    }

    public static void create(PixelFormat pixelFormat) throws LWJGLException {
        create(pixelFormat, null, (ContextAttribs) null);
    }

    public static void create(PixelFormat pixelFormat, Drawable sharedDrawable) throws LWJGLException {
        create(pixelFormat, sharedDrawable, (ContextAttribs) null);
    }

    public static void create(PixelFormat pixelFormat, ContextAttribs attribs) throws LWJGLException {
        create(pixelFormat, null, attribs);
    }

    public static void create(PixelFormat pixelFormat, Drawable sharedDrawable, ContextAttribs attribs)
            throws LWJGLException {
        if (created) {
            throw new IllegalStateException("Only one LWJGL context may be instantiated at any one time.");
        }
        WindowBridge bridge = LWJGLX.findWindowBridge();
        if (bridge == null) {
            throw new LWJGLException(
                    "WindowBridge has not been registered; host must call LWJGLX.setWindowBridge(...) first");
        }
        PixelFormat pf = pixelFormat != null ? pixelFormat : new PixelFormat();
        validateLegacyAttributes(pf, attribs);

        ContextRequest request = buildContextRequest(pf, attribs);
        ContextResult result = bridge.adoptContext(request);
        if (!result.accepted()) {
            String reason = result.rejectionReason();
            throw new LWJGLException("Host rejected OpenGL context adoption" + (reason != null ? ": " + reason : ""));
        }

        DRAWABLE.setPixelFormat(pf, attribs);
        applyPendingWindowConfig(bridge);
        DRAWABLE.makeCurrent();
        created = true;
        resized = false;
        nextSyncNanos = 0L;

        Keyboard.create();
        Mouse.create();
    }

    public static void create(PixelFormatLWJGL pixelFormat) throws LWJGLException {
        create(
                pixelFormat instanceof PixelFormat ? (PixelFormat) pixelFormat : new PixelFormat(),
                null,
                (ContextAttribs) null);
    }

    public static void create(PixelFormatLWJGL pixelFormat, Drawable sharedDrawable) throws LWJGLException {
        create(
                pixelFormat instanceof PixelFormat ? (PixelFormat) pixelFormat : new PixelFormat(),
                sharedDrawable,
                (ContextAttribs) null);
    }

    public static void create(PixelFormatLWJGL pixelFormat, org.lwjgl.opengles.ContextAttribs attribs)
            throws LWJGLException {
        create(pixelFormat, null, attribs);
    }

    public static void create(
            PixelFormatLWJGL pixelFormat, Drawable sharedDrawable, org.lwjgl.opengles.ContextAttribs attribs)
            throws LWJGLException {
        if (created) {
            throw new IllegalStateException("Only one LWJGL context may be instantiated at any one time.");
        }
        WindowBridge bridge = LWJGLX.findWindowBridge();
        if (bridge == null) {
            throw new LWJGLException(
                    "WindowBridge has not been registered; host must call LWJGLX.setWindowBridge(...) first");
        }
        PixelFormat pf = pixelFormat instanceof PixelFormat ? (PixelFormat) pixelFormat : new PixelFormat();
        validateLegacyAttributes(pf, null);

        ContextRequest.Builder builder = buildPixelFormatRequest(pf).profile(ContextRequest.Profile.ES);
        if (attribs != null) {
            builder.version(attribs.getVersion(), 0);
        }
        ContextResult result = bridge.adoptContext(builder.build());
        if (!result.accepted()) {
            String reason = result.rejectionReason();
            throw new LWJGLException(
                    "Host rejected OpenGL ES context adoption" + (reason != null ? ": " + reason : ""));
        }

        DRAWABLE.setPixelFormat(pf);
        applyPendingWindowConfig(bridge);
        DRAWABLE.makeCurrent();
        created = true;
        resized = false;
        nextSyncNanos = 0L;

        Keyboard.create();
        Mouse.create();
    }

    public static void setInitialBackground(float red, float green, float blue) {
        initialR = red;
        initialG = green;
        initialB = blue;
    }

    public static void destroy() {
        if (!created) {
            return;
        }
        if (Mouse.isCreated()) {
            Mouse.destroy();
        }
        if (Keyboard.isCreated()) {
            Keyboard.destroy();
        }
        try {
            DRAWABLE.releaseContext();
        } catch (LWJGLException ignored) {
            // Ignore release errors during shutdown.
        }
        created = false;
        resized = false;
        nextSyncNanos = 0L;
    }

    public static boolean isCreated() {
        return created;
    }

    public static void setSwapInterval(int value) {
        pendingSwapInterval = value;
        if (created) {
            LWJGLX.windowBridge().vsync(value != 0);
        }
    }

    public static void setVSyncEnabled(boolean sync) {
        setSwapInterval(sync ? 1 : 0);
    }

    public static void setLocation(int new_x, int new_y) {
        pendingX = new_x;
        pendingY = new_y;
        hasPendingLocation = true;
        if (created) {
            LWJGLX.windowBridge().position(new_x, new_y);
        }
    }

    public static String getAdapter() {
        return "LWJGLX";
    }

    public static String getVersion() {
        return "2.9.4";
    }

    public static int setIcon(ByteBuffer[] icons) {
        cachedIcons = icons;
        if (icons == null || icons.length == 0) {
            return 0;
        }
        if (created) {
            return LWJGLX.windowBridge().applyIcons(icons);
        }
        return icons.length;
    }

    public static void setResizable(boolean resizable) {
        pendingResizable = resizable;
        if (created) {
            LWJGLX.windowBridge().resizable(resizable);
        }
    }

    public static boolean isResizable() {
        if (created) {
            return LWJGLX.windowBridge().resizable();
        }
        return pendingResizable;
    }

    public static boolean wasResized() {
        if (created) {
            if (LWJGLX.windowBridge().consumeResized()) {
                resized = true;
            }
            boolean result = resized;
            resized = false;
            return result;
        }
        return false;
    }

    public static int getX() {
        if (created) {
            return LWJGLX.windowBridge().x();
        }
        return pendingX;
    }

    public static int getY() {
        if (created) {
            return LWJGLX.windowBridge().y();
        }
        return pendingY;
    }

    public static int getWidth() {
        if (created) {
            return LWJGLX.windowBridge().width();
        }
        return currentMode != null ? currentMode.getWidth() : 0;
    }

    public static int getHeight() {
        if (created) {
            return LWJGLX.windowBridge().height();
        }
        return currentMode != null ? currentMode.getHeight() : 0;
    }

    public static float getPixelScaleFactor() {
        WindowBridge bridge = LWJGLX.findWindowBridge();
        if (bridge != null) {
            return bridge.contentScaleX();
        }
        return 1.0f;
    }

    private static void validateLegacyAttributes(PixelFormat pf, ContextAttribs attribs) throws LWJGLException {
        if (pf.getAuxBuffers() > 0) {
            throw new LWJGLException("Auxiliary buffers are not supported: auxBuffers=" + pf.getAuxBuffers());
        }
        if (pf.getAccumulationBitsPerPixel() > 0 || pf.getAccumulationAlpha() > 0) {
            throw new LWJGLException("Accumulation buffers are not supported");
        }
        if (pf.isFloatingPoint() || isFloatingPointPacked(pf)) {
            throw new LWJGLException("Floating-point pixel formats are not supported");
        }
        if (getColorSamples(pf) > 0) {
            throw new LWJGLException("Coverage sampling (colorSamples) is not supported");
        }
        if (attribs != null) {
            if (attribs.getLayerPlane() != 0) {
                throw new LWJGLException("Layer planes are not supported: layerPlane=" + attribs.getLayerPlane());
            }
            if (attribs.isContextResetIsolation()) {
                throw new LWJGLException("Context reset isolation is not supported");
            }
        }
    }

    private static Field findPixelFormatField(String name) {
        try {
            Field field = PixelFormat.class.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException e) {
            throw new IllegalStateException("Missing PixelFormat field: " + name, e);
        }
    }

    private static boolean isFloatingPointPacked(PixelFormat pf) {
        try {
            return PIXEL_FORMAT_FLOATING_POINT_PACKED.getBoolean(pf);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Unable to read PixelFormat.floating_point_packed", e);
        }
    }

    private static int getColorSamples(PixelFormat pf) {
        try {
            return PIXEL_FORMAT_COLOR_SAMPLES.getInt(pf);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Unable to read PixelFormat.colorSamples", e);
        }
    }

    private static ContextRequest.Builder buildPixelFormatRequest(PixelFormat pf) {
        return ContextRequest.builder()
                .colorBits(pf.getBitsPerPixel())
                .alphaBits(pf.getAlphaBits())
                .depthBits(pf.getDepthBits())
                .stencilBits(pf.getStencilBits())
                .samples(pf.getSamples())
                .srgb(pf.isSRGB())
                .stereo(pf.isStereo());
    }

    private static ContextRequest buildContextRequest(PixelFormat pf, ContextAttribs attribs) {
        ContextRequest.Builder builder = buildPixelFormatRequest(pf);
        if (attribs != null) {
            builder.version(attribs.getMajorVersion(), attribs.getMinorVersion())
                    .forwardCompatible(attribs.isForwardCompatible())
                    .debug(attribs.isDebug())
                    .robustAccess(attribs.isRobustAccess());
            if (attribs.isProfileCore()) {
                builder.profile(ContextRequest.Profile.CORE);
            } else if (attribs.isProfileCompatibility()) {
                builder.profile(ContextRequest.Profile.COMPATIBILITY);
            } else if (attribs.isProfileES()) {
                builder.profile(ContextRequest.Profile.ES);
            }
        }
        return builder.build();
    }

    private static void applyPendingWindowConfig(WindowBridge bridge) {
        if (pendingTitle != null && !pendingTitle.isEmpty()) {
            bridge.title(pendingTitle);
        }
        if (currentMode != null) {
            if (pendingFullscreen) {
                if (currentMode.isFullscreenCapable()) {
                    bridge.fullscreen(toVideoMode(currentMode));
                } else {
                    bridge.fullscreen(true);
                }
            } else {
                bridge.size(currentMode.getWidth(), currentMode.getHeight());
            }
        } else if (pendingFullscreen) {
            bridge.fullscreen(true);
        }
        bridge.resizable(pendingResizable);
        if (hasPendingLocation) {
            bridge.position(pendingX, pendingY);
        }
        bridge.vsync(pendingSwapInterval != 0);
        if (cachedIcons != null && cachedIcons.length > 0) {
            bridge.applyIcons(cachedIcons);
        }
        if (initialR != 0.0f || initialG != 0.0f || initialB != 0.0f) {
            // Retain configured clear values; only applied if a real GL context is active.
        }
    }

    private static VideoMode toVideoMode(DisplayMode mode) {
        return new VideoMode(
                Math.max(1, mode.getWidth()),
                Math.max(1, mode.getHeight()),
                Math.max(0, mode.getBitsPerPixel()),
                Math.max(0, mode.getFrequency()));
    }
}
