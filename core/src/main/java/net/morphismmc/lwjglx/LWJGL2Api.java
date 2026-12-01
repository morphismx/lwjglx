package net.morphismmc.lwjglx;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Class-retention provenance annotation stamped automatically during build onto LWJGL 2 API classes
 * and public/protected members to record which LWJGL 2 baseline versions introduced them.
 */
@Retention(RetentionPolicy.CLASS)
@Target({ElementType.TYPE, ElementType.CONSTRUCTOR, ElementType.METHOD, ElementType.FIELD})
public @interface LWJGL2Api {
    String[] value();
}
