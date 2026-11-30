package android.compat.annotation;

/** Compile-time stand-in for AOSP's annotation. */
public @interface EnabledSince {
    int targetSdkVersion();
}
