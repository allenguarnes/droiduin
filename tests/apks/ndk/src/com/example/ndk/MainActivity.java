package com.example.ndk;

import android.app.Activity;
import android.content.res.AssetManager;
import android.os.Bundle;
import android.util.Log;

/**
 * Loads libndktest.so (and libc++_shared.so) and logs what its natives return; the test
 * compares the lines.
 */
public class MainActivity extends Activity {
    static final String TAG = "Ndk";

    static {
        System.loadLibrary("c++_shared");
        System.loadLibrary("ndktest");
    }

    /** Bound by its Java_ symbol (short form). */
    static native String hello(String who);

    /** Overloads: bound by their long-form Java_ symbols. */
    static native int twice(int x);

    static native int twice(String s);

    /** Registered by JNI_OnLoad with RegisterNatives (after FindClass of this class). */
    native int add(int a, int b);

    /** malloc, snprintf, pthread_create, __android_log_print, C++ exception and string. */
    static native String libc();

    static native String asset(AssetManager assets, String name);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Log.d(TAG, "hello " + hello("java"));
        Log.d(TAG, "twice " + twice(21) + " " + twice("abc"));
        Log.d(TAG, "add " + add(40, 2));
        Log.d(TAG, "libc " + libc());
        Log.d(TAG, "asset " + asset(getAssets(), "greeting.txt") + " missing="
                + asset(getAssets(), "nope.txt"));
        try {
            System.loadLibrary("doesnotexist");
        } catch (UnsatisfiedLinkError e) {
            Log.d(TAG, "missing " + e.getMessage().endsWith("couldn't find \"libdoesnotexist.so\""));
        }
        finish();
    }
}
