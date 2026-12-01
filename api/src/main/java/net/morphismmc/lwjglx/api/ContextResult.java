package net.morphismmc.lwjglx.api;

import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Immutable result of {@link WindowBridge#adoptContext(ContextRequest)}. */
public final class ContextResult {

    private static final ContextResult ACCEPTED = new ContextResult(true, null);

    private final boolean accepted;
    private final @Nullable String rejectionReason;

    private ContextResult(boolean accepted, @Nullable String rejectionReason) {
        this.accepted = accepted;
        this.rejectionReason = rejectionReason;
    }

    /** Returns an accepted context adoption result. */
    public static ContextResult accept() {
        return ACCEPTED;
    }

    /** Returns a rejected context adoption result with a non-empty diagnostic reason. */
    public static ContextResult reject(String reason) {
        Objects.requireNonNull(reason, "reason");
        if (reason.trim().isEmpty()) {
            throw new IllegalArgumentException("rejection reason must not be blank");
        }
        return new ContextResult(false, reason);
    }

    public boolean accepted() {
        return accepted;
    }

    public @Nullable String rejectionReason() {
        return rejectionReason;
    }

    @Override
    public boolean equals(@Nullable Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ContextResult)) {
            return false;
        }
        ContextResult that = (ContextResult) o;
        return accepted == that.accepted && Objects.equals(rejectionReason, that.rejectionReason);
    }

    @Override
    public int hashCode() {
        return Objects.hash(accepted, rejectionReason);
    }

    @Override
    public String toString() {
        return accepted ? "ContextResult{accepted}" : "ContextResult{rejected='" + rejectionReason + "'}";
    }
}
