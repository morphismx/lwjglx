package net.morphismmc.lwjglx.api;

import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Global host integration entry point for registering the active {@link WindowBridge}. */
public final class LWJGLX {

    private static volatile @Nullable WindowBridge windowBridge;

    private LWJGLX() {}

    /**
     * Registers the host-managed {@link WindowBridge}. Must be called after the host main window
     * and OpenGL context are ready and before any LWJGL 2 code executes.
     */
    public static void setWindowBridge(WindowBridge bridge) {
        windowBridge = Objects.requireNonNull(bridge, "bridge");
    }

    /** Returns the registered {@link WindowBridge}, or throws if none has been registered. */
    public static WindowBridge windowBridge() {
        WindowBridge bridge = windowBridge;
        if (bridge == null) {
            throw new IllegalStateException(
                    "LWJGLX WindowBridge has not been registered; call LWJGLX.setWindowBridge(...) first");
        }
        return bridge;
    }

    /** Returns the registered {@link WindowBridge}, or {@code null} if not yet registered. */
    public static @Nullable WindowBridge findWindowBridge() {
        return windowBridge;
    }

    /** Returns {@code true} if a {@link WindowBridge} is currently registered. */
    public static boolean hasWindowBridge() {
        return windowBridge != null;
    }

    /** Clears the currently registered {@link WindowBridge}. Intended for shutdown or tests. */
    public static void clearWindowBridge() {
        windowBridge = null;
    }
}
