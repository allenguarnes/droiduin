package android.annotation;

/** Compile-time stand-in for AOSP's annotation. */
public @interface RequiresPermission {
    String value() default "";

    String[] allOf() default {};

    String[] anyOf() default {};
}
