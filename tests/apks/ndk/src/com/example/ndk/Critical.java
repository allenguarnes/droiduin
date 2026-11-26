package com.example.ndk;

import android.util.Log;
import dalvik.annotation.optimization.CriticalNative;

/**
 * A {@code @CriticalNative} method, registered by {@code JNI_OnLoad} after a {@code FindClass}
 * that must not run this initializer (it logs when the class is first used).
 */
final class Critical {
    static {
        Log.d("Ndk", "Critical initialized");
    }

    private Critical() {}

    @CriticalNative
    static native long mix(long a, long b, int c, double d, long e, long f, long g);
}
