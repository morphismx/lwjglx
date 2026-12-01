package net.morphismmc.lwjglx.patchtool;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a patch method that intentionally replaces an existing same-signature method on the target
 * class. Merging fails if the target class does not declare a matching method.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.CLASS)
public @interface Replace {}
