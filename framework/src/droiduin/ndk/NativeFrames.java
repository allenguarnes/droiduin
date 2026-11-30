package droiduin.ndk;

import android.os.Handler;
import android.os.Looper;
import android.view.Choreographer;

/**
 * The frame clock behind native {@code AChoreographer}s ({@code ndk/shim/choreographer.rs}):
 * a native choreographer asks for the next frame with {@link #request} (from its own
 * thread), and the main thread's {@link Choreographer} reports that frame's time back
 * through {@link #nFrame}, which wakes the choreographer's looper.
 */
public final class NativeFrames {
    static {
        droiduin.Native.bind(NativeFrames.class);
    }

    /** Made on first use: the class may initialize (binding its natives) before the main looper. */
    private static Handler sMain;

    private NativeFrames() {}

    /** Called natively, from any thread: one frame for choreographer {@code handle}. */
    private static void request(final long handle) {
        final Choreographer.FrameCallback callback = new Choreographer.FrameCallback() {
            @Override
            public void doFrame(long frameTimeNanos) {
                nFrame(handle, frameTimeNanos);
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Choreographer.getInstance().postFrameCallback(callback);
            return;
        }
        Handler main;
        synchronized (NativeFrames.class) {
            if (sMain == null) {
                sMain = new Handler(Looper.getMainLooper());
            }
            main = sMain;
        }
        main.post(new Runnable() {
            @Override
            public void run() {
                Choreographer.getInstance().postFrameCallback(callback);
            }
        });
    }

    private static native void nFrame(long handle, long frameTimeNanos);
}
