package net.morphismmc.lwjglx.api;

import org.jspecify.annotations.Nullable;

/** Backend-neutral mouse button identifiers aligned 1:1 with LWJGL 2 button indices 0–7. */
public enum MouseButton {
    LEFT(0),
    RIGHT(1),
    MIDDLE(2),
    BUTTON_4(3),
    BUTTON_5(4),
    BUTTON_6(5),
    BUTTON_7(6),
    BUTTON_8(7);

    private static final MouseButton[] BY_INDEX = values();

    private final int index;

    MouseButton(int index) {
        this.index = index;
    }

    public int index() {
        return index;
    }

    /** Returns the {@link MouseButton} for {@code index}, or {@code null} if out of range. */
    public static @Nullable MouseButton fromIndex(int index) {
        if (index < 0 || index >= BY_INDEX.length) {
            return null;
        }
        return BY_INDEX[index];
    }
}
