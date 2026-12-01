package net.morphismmc.lwjglx.api;

import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Immutable keyboard input event delivered by {@link WindowBridge#pollKeyEvent()}. */
public final class KeyEvent {

    private final PhysicalKey key;
    private final char character;
    private final boolean pressed;
    private final boolean repeat;
    private final long timestampNanos;

    public KeyEvent(PhysicalKey key, char character, boolean pressed, boolean repeat, long timestampNanos) {
        this.key = Objects.requireNonNull(key, "key");
        this.character = character;
        this.pressed = pressed;
        this.repeat = repeat;
        this.timestampNanos = timestampNanos;
    }

    public PhysicalKey key() {
        return key;
    }

    /** Returns the translated character, or {@code '\0'} when no character is associated. */
    public char character() {
        return character;
    }

    public boolean pressed() {
        return pressed;
    }

    public boolean repeat() {
        return repeat;
    }

    /** Returns monotonic event timestamp based on {@link System#nanoTime()}. */
    public long timestampNanos() {
        return timestampNanos;
    }

    @Override
    public boolean equals(@Nullable Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof KeyEvent)) {
            return false;
        }
        KeyEvent that = (KeyEvent) o;
        return key == that.key
                && character == that.character
                && pressed == that.pressed
                && repeat == that.repeat
                && timestampNanos == that.timestampNanos;
    }

    @Override
    public int hashCode() {
        return Objects.hash(key, character, pressed, repeat, timestampNanos);
    }

    @Override
    public String toString() {
        return "KeyEvent{"
                + "key="
                + key
                + ", character="
                + (int) character
                + ", pressed="
                + pressed
                + ", repeat="
                + repeat
                + ", timestampNanos="
                + timestampNanos
                + '}';
    }
}
