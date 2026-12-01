package net.morphismmc.lwjglx.api;

import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Immutable OpenGL context and framebuffer negotiation request passed to {@link
 * WindowBridge#adoptContext(ContextRequest)}.
 *
 * <p>Only modern host-negotiable attributes are represented here; obsolete LWJGL 2 {@code
 * PixelFormat}/{@code ContextAttribs} properties (such as auxiliary buffers, accumulation buffers,
 * or floating-point pixel formats) are rejected upfront by the {@code :shim} layer.
 */
public final class ContextRequest {

    public enum Profile {
        DEFAULT,
        CORE,
        COMPATIBILITY,
        ES
    }

    public static final ContextRequest DEFAULT = builder().build();

    private final int majorVersion;
    private final int minorVersion;
    private final Profile profile;
    private final boolean forwardCompatible;
    private final boolean debug;
    private final boolean robustAccess;
    private final int colorBits;
    private final int alphaBits;
    private final int depthBits;
    private final int stencilBits;
    private final int samples;
    private final boolean srgb;
    private final boolean stereo;

    private ContextRequest(Builder builder) {
        this.majorVersion = requireNonNegative("majorVersion", builder.majorVersion);
        this.minorVersion = requireNonNegative("minorVersion", builder.minorVersion);
        this.profile = Objects.requireNonNull(builder.profile, "profile");
        this.forwardCompatible = builder.forwardCompatible;
        this.debug = builder.debug;
        this.robustAccess = builder.robustAccess;
        this.colorBits = requireNonNegative("colorBits", builder.colorBits);
        this.alphaBits = requireNonNegative("alphaBits", builder.alphaBits);
        this.depthBits = requireNonNegative("depthBits", builder.depthBits);
        this.stencilBits = requireNonNegative("stencilBits", builder.stencilBits);
        this.samples = requireNonNegative("samples", builder.samples);
        this.srgb = builder.srgb;
        this.stereo = builder.stereo;
    }

    public static Builder builder() {
        return new Builder();
    }

    public int majorVersion() {
        return majorVersion;
    }

    public int minorVersion() {
        return minorVersion;
    }

    public Profile profile() {
        return profile;
    }

    public boolean forwardCompatible() {
        return forwardCompatible;
    }

    public boolean debug() {
        return debug;
    }

    public boolean robustAccess() {
        return robustAccess;
    }

    public int colorBits() {
        return colorBits;
    }

    public int alphaBits() {
        return alphaBits;
    }

    public int depthBits() {
        return depthBits;
    }

    public int stencilBits() {
        return stencilBits;
    }

    public int samples() {
        return samples;
    }

    public boolean srgb() {
        return srgb;
    }

    public boolean stereo() {
        return stereo;
    }

    @Override
    public boolean equals(@Nullable Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ContextRequest)) {
            return false;
        }
        ContextRequest that = (ContextRequest) o;
        return majorVersion == that.majorVersion
                && minorVersion == that.minorVersion
                && profile == that.profile
                && forwardCompatible == that.forwardCompatible
                && debug == that.debug
                && robustAccess == that.robustAccess
                && colorBits == that.colorBits
                && alphaBits == that.alphaBits
                && depthBits == that.depthBits
                && stencilBits == that.stencilBits
                && samples == that.samples
                && srgb == that.srgb
                && stereo == that.stereo;
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                majorVersion,
                minorVersion,
                profile,
                forwardCompatible,
                debug,
                robustAccess,
                colorBits,
                alphaBits,
                depthBits,
                stencilBits,
                samples,
                srgb,
                stereo);
    }

    @Override
    public String toString() {
        return "ContextRequest{"
                + "version="
                + majorVersion
                + '.'
                + minorVersion
                + ", profile="
                + profile
                + ", forwardCompatible="
                + forwardCompatible
                + ", debug="
                + debug
                + ", robustAccess="
                + robustAccess
                + ", colorBits="
                + colorBits
                + ", alphaBits="
                + alphaBits
                + ", depthBits="
                + depthBits
                + ", stencilBits="
                + stencilBits
                + ", samples="
                + samples
                + ", srgb="
                + srgb
                + ", stereo="
                + stereo
                + '}';
    }

    private static int requireNonNegative(String name, int value) {
        if (value < 0) {
            throw new IllegalArgumentException(name + " must be >= 0: " + value);
        }
        return value;
    }

    public static final class Builder {
        private int majorVersion;
        private int minorVersion;
        private Profile profile = Profile.DEFAULT;
        private boolean forwardCompatible;
        private boolean debug;
        private boolean robustAccess;
        private int colorBits;
        private int alphaBits;
        private int depthBits;
        private int stencilBits;
        private int samples;
        private boolean srgb;
        private boolean stereo;

        private Builder() {}

        public Builder version(int majorVersion, int minorVersion) {
            this.majorVersion = majorVersion;
            this.minorVersion = minorVersion;
            return this;
        }

        public Builder majorVersion(int majorVersion) {
            this.majorVersion = majorVersion;
            return this;
        }

        public Builder minorVersion(int minorVersion) {
            this.minorVersion = minorVersion;
            return this;
        }

        public Builder profile(Profile profile) {
            this.profile = Objects.requireNonNull(profile, "profile");
            return this;
        }

        public Builder forwardCompatible(boolean forwardCompatible) {
            this.forwardCompatible = forwardCompatible;
            return this;
        }

        public Builder debug(boolean debug) {
            this.debug = debug;
            return this;
        }

        public Builder robustAccess(boolean robustAccess) {
            this.robustAccess = robustAccess;
            return this;
        }

        public Builder colorBits(int colorBits) {
            this.colorBits = colorBits;
            return this;
        }

        public Builder alphaBits(int alphaBits) {
            this.alphaBits = alphaBits;
            return this;
        }

        public Builder depthBits(int depthBits) {
            this.depthBits = depthBits;
            return this;
        }

        public Builder stencilBits(int stencilBits) {
            this.stencilBits = stencilBits;
            return this;
        }

        public Builder samples(int samples) {
            this.samples = samples;
            return this;
        }

        public Builder srgb(boolean srgb) {
            this.srgb = srgb;
            return this;
        }

        public Builder stereo(boolean stereo) {
            this.stereo = stereo;
            return this;
        }

        public ContextRequest build() {
            return new ContextRequest(this);
        }
    }
}
