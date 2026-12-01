package net.morphismmc.lwjglx.api;

import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Immutable mouse input event delivered by {@link WindowBridge#pollMouseEvent()}.
 *
 * <p>Coordinates use top-left origin framebuffer physical pixels ({@code X+} right, {@code Y+}
 * down), and {@code wheelDelta} is positive when scrolling up/away ({@code 1.0f} = 1 notch).
 */
public final class MouseEvent {

    private final @Nullable MouseButton button;
    private final boolean pressed;
    private final float x;
    private final float y;
    private final float deltaX;
    private final float deltaY;
    private final float wheelDelta;
    private final long timestampNanos;

    public MouseEvent(
            @Nullable MouseButton button,
            boolean pressed,
            float x,
            float y,
            float deltaX,
            float deltaY,
            float wheelDelta,
            long timestampNanos) {
        this.button = button;
        this.pressed = pressed;
        this.x = x;
        this.y = y;
        this.deltaX = deltaX;
        this.deltaY = deltaY;
        this.wheelDelta = wheelDelta;
        this.timestampNanos = timestampNanos;
    }

    /** Returns the mouse button for button events, or {@code null} for move/scroll events. */
    public @Nullable MouseButton button() {
        return button;
    }

    public boolean pressed() {
        return pressed;
    }

    public float x() {
        return x;
    }

    public float y() {
        return y;
    }

    public float deltaX() {
        return deltaX;
    }

    public float deltaY() {
        return deltaY;
    }

    public float wheelDelta() {
        return wheelDelta;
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
        if (!(o instanceof MouseEvent)) {
            return false;
        }
        MouseEvent that = (MouseEvent) o;
        return button == that.button
                && pressed == that.pressed
                && Float.compare(that.x, x) == 0
                && Float.compare(that.y, y) == 0
                && Float.compare(that.deltaX, deltaX) == 0
                && Float.compare(that.deltaY, deltaY) == 0
                && Float.compare(that.wheelDelta, wheelDelta) == 0
                && timestampNanos == that.timestampNanos;
    }

    @Override
    public int hashCode() {
        return Objects.hash(button, pressed, x, y, deltaX, deltaY, wheelDelta, timestampNanos);
    }

    @Override
    public String toString() {
        return "MouseEvent{"
                + "button="
                + button
                + ", pressed="
                + pressed
                + ", x="
                + x
                + ", y="
                + y
                + ", deltaX="
                + deltaX
                + ", deltaY="
                + deltaY
                + ", wheelDelta="
                + wheelDelta
                + ", timestampNanos="
                + timestampNanos
                + '}';
    }
}
