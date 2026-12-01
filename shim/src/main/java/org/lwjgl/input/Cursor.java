package org.lwjgl.input;

import java.nio.IntBuffer;
import org.lwjgl.LWJGLException;

public class Cursor {

    public static final int CURSOR_ONE_BIT_TRANSPARENCY = 1;
    public static final int CURSOR_8_BIT_ALPHA = 2;
    public static final int CURSOR_ANIMATION = 4;

    private static final int MIN_CURSOR_SIZE = 16;
    private static final int MAX_CURSOR_SIZE = 64;

    private final int numImages;
    private final int[] delays;
    private int index;
    private long timeoutNanos;
    private boolean destroyed;

    public Cursor(int width, int height, int xHotspot, int yHotspot, int numImages, IntBuffer images, IntBuffer delays)
            throws LWJGLException {
        if (width < 1 || height < 1) {
            throw new IllegalArgumentException("Cursor dimensions must be positive: " + width + "x" + height);
        }
        if (numImages < 1) {
            throw new IllegalArgumentException("numImages must be >= 1: " + numImages);
        }
        if (xHotspot < 0 || xHotspot >= width || yHotspot < 0 || yHotspot >= height) {
            throw new IllegalArgumentException("Hotspot out of bounds: (" + xHotspot + ", " + yHotspot + ")");
        }
        if (images == null || images.remaining() < width * height * numImages) {
            throw new IllegalArgumentException("Insufficient image data for cursor");
        }
        this.numImages = numImages;
        if (delays != null && delays.remaining() >= numImages) {
            this.delays = new int[numImages];
            int pos = delays.position();
            for (int i = 0; i < numImages; i++) {
                this.delays[i] = Math.max(0, delays.get(pos + i));
            }
        } else {
            this.delays = null;
        }
        setTimeout();
    }

    public static int getMinCursorSize() {
        return MIN_CURSOR_SIZE;
    }

    public static int getMaxCursorSize() {
        return MAX_CURSOR_SIZE;
    }

    public static int getCapabilities() {
        return CURSOR_ONE_BIT_TRANSPARENCY | CURSOR_8_BIT_ALPHA | CURSOR_ANIMATION;
    }

    Object getHandle() {
        if (destroyed) {
            throw new IllegalStateException("Cursor has been destroyed");
        }
        return this;
    }

    public void destroy() {
        destroyed = true;
    }

    protected void setTimeout() {
        if (delays != null && numImages > 1) {
            timeoutNanos = System.nanoTime() + delays[index] * 1_000_000L;
        } else {
            timeoutNanos = Long.MAX_VALUE;
        }
    }

    protected boolean hasTimedOut() {
        return delays != null && numImages > 1 && System.nanoTime() >= timeoutNanos;
    }

    protected void nextCursor() {
        if (numImages > 1) {
            index = (index + 1) % numImages;
            setTimeout();
        }
    }
}
