package net.morphismmc.lwjglx;

/**
 * Thread-safe global OpenAL device and context handle state shared between {@code :shim} and {@code
 * :patch}. Uses raw native {@code long} handles only to preserve zero reverse dependency from
 * {@code :core} onto {@code org.lwjgl.*}.
 */
public final class ALState {

    private static final Object LOCK = new Object();

    private static volatile long deviceHandle;
    private static volatile long contextHandle;
    private static volatile boolean created;

    private ALState() {}

    public static boolean isCreated() {
        return created;
    }

    public static long deviceHandle() {
        return deviceHandle;
    }

    public static long contextHandle() {
        return contextHandle;
    }

    public static void markCreated(long device, long context) {
        synchronized (LOCK) {
            deviceHandle = device;
            contextHandle = context;
            created = true;
        }
    }

    public static void updateCurrentContext(long device, long context) {
        synchronized (LOCK) {
            if (context == 0L) {
                contextHandle = 0L;
            } else {
                contextHandle = context;
                if (device != 0L) {
                    deviceHandle = device;
                }
            }
        }
    }

    public static void onDeviceClosed(long device) {
        if (device == 0L) {
            return;
        }
        synchronized (LOCK) {
            if (deviceHandle == device) {
                deviceHandle = 0L;
            }
        }
    }

    public static void onContextDestroyed(long context) {
        if (context == 0L) {
            return;
        }
        synchronized (LOCK) {
            if (contextHandle == context) {
                contextHandle = 0L;
            }
        }
    }

    public static void markDestroyed() {
        synchronized (LOCK) {
            contextHandle = 0L;
            deviceHandle = 0L;
            created = false;
        }
    }
}
