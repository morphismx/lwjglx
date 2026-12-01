package net.morphismmc.lwjglx.patchtool;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a constructor on a {@link Patch} class to be injected into (or replace a same-signature
 * constructor on) the target class.
 */
@Target(ElementType.CONSTRUCTOR)
@Retention(RetentionPolicy.CLASS)
public @interface PatchConstructor {}
