package android.view;

import android.os.Handler;
import android.os.Looper;
import droiduin.view.Frames;

/**
 * Coordinates animations, input and drawing on frame boundaries. The frame clock itself is
 * {@link droiduin.view.Frames}, driven by Wayland frame callbacks (or a 60 Hz fallback);
 * this class is its public face. {@code FrameCallback}s run in the animation phase, before
 * view traversals. {@code VsyncCallback}s run there too, with one frame timeline: the next
 * refresh of the display (Wayland gives no deadlines further ahead).
 *
 * <p>As in AOSP, it holds a {@code FrameHandler} ({@code mHandler}) and a
 * {@code FrameDisplayEventReceiver} ({@code mDisplayEventReceiver}), and a frame clock's own
 * frame message is {@code Message.obtain(mHandler, mDisplayEventReceiver)}: apps find it in the
 * main queue by those two and move it (TikTok).
 */
public final class Choreographer {
    private static final ThreadLocal<Choreographer> sThreadInstance = new ThreadLocal<>();
    /** Marks FrameCallbacks in the animation queue, as AOSP's FRAME_CALLBACK_TOKEN does. */
    private static final Object FRAME_CALLBACK_TOKEN = new Object();

    /** AOSP: the Handler of this thread's frame messages. */
    private final FrameHandler mHandler;
    /** AOSP: the vsync receiver; its {@code run} is the frame message's callback. */
    private final FrameDisplayEventReceiver mDisplayEventReceiver;
    private final Frames mFrames;

    private Choreographer(Looper looper) {
        mHandler = new FrameHandler(looper);
        mDisplayEventReceiver = new FrameDisplayEventReceiver(looper);
        mFrames = Frames.create(looper, mHandler, mDisplayEventReceiver);
    }

    public static android.view.Choreographer getInstance() {
        Choreographer c = sThreadInstance.get();
        if (c == null) {
            Looper looper = Looper.myLooper();
            if (looper == null) {
                throw new IllegalStateException("The current thread must have a looper!");
            }
            c = new Choreographer(looper);
            sThreadInstance.set(c);
        }
        return c;
    }

    /** AOSP: a Handler on the Choreographer's Looper; frame messages are its callbacks. */
    private static final class FrameHandler extends Handler {
        FrameHandler(Looper looper) {
            super(looper);
        }
    }

    /** AOSP: receives the vsync and, as its frame message's callback, runs the frame. */
    private final class FrameDisplayEventReceiver extends DisplayEventReceiver
            implements Runnable {
        FrameDisplayEventReceiver(Looper looper) {
            super(looper);
        }

        @Override
        public void run() {
            mFrames.onVsync();
        }
    }

    public void postFrameCallback(android.view.Choreographer.FrameCallback callback) {
        postFrameCallbackDelayed(callback, 0);
    }

    public void postFrameCallbackDelayed(android.view.Choreographer.FrameCallback callback, long delayMillis) {
        if (callback == null) {
            throw new IllegalArgumentException("callback must not be null");
        }
        mFrames.post(Frames.CALLBACK_ANIMATION, callback, FRAME_CALLBACK_TOKEN, delayMillis);
    }

    public void removeFrameCallback(android.view.Choreographer.FrameCallback callback) {
        if (callback == null) {
            throw new IllegalArgumentException("callback must not be null");
        }
        mFrames.remove(Frames.CALLBACK_ANIMATION, callback, FRAME_CALLBACK_TOKEN);
    }

    public static interface FrameCallback {
        public void doFrame(long frameTimeNanos);
    }
    public void postVsyncCallback(android.view.Choreographer.VsyncCallback callback) {
        if (callback == null) {
            throw new IllegalArgumentException("callback must not be null");
        }
        // The callback is the token, so removeVsyncCallback finds it behind the adapter.
        mFrames.post(Frames.CALLBACK_ANIMATION,
                (FrameCallback) frameTimeNanos -> callback.onVsync(new FrameData(frameTimeNanos)),
                callback, 0);
    }

    public void removeVsyncCallback(android.view.Choreographer.VsyncCallback callback) {
        if (callback == null) {
            throw new IllegalArgumentException("callback must not be null");
        }
        mFrames.remove(Frames.CALLBACK_ANIMATION, null, callback);
    }

    /** Numbers the frames' timelines, as SurfaceFlinger's vsync ids do. */
    private static long sVsyncId;

    public static class FrameData {
        private final long mFrameTimeNanos;
        private final FrameTimeline[] mTimelines;

        FrameData(long frameTimeNanos) {
            mFrameTimeNanos = frameTimeNanos;
            int[] modes = droiduin.display.Output.modes();
            long interval = (long) (1_000_000_000L
                    / droiduin.display.Output.hz(modes[1 + modes[0] * 3 + 2]));
            long id;
            synchronized (Choreographer.class) {
                id = ++sVsyncId;
            }
            long present = frameTimeNanos + interval;
            mTimelines = new FrameTimeline[] {new FrameTimeline(id, present, present)};
        }

        public long getFrameTimeNanos() {
            return mFrameTimeNanos;
        }

        public android.view.Choreographer.FrameTimeline[] getFrameTimelines() {
            return mTimelines.clone();
        }

        public android.view.Choreographer.FrameTimeline getPreferredFrameTimeline() {
            return mTimelines[0];
        }
    }

    public static class FrameTimeline {
        private final long mVsyncId;
        private final long mExpectedPresentationTimeNanos;
        private final long mDeadlineNanos;

        FrameTimeline(long vsyncId, long expectedPresentationTimeNanos, long deadlineNanos) {
            mVsyncId = vsyncId;
            mExpectedPresentationTimeNanos = expectedPresentationTimeNanos;
            mDeadlineNanos = deadlineNanos;
        }

        public long getDeadlineNanos() {
            return mDeadlineNanos;
        }

        public long getExpectedPresentationTimeNanos() {
            return mExpectedPresentationTimeNanos;
        }

        public long getVsyncId() {
            return mVsyncId;
        }
    }

    public static interface VsyncCallback {
        public void onVsync(android.view.Choreographer.FrameData p0);
    }
}
