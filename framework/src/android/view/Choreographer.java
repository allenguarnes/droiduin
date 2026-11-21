package android.view;

import droiduin.view.Frames;

/**
 * Coordinates animations, input and drawing on frame boundaries. The frame clock itself is
 * {@link droiduin.view.Frames}, driven by Wayland frame callbacks (or a 60 Hz fallback);
 * this class is its public face. {@code FrameCallback}s run in the animation phase, before
 * view traversals. Vsync callbacks are not implemented.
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
    public void postVsyncCallback(android.view.Choreographer.VsyncCallback p0) {
        throw new droiduin.NotImplemented("android.view.Choreographer#postVsyncCallback(android.view.Choreographer.VsyncCallback)");
    }
    public void removeVsyncCallback(android.view.Choreographer.VsyncCallback p0) {
        throw new droiduin.NotImplemented("android.view.Choreographer#removeVsyncCallback(android.view.Choreographer.VsyncCallback)");
    }
    public static class FrameData {
        FrameData() {
        }
        public long getFrameTimeNanos() {
            throw new droiduin.NotImplemented("android.view.Choreographer.FrameData#getFrameTimeNanos()");
        }
        public android.view.Choreographer.FrameTimeline[] getFrameTimelines() {
            throw new droiduin.NotImplemented("android.view.Choreographer.FrameData#getFrameTimelines()");
        }
        public android.view.Choreographer.FrameTimeline getPreferredFrameTimeline() {
            throw new droiduin.NotImplemented("android.view.Choreographer.FrameData#getPreferredFrameTimeline()");
        }
    }
    public static class FrameTimeline {
        FrameTimeline() {
        }
        public long getDeadlineNanos() {
            throw new droiduin.NotImplemented("android.view.Choreographer.FrameTimeline#getDeadlineNanos()");
        }
        public long getExpectedPresentationTimeNanos() {
            throw new droiduin.NotImplemented("android.view.Choreographer.FrameTimeline#getExpectedPresentationTimeNanos()");
        }
        public long getVsyncId() {
            throw new droiduin.NotImplemented("android.view.Choreographer.FrameTimeline#getVsyncId()");
        }
    }
    public static interface VsyncCallback {
        public void onVsync(android.view.Choreographer.FrameData p0);
    }
}
