package net.morphismmc.lwjglx.api;

import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Immutable display mode descriptor. */
public final class VideoMode {

    private final int width;
    private final int height;
    private final int bitsPerPixel;
    private final int refreshRate;

    public VideoMode(int width, int height, int bitsPerPixel, int refreshRate) {
        if (width <= 0) {
            throw new IllegalArgumentException("width must be > 0: " + width);
        }
        if (height <= 0) {
            throw new IllegalArgumentException("height must be > 0: " + height);
        }
        if (bitsPerPixel < 0) {
            throw new IllegalArgumentException("bitsPerPixel must be >= 0: " + bitsPerPixel);
        }
        if (refreshRate < 0) {
            throw new IllegalArgumentException("refreshRate must be >= 0: " + refreshRate);
        }
        this.width = width;
        this.height = height;
        this.bitsPerPixel = bitsPerPixel;
        this.refreshRate = refreshRate;
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    public int bitsPerPixel() {
        return bitsPerPixel;
    }

    public int refreshRate() {
        return refreshRate;
    }

    @Override
    public boolean equals(@Nullable Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof VideoMode)) {
            return false;
        }
        VideoMode that = (VideoMode) o;
        return width == that.width
                && height == that.height
                && bitsPerPixel == that.bitsPerPixel
                && refreshRate == that.refreshRate;
    }

    @Override
    public int hashCode() {
        return Objects.hash(width, height, bitsPerPixel, refreshRate);
    }

    @Override
    public String toString() {
        return "VideoMode{"
                + "width="
                + width
                + ", height="
                + height
                + ", bitsPerPixel="
                + bitsPerPixel
                + ", refreshRate="
                + refreshRate
                + '}';
    }
}
