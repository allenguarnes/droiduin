package droiduin;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a public or protected type or member of a handwritten {@code android.*} class that is
 * intentionally not in the Android API, so {@code apigen check} does not report it as an extra.
 * Prefer package-private members where the language allows it.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.CONSTRUCTOR, ElementType.METHOD, ElementType.FIELD})
public @interface Internal {}
