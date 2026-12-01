package org.lwjgl.input;

import org.lwjgl.LWJGLException;

public class Controllers {

    private static final Controller[] EMPTY = new Controller[0];
    private static boolean created;

    public Controllers() {}

    public static void create() throws LWJGLException {
        created = true;
    }

    public static Controller getController(int index) {
        return EMPTY[index];
    }

    public static int getControllerCount() {
        return 0;
    }

    public static void poll() {}

    public static void clearEvents() {}

    public static boolean next() {
        return false;
    }

    public static boolean isCreated() {
        return created;
    }

    public static void destroy() {
        created = false;
    }

    public static Controller getEventSource() {
        return null;
    }

    public static int getEventControlIndex() {
        return 0;
    }

    public static boolean isEventButton() {
        return false;
    }

    public static boolean isEventAxis() {
        return false;
    }

    public static boolean isEventXAxis() {
        return false;
    }

    public static boolean isEventYAxis() {
        return false;
    }

    public static boolean isEventPovX() {
        return false;
    }

    public static boolean isEventPovY() {
        return false;
    }

    public static long getEventNanoseconds() {
        return 0L;
    }

    public static boolean getEventButtonState() {
        return false;
    }

    public static float getEventXAxisValue() {
        return 0.0f;
    }

    public static float getEventYAxisValue() {
        return 0.0f;
    }
}
