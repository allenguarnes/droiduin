package com.example.arm64;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;

/**
 * Logs what the natives of libarm64test.so (arm64 code only, run through the arm64 bridge)
 * return, then finishes. See tests/framework/arm64-bridge.sh.
 */
public class MainActivity extends Activity {
    private static final String TAG = "Arm64";

    static {
        System.loadLibrary("arm64test");
        // Already loaded as libarm64test.so's dependency: its JNI_OnLoad runs now.
        System.loadLibrary("arm64dep");
        System.loadLibrary("arm64cxx");
    }

    /** C++ exceptions thrown and caught in guest code, after a call into Java (arm64cxx.cc). */
    static native String exceptions();

    /** Ends the process from guest code: abort (0), {@code _exit(7)} (1), {@code exit(9)}. */
    static native void end(int how);

    /** Starts daemon threads calling {@link #twice} until the process ends (see arm64test.c). */
    static native int callForever(int threads);

    /** Calls a method whose lookup failed. */
    static native int callMissing();

    /** Short-form {@code Java_} names. */
    static native int add(int a, int b);

    static native String describe(String who);

    static native long checksum(byte[] data);

    native double scale(double[] values, float by);

    /** Calls {@link #twice} through {@code CallStaticIntMethod} (varargs: needs its shorty). */
    static native int callback(int x);

    /** Bound by {@code JNI_OnLoad} with {@code RegisterNatives}. */
    static native long registered(long a, int b);

    /** Bound by libarm64dep.so's {@code JNI_OnLoad}. */
    static native int depRegistered();

    static native int fromThread();

    /** Signal handlers next to the JVM's (see arm64test.c). */
    static native int segvInstall();

    static native int segvRecover();

    static native int segvRestore();

    static native int segvTrap();

    static native int illTrap();

    static native int probeBlocked(int n);

    static native int usr1();

    static native int pipe();

    /** A guest SIGSEGV handler calling {@link #probe} (see arm64test.c). */
    static native int segvJava();

    /** The system libraries through the bridge's proxies (see arm64test.c). */
    static native int logGuest();

    static native String guestAbis();

    static native int rawProperty();

    static native String asset(android.content.res.AssetManager assets);

    static native int looper();

    static native String gles();

    /** 1 when the string is null (a NullPointerException: an implicit null check once JIT-compiled). */
    static int probe(int i) {
        try {
            return length(i % 100 == 99 ? null : "ab") - 2;
        } catch (NullPointerException e) {
            return 1;
        }
    }

    private static int length(String s) {
        return s.length();
    }

    /**
     * 1 for null, else 0 (for a 2-char string): warmed up with strings only, so once compiled its null check is an
     * implicit one that has never trapped, and the first null faults (a SIGSEGV the JVM takes).
     */
    static int fresh(String s) {
        try {
            return s.length() - 2;
        } catch (NullPointerException e) {
            return 1;
        }
    }

    static int twice(int x) {
        return 2 * x;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String end = System.getProperty("arm64.end");
        if (end != null) {
            end(Integer.parseInt(end));
        }
        String calls = System.getProperty("arm64.calls");
        if ("exit".equals(calls)) {
            Log.d(TAG, "exiting with " + callForever(4) + " callers");
            System.exit(0);
        } else if ("missing".equals(calls)) {
            callMissing();
        }
        Log.d(TAG, "add " + add(40, 2) + " describe " + describe("java"));
        byte[] data = new byte[1000];
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) (i * 7);
        }
        Log.d(TAG, "checksum " + checksum(data) + " scale " + scale(new double[] {1.5, 2.5}, 2f));
        Log.d(TAG, "callback " + callback(21) + " registered " + registered(1L << 40, 3)
                + " thread " + fromThread() + " dep " + depRegistered());
        long start = System.nanoTime();
        long sum = 0;
        for (int i = 0; i < 100000; i++) {
            sum += add(i, 1);
        }
        long loopNanos = System.nanoTime() - start;
        Log.d(TAG, "loop " + sum);
        // The guest's SIGSEGV handler stays installed while the JVM takes its own faults
        // (null checks, from Java and from the guest's callbacks), collects and reaches
        // safepoints; the handler still works after.
        String signals = "signals installed " + segvInstall() + " recovered " + segvRecover();
        int npes = 0;
        for (int i = 0; i < 100000; i++) {
            npes += probe(i);
        }
        byte[][] garbage = new byte[64][];
        for (int i = 0; i < 20000; i++) {
            garbage[i % 64] = new byte[1024];
        }
        for (int i = 0; i < 3; i++) {
            System.gc();
        }
        signals += " jvm " + npes + " blocked " + probeBlocked(100000) + " gc " + garbage.length
                + " recovered " + segvRecover() + " trap " + segvTrap() + " ill " + illTrap()
                + " restored " + segvRestore();
        Log.d(TAG, signals);
        int warm = 0;
        for (int i = 0; i < 200000; i++) {
            warm += fresh("ab");
        }
        Log.d(TAG, "usr1 " + usr1() + " pipe " + pipe() + " handler java " + (warm + segvJava()));
        Log.d(TAG, "log " + (logGuest() > 0) + " asset " + asset(getAssets()) + " looper " + looper()
                + " " + gles());
        Log.d(TAG, "exceptions " + exceptions());
        android.content.pm.ApplicationInfo info = getApplicationInfo();
        String primary;
        try {
            primary = (String) info.getClass().getField("primaryCpuAbi").get(info);
        } catch (ReflectiveOperationException e) {
            primary = e.toString();
        }
        Log.d(TAG, "abi " + android.os.Build.CPU_ABI + " arch " + System.getProperty("os.arch")
                + " abis " + String.join(",", android.os.Build.SUPPORTED_ABIS) + " 64 "
                + String.join(",", android.os.Build.SUPPORTED_64_BIT_ABIS) + " guest " + guestAbis() + " raw " + rawProperty()
                + " primary " + primary + " libdir " + new java.io.File(info.nativeLibraryDir).getName()
                + " " + new java.io.File(info.nativeLibraryDir, "libarm64test.so").isFile());
        Log.d("Arm64Perf", "100000 calls " + loopNanos / 1000 + " us");
        finish();
    }
}
