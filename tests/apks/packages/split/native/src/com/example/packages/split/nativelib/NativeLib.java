package com.example.packages.split.nativelib;

/** Code of the native feature split: loads a library that no APK of the app has. */
public class NativeLib {
    public static void load() {
        System.loadLibrary("splitnative");
    }
}
