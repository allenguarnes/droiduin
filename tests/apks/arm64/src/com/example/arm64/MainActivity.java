package com.example.arm64;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;

/**
 * Logs what the natives of libarm64test.so (arm64 code only, run through the arm64 bridge)
 * return, then finishes. See tests/framework/arm64.sh.
 */
public class MainActivity extends Activity {
    private static final String TAG = "Arm64";

    static {
        System.loadLibrary("arm64test");
    }

    /** Short-form {@code Java_} names. */
    static native int add(int a, int b);

    static native String describe(String who);

    static native long checksum(byte[] data);

    native double scale(double[] values, float by);

    /** Calls {@link #twice} through {@code CallStaticIntMethod} (varargs: needs its shorty). */
    static native int callback(int x);

    /** Bound by {@code JNI_OnLoad} with {@code RegisterNatives}. */
    static native long registered(long a, int b);

    static native int fromThread();

    static int twice(int x) {
        return 2 * x;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Log.d(TAG, "add " + add(40, 2) + " describe " + describe("java"));
        byte[] data = new byte[1000];
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) (i * 7);
        }
        Log.d(TAG, "checksum " + checksum(data) + " scale " + scale(new double[] {1.5, 2.5}, 2f));
        Log.d(TAG, "callback " + callback(21) + " registered " + registered(1L << 40, 3)
                + " thread " + fromThread());
        long sum = 0;
        for (int i = 0; i < 100000; i++) {
            sum += add(i, 1);
        }
        Log.d(TAG, "loop " + sum);
        finish();
    }
}
