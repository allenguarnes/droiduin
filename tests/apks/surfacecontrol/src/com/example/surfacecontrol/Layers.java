package com.example.surfacecontrol;

import android.view.Surface;
import android.view.SurfaceControl;

/** The natives of {@link LayersActivity} (jni/layers.c), for whichever process draws. */
final class Layers {
    static {
        System.loadLibrary("layers");
    }

    private Layers() {
    }

    /** Layers go under {@code control}, or under {@code surface} itself when null. */
    static native void open(Surface surface, SurfaceControl control);

    /** Applies step {@code n}; 0 once its transaction is complete. */
    static native int step(int n);
}
