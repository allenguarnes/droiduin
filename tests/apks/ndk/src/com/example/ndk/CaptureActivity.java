package com.example.ndk;

import android.app.NativeActivity;

/**
 * The native activity (libnativeactivity.so) asking for pointer capture whenever its window
 * gets focus, as games with a NativeActivity do from Java; captured events reach the native
 * input queue. Started by MainActivity under -Dndk.capture=1.
 */
public class CaptureActivity extends NativeActivity {
    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            getWindow().getDecorView().requestPointerCapture();
        }
    }
}
