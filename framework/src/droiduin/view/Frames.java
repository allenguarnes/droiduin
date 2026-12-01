package droiduin.view;

import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.animation.AnimationUtils;
import droiduin.graphics.FrameStats;

/**
 * The frame clock of one Looper thread, behind {@link Choreographer}. Callbacks are queued
 * by type and run once per frame in AOSP's order: input, animation ({@code FrameCallback}s),
 * then traversal (measure, layout, draw). As in AOSP, each type takes the callbacks due when
 * its turn comes: one posted while a frame runs waits for the next frame if its type has run
 * already, and runs in this frame if its type comes later (a window added from an animation
 * callback gets its first traversal in the same frame).
 *
 * <p>Frames come from a driver: the display bridge calls {@link #setDriver} with a request
 * hook (it asks the compositor for a frame callback) and then {@link #doFrame} on each
 * Wayland frame callback. Without a driver, a Handler fallback produces frames at 60 Hz, and
 * only while callbacks are pending, so an idle app does not wake up. Its frame message is
 * AOSP's vsync message: {@code Message.obtain(mHandler, mDisplayEventReceiver)} of the thread's
 * {@link Choreographer}, which makes this clock ({@link #create}).
 */
public final class Frames {
    public static final int CALLBACK_INPUT = 0;
    public static final int CALLBACK_ANIMATION = 1;
    public static final int CALLBACK_TRAVERSAL = 2;
    private static final int CALLBACK_COUNT = 3;

    private static final long FALLBACK_FRAME_NANOS = 1_000_000_000L / 60;
    private static final int MSG_REQUEST_FRAME = 1;

    private static final ThreadLocal<Frames> sThreadInstance = new ThreadLocal<>();

    private final Handler mHandler;
    /** The Choreographer's {@code mHandler} and {@code mDisplayEventReceiver}. */
    private final Handler mVsyncHandler;
    private final Runnable mVsync;
    private final Queue[] mQueues = new Queue[CALLBACK_COUNT];
    /** Callbacks taken from a queue for the frame being run; reused across frames. */
    private Object[] mRunActions = new Object[8];
    private Runnable mDriver;
    private boolean mFrameScheduled;
    private boolean mInFrame;
    /** The Looper is about to quit: no more frames (see {@link #stop}). */
    private boolean mStopped;
    private long mLastFrameTimeNanos;

    private Frames(Looper looper, Handler vsyncHandler, Runnable vsync) {
        mHandler = new Handler(looper, new Handler.Callback() {
            @Override
            public boolean handleMessage(Message msg) {
                scheduleFrame(SystemClock.uptimeMillis()); // MSG_REQUEST_FRAME
                return true;
            }
        });
        mVsyncHandler = vsyncHandler;
        mVsync = vsync;
        for (int i = 0; i < CALLBACK_COUNT; i++) {
            mQueues[i] = new Queue();
        }
    }

    /** The frame clock of the calling thread, which must have a Looper. */
    public static Frames current() {
        Frames frames = sThreadInstance.get();
        if (frames == null) {
            Choreographer.getInstance(); // makes the thread's clock (create)
            frames = sThreadInstance.get();
        }
        return frames;
    }

    /**
     * Makes the calling thread's frame clock; only its {@link Choreographer} does, with its
     * {@code mHandler} and {@code mDisplayEventReceiver} for the fallback's frame message.
     */
    public static Frames create(Looper looper, Handler vsyncHandler, Runnable vsync) {
        Frames frames = new Frames(looper, vsyncHandler, vsync);
        sThreadInstance.set(frames);
        return frames;
    }

    /** The fallback's frame message ran (the Choreographer's vsync receiver): runs a frame. */
    public void onVsync() {
        runFrame(System.nanoTime());
    }

    /**
     * Driver entry: runs one frame on the calling (main) thread. The display bridge calls it
     * on each Wayland frame callback, with {@code System.nanoTime()}-based time.
     */
    public static void doFrame(long frameTimeNanos) {
        current().runFrame(frameTimeNanos);
    }

    /**
     * Installs the calling thread's frame driver. {@code requestFrame} runs whenever a frame
     * is wanted and none is requested yet; the driver answers with {@link #doFrame}. Null
     * returns to the 60 Hz Handler fallback.
     */
    public static void setDriver(Runnable requestFrame) {
        Frames frames = current();
        frames.mDriver = requestFrame;
        frames.mVsyncHandler.removeCallbacks(frames.mVsync);
        if (frames.mFrameScheduled) {
            frames.mFrameScheduled = false;
            frames.scheduleFrame(SystemClock.uptimeMillis());
        }
    }

    /** Undoes {@link #stop}: the thread draws windows again (its display connected again). */
    public static void resume() {
        current().mStopped = false;
    }

    /**
     * Ends the calling thread's frame clock before its Looper quits: drops the queued
     * callbacks and the driver and posts nothing more, so no frame message reaches the
     * quitting queue. Later posts are dropped (until {@link #resume}).
     */
    public static void stop() {
        Frames frames = current();
        frames.mStopped = true;
        frames.mDriver = null;
        frames.mFrameScheduled = false;
        frames.mHandler.removeCallbacksAndMessages(null);
        frames.mVsyncHandler.removeCallbacks(frames.mVsync);
        for (Queue q : frames.mQueues) {
            q.clearFrom(0);
        }
    }

    /**
     * Whether no frame is scheduled or running and no callback (input, animation, traversal)
     * is due: nothing will draw or lay out until something new asks for it.
     */
    public boolean isIdle() {
        return !mFrameScheduled && !mInFrame && !hasDue(SystemClock.uptimeMillis());
    }

    /** Time of the frame being run, or of the last one. */
    public long getFrameTimeNanos() {
        return mLastFrameTimeNanos;
    }

    /**
     * Queues {@code action} (a {@code Runnable} or a {@code Choreographer.FrameCallback})
     * for the first frame at least {@code delayMillis} from now.
     */
    public void post(int type, Object action, Object token, long delayMillis) {
        if (action == null) {
            throw new IllegalArgumentException("action must not be null");
        }
        if (mStopped) {
            return;
        }
        final long now = SystemClock.uptimeMillis();
        final long due = now + Math.max(0, delayMillis);
        mQueues[type].add(action, token, due);
        if (due <= now) {
            scheduleFrame(now);
        } else {
            mHandler.sendMessageAtTime(asynchronous(MSG_REQUEST_FRAME), due);
        }
    }

    /** Removes queued callbacks matching {@code action} and {@code token} (null matches any). */
    public void remove(int type, Object action, Object token) {
        mQueues[type].remove(action, token);
    }

    private void scheduleFrame(long now) {
        if (mFrameScheduled || mInFrame || mStopped) {
            return; // runFrame reschedules when it ends.
        }
        if (!hasDue(now)) {
            return;
        }
        mFrameScheduled = true;
        if (FrameStats.ENABLED) {
            FrameStats.requested();
        }
        if (mDriver != null) {
            mDriver.run();
        } else {
            long next = (mLastFrameTimeNanos + FALLBACK_FRAME_NANOS - System.nanoTime())
                    / 1_000_000;
            // AOSP's vsync message: FrameDisplayEventReceiver.onVsync posts the same.
            Message msg = Message.obtain(mVsyncHandler, mVsync);
            msg.setAsynchronous(true);
            mVsyncHandler.sendMessageAtTime(msg, now + Math.max(0, next));
        }
    }

    /**
     * A frame message, asynchronous as Choreographer's are: a scheduled traversal's sync
     * barrier holds the thread's other messages back until the frame has run.
     */
    private Message asynchronous(int what) {
        Message msg = mHandler.obtainMessage(what);
        msg.setAsynchronous(true);
        return msg;
    }

    private boolean hasDue(long now) {
        for (Queue q : mQueues) {
            if (q.hasDue(now)) {
                return true;
            }
        }
        return false;
    }

    private void runFrame(long frameTimeNanos) {
        mFrameScheduled = false;
        mVsyncHandler.removeCallbacks(mVsync);
        mLastFrameTimeNanos = frameTimeNanos;
        mInFrame = true;
        if (FrameStats.ENABLED) {
            FrameStats.frameStart();
        }
        // Everything in the frame sees the frame's time as the animation clock (AOSP).
        AnimationUtils.lockAnimationClock(frameTimeNanos / 1_000_000L);
        try {
            for (int type = 0; type < CALLBACK_COUNT; type++) {
                final long now = SystemClock.uptimeMillis();
                Queue q = mQueues[type];
                if (mRunActions.length < q.count) {
                    mRunActions = new Object[q.count];
                }
                final int n = q.takeDue(now, mRunActions);
                for (int i = 0; i < n; i++) {
                    Object action = mRunActions[i];
                    mRunActions[i] = null;
                    if (action instanceof Choreographer.FrameCallback) {
                        ((Choreographer.FrameCallback) action).doFrame(frameTimeNanos);
                    } else {
                        ((Runnable) action).run();
                    }
                }
            }
        } finally {
            AnimationUtils.unlockAnimationClock();
            mInFrame = false;
            if (FrameStats.ENABLED) {
                FrameStats.frameEnd();
            }
        }
        scheduleFrame(SystemClock.uptimeMillis());
    }

    /** Callbacks of one type, in post order, as parallel arrays. */
    private static final class Queue {
        Object[] actions = new Object[4];
        Object[] tokens = new Object[4];
        long[] due = new long[4];
        int count;

        void add(Object action, Object token, long dueTime) {
            if (count == actions.length) {
                int n = count * 2;
                actions = java.util.Arrays.copyOf(actions, n);
                tokens = java.util.Arrays.copyOf(tokens, n);
                due = java.util.Arrays.copyOf(due, n);
            }
            actions[count] = action;
            tokens[count] = token;
            due[count] = dueTime;
            count++;
        }

        void remove(Object action, Object token) {
            int w = 0;
            for (int r = 0; r < count; r++) {
                boolean match = (action == null || actions[r] == action)
                        && (token == null || tokens[r] == token);
                if (!match) {
                    actions[w] = actions[r];
                    tokens[w] = tokens[r];
                    due[w] = due[r];
                    w++;
                }
            }
            clearFrom(w);
        }

        boolean hasDue(long now) {
            for (int i = 0; i < count; i++) {
                if (due[i] <= now) {
                    return true;
                }
            }
            return false;
        }

        /** Moves the callbacks due by {@code now} into {@code out}, in order; returns their count. */
        int takeDue(long now, Object[] out) {
            int n = 0;
            int w = 0;
            for (int r = 0; r < count; r++) {
                if (due[r] <= now) {
                    out[n++] = actions[r];
                } else {
                    actions[w] = actions[r];
                    tokens[w] = tokens[r];
                    due[w] = due[r];
                    w++;
                }
            }
            clearFrom(w);
            return n;
        }

        private void clearFrom(int newCount) {
            for (int i = newCount; i < count; i++) {
                actions[i] = null;
                tokens[i] = null;
            }
            count = newCount;
        }
    }
}
