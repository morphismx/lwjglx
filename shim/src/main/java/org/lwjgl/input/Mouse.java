package org.lwjgl.input;

import java.util.Locale;
import net.morphismmc.lwjglx.api.LWJGLX;
import net.morphismmc.lwjglx.api.MouseButton;
import net.morphismmc.lwjglx.api.MouseEvent;
import net.morphismmc.lwjglx.api.WindowBridge;
import org.lwjgl.LWJGLException;

public class Mouse {

    public static final int EVENT_SIZE = 22;

    private static final int BUTTON_COUNT = MouseButton.values().length;

    private static boolean created;
    private static boolean clipMouseCoordinatesToWindow = true;
    private static Cursor currentCursor;

    private static float accumDx;
    private static float accumDy;
    private static float accumWheel;

    private static int eventButton = -1;
    private static boolean eventState;
    private static int eventDx;
    private static int eventDy;
    private static int eventX;
    private static int eventY;
    private static int eventDwheel;
    private static long eventNanos;

    private Mouse() {}

    public static Cursor getNativeCursor() {
        return currentCursor;
    }

    public static Cursor setNativeCursor(Cursor cursor) throws LWJGLException {
        if (!created) {
            throw new IllegalStateException("Mouse must be created before you can set the cursor");
        }
        Cursor previous = currentCursor;
        currentCursor = cursor;
        return previous;
    }

    public static boolean isClipMouseCoordinatesToWindow() {
        return clipMouseCoordinatesToWindow;
    }

    public static void setClipMouseCoordinatesToWindow(boolean clip) {
        clipMouseCoordinatesToWindow = clip;
    }

    public static void setCursorPosition(int new_x, int new_y) {
        if (!created) {
            throw new IllegalStateException("Mouse is not created");
        }
        WindowBridge bridge = LWJGLX.windowBridge();
        float topDownY = bridge.height() - 1 - new_y;
        bridge.mousePosition(new_x, topDownY);
    }

    public static void create() throws LWJGLException {
        if (created) {
            return;
        }
        WindowBridge bridge = LWJGLX.findWindowBridge();
        if (bridge == null) {
            throw new LWJGLException("WindowBridge has not been registered");
        }
        resetState();
        created = true;
    }

    public static boolean isCreated() {
        return created;
    }

    public static void destroy() {
        if (!created) {
            return;
        }
        WindowBridge bridge = LWJGLX.findWindowBridge();
        if (bridge != null && bridge.mouseGrabbed()) {
            bridge.mouseGrabbed(false);
        }
        created = false;
        currentCursor = null;
        resetState();
    }

    public static void poll() {
        if (!created) {
            throw new IllegalStateException("Mouse must be created before you can poll it");
        }
        WindowBridge bridge = LWJGLX.windowBridge();
        accumDx += bridge.consumeMouseDeltaX();
        accumDy += bridge.consumeMouseDeltaY();
        accumWheel += bridge.consumeMouseWheel();
    }

    public static boolean isButtonDown(int button) {
        if (!created) {
            throw new IllegalStateException("Mouse must be created before you can poll the button state");
        }
        MouseButton mb = MouseButton.fromIndex(button);
        if (mb == null) {
            return false;
        }
        return LWJGLX.windowBridge().mouseButtonDown(mb);
    }

    public static String getButtonName(int button) {
        if (button < 0 || button >= BUTTON_COUNT) {
            return null;
        }
        return "BUTTON" + button;
    }

    public static int getButtonIndex(String buttonName) {
        if (buttonName == null) {
            return -1;
        }
        String upper = buttonName.toUpperCase(Locale.ROOT);
        if (!upper.startsWith("BUTTON")) {
            return -1;
        }
        try {
            int idx = Integer.parseInt(upper.substring(6));
            return idx >= 0 && idx < BUTTON_COUNT ? idx : -1;
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    public static boolean next() {
        if (!created) {
            throw new IllegalStateException("Mouse must be created before you can read events");
        }
        WindowBridge bridge = LWJGLX.windowBridge();
        MouseEvent ev = bridge.pollMouseEvent();
        if (ev == null) {
            return false;
        }
        MouseButton button = ev.button();
        eventButton = button != null ? button.index() : -1;
        eventState = button != null && ev.pressed();
        eventX = convertX(bridge, ev.x());
        eventY = convertY(bridge, ev.y());
        eventDx = Math.round(ev.deltaX());
        eventDy = -Math.round(ev.deltaY());
        eventDwheel = Math.round(ev.wheelDelta() * 120.0f);
        eventNanos = ev.timestampNanos();
        return true;
    }

    public static int getEventButton() {
        return eventButton;
    }

    public static boolean getEventButtonState() {
        return eventState;
    }

    public static int getEventDX() {
        return eventDx;
    }

    public static int getEventDY() {
        return eventDy;
    }

    public static int getEventX() {
        return eventX;
    }

    public static int getEventY() {
        return eventY;
    }

    public static int getEventDWheel() {
        return eventDwheel;
    }

    public static long getEventNanoseconds() {
        return eventNanos;
    }

    public static int getX() {
        if (!created) {
            return 0;
        }
        WindowBridge bridge = LWJGLX.windowBridge();
        return convertX(bridge, bridge.mouseX());
    }

    public static int getY() {
        if (!created) {
            return 0;
        }
        WindowBridge bridge = LWJGLX.windowBridge();
        return convertY(bridge, bridge.mouseY());
    }

    public static int getDX() {
        if (!created) {
            return 0;
        }
        accumDx += LWJGLX.windowBridge().consumeMouseDeltaX();
        int result = Math.round(accumDx);
        accumDx = 0.0f;
        return result;
    }

    public static int getDY() {
        if (!created) {
            return 0;
        }
        accumDy += LWJGLX.windowBridge().consumeMouseDeltaY();
        int result = -Math.round(accumDy);
        accumDy = 0.0f;
        return result;
    }

    public static int getDWheel() {
        if (!created) {
            return 0;
        }
        accumWheel += LWJGLX.windowBridge().consumeMouseWheel();
        int result = Math.round(accumWheel * 120.0f);
        accumWheel = 0.0f;
        return result;
    }

    public static int getButtonCount() {
        return BUTTON_COUNT;
    }

    public static boolean hasWheel() {
        return true;
    }

    public static boolean isGrabbed() {
        if (!created) {
            return false;
        }
        return LWJGLX.windowBridge().mouseGrabbed();
    }

    public static void setGrabbed(boolean grab) {
        if (!created) {
            throw new IllegalStateException("Mouse must be created before you can set grab state");
        }
        WindowBridge bridge = LWJGLX.windowBridge();
        if (bridge.mouseGrabbed() != grab) {
            bridge.mouseGrabbed(grab);
            bridge.consumeMouseDeltaX();
            bridge.consumeMouseDeltaY();
            accumDx = 0.0f;
            accumDy = 0.0f;
        }
    }

    public static void updateCursor() {
        if (created && currentCursor != null && currentCursor.hasTimedOut()) {
            currentCursor.nextCursor();
        }
    }

    public static boolean isInsideWindow() {
        if (!created) {
            return false;
        }
        return LWJGLX.windowBridge().mouseInside();
    }

    private static int convertX(WindowBridge bridge, float rawX) {
        int x = Math.round(rawX);
        if (clipMouseCoordinatesToWindow) {
            int maxX = Math.max(0, bridge.width() - 1);
            x = Math.max(0, Math.min(maxX, x));
        }
        return x;
    }

    private static int convertY(WindowBridge bridge, float rawY) {
        int height = bridge.height();
        int y = Math.max(0, height - 1 - Math.round(rawY));
        if (clipMouseCoordinatesToWindow) {
            int maxY = Math.max(0, height - 1);
            y = Math.max(0, Math.min(maxY, y));
        }
        return y;
    }

    private static void resetState() {
        accumDx = 0.0f;
        accumDy = 0.0f;
        accumWheel = 0.0f;
        eventButton = -1;
        eventState = false;
        eventDx = 0;
        eventDy = 0;
        eventX = 0;
        eventY = 0;
        eventDwheel = 0;
        eventNanos = 0L;
    }
}
