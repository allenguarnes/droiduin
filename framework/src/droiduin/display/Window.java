package droiduin.display;

import android.content.res.Resources;
import android.graphics.Canvas;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.Log;

import droiduin.graphics.Debug;
import droiduin.graphics.DisplayList;
import droiduin.res.AppResources;
import droiduin.view.FrameSink;
import droiduin.view.Frames;
import droiduin.view.ViewRoot;

/**
 * An app task's window: a Wayland toplevel, or nothing when headless, that the resumed
 * Activity's {@link ViewRoot} draws into. Starting or returning to another Activity of the
 * task swaps its root in ({@link #attach}); the root it replaces stops drawing and loses
 * focus. As the root's {@link FrameSink}, each frame is recorded into a
 * {@link DisplayList}, turned into a Skia Picture and handed to the render thread. As the
 * {@link Frames} driver, it runs frames on Wayland frame callbacks: a request while a submitted
 * frame's callback is outstanding waits for it; otherwise the frame runs right away. Nothing
 * is drawn without a request. Sub-window surfaces ({@link SubWindow}) share this clock: their
 * outstanding callbacks also hold frames back, and the first callback from any surface runs
 * the next frame.
 *
 * <p>Configure events update the Resources' {@code DisplayMetrics} and {@code Configuration},
 * let the launcher handle the configuration change (it may relaunch the Activity), then
 * resize the root; close finishes the task. With {@code -Ddroiduin.snapshot=<png>},
 * the window is rasterized to that file once the app has settled, with the sub-windows open by
 * then drawn on top at their places, and the Activity finishes (this works headless too).
 * Settled means: after the first drawn frame, no frame drawn and no main-thread message due
 * for {@code droiduin.snapshot_settle_ms} (default 300), or at the latest
 * {@code droiduin.snapshot_max_ms} (default 3000) after that frame, so content an app loads
 * on a background thread and posts back is in the picture. An app that finishes first is
 * snapshotted at its last frame.
 */
public final class Window extends Surface implements FrameSink {
    private static final String TAG = "Window";
    /** Initial window size in dp: a phone-sized portrait window. */
    public static final int DEFAULT_WIDTH_DP = 420;
    public static final int DEFAULT_HEIGHT_DP = 900;
    private static final long SNAPSHOT_SETTLE_MS = Long.getLong("droiduin.snapshot_settle_ms",
            300);
    private static final long SNAPSHOT_MAX_MS = Long.getLong("droiduin.snapshot_max_ms", 3000);
    private static final long SNAPSHOT_POLL_MS = 25;
    /** How long startup waits for the compositor's first configure. */
    private static final int CONFIGURE_TIMEOUT_MS = 2000;
    /** Minimum spacing of frames run without a frame callback (after frames that drew nothing). */
    private static final long MIN_UNPACED_FRAME_MS = 16;

    /** Toplevel id; -1 when headless. */
    private int mId = -1;
    private final Resources mResources;
    private final String mSnapshot = System.getProperty("droiduin.snapshot");
    private final Handler mHandler = new Handler(Looper.myLooper());
    private final DisplayList mList = new DisplayList();
    private final Input mInput = new Input();
    private ViewRoot mRoot;
    private Runnable mFinish;
    private Runnable mConfigurationCallback;
    private boolean mCloseRequested;
    /** The compositor's last activation state, for roots swapped in later. */
    private boolean mFocused = true;

    private boolean mConfigured;
    private int mWidth;
    private int mHeight;
    private int mFrameWidth;
    private int mFrameHeight;
    /** A submitted frame's callback has not fired yet. */
    private boolean mCallbackPending;
    /** Frames asked for a frame that has not run yet. */
    private boolean mWanted;
    private boolean mUnpacedPosted;
    private long mLastFrameMs;
    /** The window driving {@link Frames}, and sub-window frame callbacks outstanding. */
    private static Window sDriver;
    private static int sSubCallbacks;
    private boolean mSnapshotPosted;
    private boolean mSnapshotWritten;
    /** Snapshot settling: when the first frame was drawn, and the last sign of activity. */
    private long mSnapshotStartMs;
    private long mLastBusyMs;
    private long mLastDrawMs;

    // Stats: first frame on screen, per-frame main-thread time.
    private boolean mFirstSubmitted;
    private boolean mFirstShown;
    private int mFrames;
    private long mFrameNanos;
    private long mMaxFrameNanos;

    private final Runnable mRequestFrame = new Runnable() {
        @Override
        public void run() {
            mWanted = true;
            maybeRunUnpaced();
        }
    };

    private final Runnable mUnpacedFrame = new Runnable() {
        @Override
        public void run() {
            mUnpacedPosted = false;
            runFrame();
        }
    };

    /** Polls until the app has settled, then writes the snapshot. */
    private final Runnable mSettleSnapshot = new Runnable() {
        @Override
        public void run() {
            long now = SystemClock.uptimeMillis();
            if (!Looper.myQueue().isIdle() || mLastDrawMs > mLastBusyMs) {
                mLastBusyMs = now;
            }
            if (now - mLastBusyMs >= SNAPSHOT_SETTLE_MS
                    || now - mSnapshotStartMs >= SNAPSHOT_MAX_MS) {
                mWriteSnapshot.run();
            } else {
                mHandler.postDelayed(this, SNAPSHOT_POLL_MS);
            }
        }
    };

    private final Runnable mWriteSnapshot = new Runnable() {
        @Override
        public void run() {
            if (mFinish == null || mSnapshotWritten) {
                return;
            }
            mSnapshotWritten = true;
            Canvas canvas = mList.beginRecording(mFrameWidth, mFrameHeight);
            mRoot.getView().draw(canvas);
            SubWindow.drawAll(canvas);
            mList.endRecording();
            Debug.renderPng(mList, mFrameWidth, mFrameHeight, mSnapshot);
            Log.i(TAG, "Snapshot " + mFrameWidth + "x" + mFrameHeight + " written to "
                    + mSnapshot);
            Runnable finish = mFinish;
            mFinish = null;
            finish.run();
        }
    };

    private Window(Resources resources) {
        mResources = resources;
    }

    /**
     * Connects to the Wayland display, opens a toplevel titled {@code title} and waits for
     * its first configure, which sets {@code resources}' metrics to the window's size and
     * density. Returns null when there is no display.
     */
    public static Window open(String title, String appId, Resources resources) {
        if (!Bridge.connect()) {
            return null;
        }
        Window w = new Window(resources);
        w.mId = Bridge.createWindow(w, title, appId, DEFAULT_WIDTH_DP, DEFAULT_HEIGHT_DP);
        if (w.mId < 0) {
            Bridge.disconnect();
            return null;
        }
        final long deadline = SystemClock.uptimeMillis() + CONFIGURE_TIMEOUT_MS;
        while (!w.mConfigured) {
            long left = deadline - SystemClock.uptimeMillis();
            if (left <= 0) {
                Log.w(TAG, "No configure from the compositor in " + CONFIGURE_TIMEOUT_MS
                        + " ms; using default metrics");
                break;
            }
            Bridge.poll((int) left);
        }
        return w;
    }

    /** A window with no display, for {@code droiduin.snapshot}; null when that is not set. */
    public static Window headless(Resources resources) {
        Window w = new Window(resources);
        return w.mSnapshot != null ? w : null;
    }

    /**
     * Makes {@code root} this window's content: it draws through this window, which drives
     * its frames and delivers input to it. {@code finish} runs when the window is closed. A
     * previously attached root stops drawing and loses window focus; a root that was shown
     * before gets the window's focus back.
     */
    public void attach(ViewRoot root, Runnable finish) {
        ViewRoot old = mRoot;
        if (old != null && old != root) {
            mInput.reset();
            old.setFrameSink(null);
            old.setWindowFocus(false);
        }
        mRoot = root;
        mFinish = finish;
        if (mId >= 0) {
            sDriver = this;
            Frames.setDriver(mRequestFrame);
            if (mConfigured) {
                root.setWindowSize(mWidth, mHeight);
            }
        }
        root.setFrameSink(this);
        if (old != root && root.getView().isAttachedToWindow()) {
            root.setWindowFocus(mFocused);
        }
        if (mCloseRequested) {
            finish.run();
        }
    }

    /**
     * {@code callback} runs after a configure changed the Resources' configuration of an
     * attached window, before the root is resized: it may relaunch the Activity, which
     * attaches a new root.
     */
    public void setConfigurationCallback(Runnable callback) {
        mConfigurationCallback = callback;
    }

    /** Destroys the window and closes the display connection; before the Looper quits. */
    public void close() {
        mInput.reset();
        if (mSnapshotPosted && !mSnapshotWritten) {
            // The app finished before it settled: its last frame is the snapshot.
            mSnapshotWritten = true;
            mHandler.removeCallbacks(mSettleSnapshot);
            Debug.renderPng(mList, mFrameWidth, mFrameHeight, mSnapshot);
            Log.i(TAG, "Snapshot " + mFrameWidth + "x" + mFrameHeight + " written to "
                    + mSnapshot + " (last frame: the app finished before settling)");
        }
        if (mId >= 0) {
            sDriver = null;
            // The Looper quits next: a frame still posted would run after that and post again
            // to the dead queue.
            mHandler.removeCallbacks(mUnpacedFrame);
            mUnpacedPosted = false;
            mWanted = false;
            Frames.stop();
            Bridge.disconnect();
            if (mFrames > 0) {
                Log.i(TAG, String.format("%d frames, main thread avg %.3f ms, max %.3f ms "
                        + "(traverse + record + submit)", mFrames,
                        mFrameNanos / 1e6 / mFrames, mMaxFrameNanos / 1e6));
            }
            mId = -1;
        }
    }

    ViewRoot root() {
        return mRoot;
    }

    Input input() {
        return mInput;
    }

    // ---- FrameSink ----

    @Override
    public Canvas begin(int width, int height) {
        mFrameWidth = width;
        mFrameHeight = height;
        return mList.beginRecording(width, height);
    }

    @Override
    public void end(Canvas canvas) {
        mList.endRecording();
        if (mId >= 0 && mConfigured) {
            // The display owns the picture from here, even if the submit fails.
            if (Bridge.submit(mId, mList.recordPicture())) {
                mCallbackPending = true;
                mFirstSubmitted = true;
            }
        }
        if (mSnapshot != null) {
            long now = SystemClock.uptimeMillis();
            mLastDrawMs = now;
            if (mFinish != null && !mSnapshotPosted) {
                // Once the app settles after this frame (sub-windows shown by then drawn too).
                mSnapshotPosted = true;
                mSnapshotStartMs = now;
                mLastBusyMs = now;
                mHandler.postDelayed(mSettleSnapshot, SNAPSHOT_POLL_MS);
            }
        }
    }

    /** A sub-window submitted a frame: frames wait for its callback too. */
    static void subSubmitted() {
        sSubCallbacks++;
    }

    /**
     * A sub-window's frame callback fired ({@code fired}: the next frame runs now, as for this
     * window's own callback), or its surface went away with one outstanding.
     */
    static void subCallbackDone(boolean fired) {
        sSubCallbacks--;
        if (sDriver == null) {
            return;
        }
        if (fired) {
            sDriver.runFrame();
        } else {
            sDriver.maybeRunUnpaced();
        }
    }

    // ---- frames ----

    private void maybeRunUnpaced() {
        if (!mWanted || !mConfigured || mCallbackPending || sSubCallbacks > 0 || mUnpacedPosted
                || mId < 0) {
            return;
        }
        mUnpacedPosted = true;
        // ponytail: frames that draw nothing get no callback, so they are paced by this floor.
        mHandler.postAtTime(mUnpacedFrame,
                Math.max(SystemClock.uptimeMillis(), mLastFrameMs + MIN_UNPACED_FRAME_MS));
    }

    private void runFrame() {
        if (!mWanted) {
            return;
        }
        mWanted = false;
        if (mUnpacedPosted) {
            mHandler.removeCallbacks(mUnpacedFrame);
            mUnpacedPosted = false;
        }
        mLastFrameMs = SystemClock.uptimeMillis();
        final long start = System.nanoTime();
        Frames.doFrame(start);
        if (mCallbackPending) {
            long took = System.nanoTime() - start;
            mFrames++;
            mFrameNanos += took;
            mMaxFrameNanos = Math.max(mMaxFrameNanos, took);
        }
    }

    // ---- display events (Bridge upcalls) ----

    void onConfigure(int width, int height, float density) {
        mConfigured = true;
        DisplayMetrics old = mResources.getDisplayMetrics();
        if (width != mWidth || height != mHeight || density != old.density) {
            mWidth = width;
            mHeight = height;
            DisplayMetrics m = new DisplayMetrics();
            m.setTo(old);
            m.density = density;
            m.scaledDensity = density;
            m.densityDpi = Math.round(DisplayMetrics.DENSITY_DEFAULT * density);
            m.xdpi = m.ydpi = DisplayMetrics.DENSITY_DEFAULT * density;
            m.widthPixels = width;
            m.heightPixels = height;
            mResources.updateConfiguration(AppResources.configuration(m), m);
            if (mRoot != null && mConfigurationCallback != null) {
                mConfigurationCallback.run();
            }
            if (mRoot != null) {
                mRoot.setWindowSize(width, height);
            }
        }
        maybeRunUnpaced();
    }

    void onFrame() {
        if (mFirstSubmitted && !mFirstShown) {
            mFirstShown = true;
            String launched = System.getProperty("droiduin.launch_ms");
            if (launched != null) {
                Log.i(TAG, "First frame on screen "
                        + (System.currentTimeMillis() - Long.parseLong(launched))
                        + " ms after launch");
            }
        }
        mCallbackPending = false;
        runFrame();
    }

    void onClose() {
        mInput.reset();
        if (mFinish != null) {
            Runnable finish = mFinish;
            mFinish = null;
            finish.run();
        } else {
            mCloseRequested = true;
        }
    }

    void onFocus(boolean focused) {
        mFocused = focused;
        if (!focused) {
            mInput.reset();
        }
        if (mRoot != null) {
            mRoot.setWindowFocus(focused);
        }
    }
}
