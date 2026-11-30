package com.android.internal.annotations;

/** Compile-time stand-in for AOSP's annotation. */
public @interface VisibleForTesting {
    enum Visibility { PROTECTED, PACKAGE, PRIVATE }

    Visibility visibility() default Visibility.PRIVATE;
}
