package com.example.hybrid;

import android.app.Activity;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;

/**
 * Logs which ABI's code answers for a library the app has for x86_64 (libhx.so) and one it has
 * for arm64-v8a only (libharm.so), and the ABIs the process reports, then finishes. See
 * tests/framework/arm64-bridge.sh.
 */
public class MainActivity extends Activity {
    static {
        System.loadLibrary("hx");
        System.loadLibrary("harm");
    }

    static native String x86Arch();

    static native String armArch();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Object primary;
        try { // a hidden field
            primary = getApplicationInfo().getClass().getField("primaryCpuAbi")
                    .get(getApplicationInfo());
        } catch (ReflectiveOperationException e) {
            primary = e;
        }
        Log.d("Hybrid", "hx " + x86Arch() + " harm " + armArch()
                + " abis " + String.join(",", Build.SUPPORTED_ABIS) + " primary " + primary);
        finish();
    }
}
