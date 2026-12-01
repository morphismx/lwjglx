package net.morphismmc.lwjglx.patchtool;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Class-header merge stamp written by {@link StampCodec} carrying the SHA-256 hex digest of the
 * applied {@link ClassPatcher.BakedPatch} for O(1) idempotency and staleness checks.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.CLASS)
public @interface PatchStamp {

    /** SHA-256 hex digest of the baked patch bytecode merged into this class. */
    String value();
}
