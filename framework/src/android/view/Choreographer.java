package android.view;

import droiduin.view.Frames;

/**
 * Coordinates animations, input and drawing on frame boundaries. The frame clock itself is
 * {@link droiduin.view.Frames}, driven by Wayland frame callbacks (or a 60 Hz fallback);
 * this class is its public face. {@code FrameCallback}s run in the animation phase, before
 * view traversals. {@code VsyncCallback}s run there too, with one frame timeline: the next
 * refresh of the display (Wayland gives no deadlines further ahead).
 */
public final class Choreographer {
    private static final ThreadLocal<Choreographer> sThreadInstance = new ThreadLocal<>();
    /** Marks FrameCallbacks in the animation queue, as AOSP's FRAME_CALLBACK_TOKEN does. */
    private static final Object FRAME_CALLBACK_TOKEN = new Object();

    private final Frames mFrames;

    Choreographer() {
        mFrames = Frames.current();
    }

    public static android.view.Choreographer getInstance() {
        Choreographer c = sThreadInstance.get();
        if (c == null) {
            c = new Choreographer();
            sThreadInstance.set(c);
        }
        return c;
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
