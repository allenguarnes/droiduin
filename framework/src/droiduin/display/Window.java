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
 * the window is rasterized to that file once the app has settled, with headless SurfaceView
 * surfaces composited below or above it and the sub-windows open by then drawn on top at their
 * places, and the Activity finishes (this works headless too).
 * Settled means: after the first drawn frame, no frame drawn, no main-thread message due and
 * no headless SurfaceView surface waiting for its first frame (its producer thread, GL or
 * canvas, is not seen by the main thread's queue)
 * for {@code droiduin.snapshot_settle_ms} (default 300), or at the latest
 * {@code droiduin.snapshot_max_ms} (default 3000) after that frame, so content an app loads
 * on a background thread and posts back is in the picture. An app that finishes first is
 * snapshotted at its last frame.
 *
 * <p>An opaque root ({@link FrameSink#setOpaque}) makes the toplevel opaque: its frames start
 * from black and, without SurfaceView holes, its surface is its opaque region. Until the first
 * root draws, the toplevel shows the launching activity's starting window
 * ({@link StartingWindow}), opaque unless that activity is translucent.
 *
 * <p>Desktop integration: the toplevel's {@code app_id} is the app's desktop file id; its
 * title follows the attached Activity's title ({@link #titleChanged}, else its label), and
 * dialogs take their own title or the app label. Droiduin's title bar takes the color at the
 * top edge of the attached root's first frame, so it blends with the app (a toolbar's or the
 * window background's solid color), else the Activity's status bar color, else neutral
 * ({@link #captionColor}); again when the status bar color changes
 * ({@link #captionColorChanged}) and the settings change (night mode).
 *
 * <p>Size: the display layer opens the window at the app's locked size (its size mode in the
 * Hub), else at the size it last had (in dp, kept in the app's data directory, when the Hub
 * remembers sizes), else at the Hub's default size, never below {@link #MIN_SIZE_DP}. The
 * shown activity's manifest shape ({@link #setShape}: its requested orientation, aspect ratio
 * limits, resizeability) may lock the window's shape: a floating window keeps it, a window
 * whose size the compositor forces is letterboxed. The configured size is the content's in
 * both cases, so the app's display size is never the bars'.
 *
 * <p>A dialog that is its task's root (the first root attached is a wrapped Activity window,
 * {@link ViewRoot#isWrapped}: an app whose launcher activity is a small prompt) gets a window
 * of its own size: the toplevel shows only the dialog and its shadow
 * ({@link ViewRoot#getShownBounds}, with what it is drawn over, and kept as it changes), can't
 * be resized, and has no dim since nothing is behind it; the content, the display the app
 * sees and measures the dialog against, keeps the window's size, as a phone's screen does. Once
 * a root that fills the window is attached (the prompt went on to the app's full window) the
 * whole window shows again, at its usual size and under the usual sizing rules, for the rest
 * of the task; the app's window state remembers that, and its next task opens as a full
 * window from the start, with the prompt floating in it.
 */
public final class Window extends Surface implements FrameSink {
    private static final String TAG = "Window";
    /** Smallest window size in dp, both ways (the display layer's minimum too). */
    public static final int MIN_SIZE_DP = 200;
    /** Largest remembered size in dp: larger values in the size file are ignored. */
    private static final int MAX_SIZE_DP = 16384;
    /** The remembered window size, in the app's data directory. */
    private static final String SIZE_FILE = ".droiduin_window";
    private static final long SNAPSHOT_SETTLE_MS = Long.getLong("droiduin.snapshot_settle_ms",
            300);
    private static final long SNAPSHOT_MAX_MS = Long.getLong("droiduin.snapshot_max_ms", 3000);
    private static final long SNAPSHOT_POLL_MS = 25;
    /** The app's label: the first window's title, and the title of untitled dialogs. */
    private static String sAppLabel = "";
    /** The task's window, for titles and the default display's output. */
    private static Window sMain;
    /** A screen wake lock is held ({@link #setScreenWakeLock}). */
    private static boolean sScreenWakeLock;
    /** Titles set on decor views ({@link #titleChanged}), for when their root is attached. */
    private static final java.util.WeakHashMap<android.view.View, String> sTitles =
            new java.util.WeakHashMap<>();
    /** How long startup waits for the compositor's first configure. */
    private static final int CONFIGURE_TIMEOUT_MS = 2000;
    /** Minimum spacing of frames run without a frame callback (after frames that drew nothing). */
    private static final long MIN_UNPACED_FRAME_MS = 16;
    /**
     * The same spacing while the window is hidden: a frame callback an app posts every frame
     * (a frame-rate monitor) no longer ticks at the display rate in the background. Frames
     * that draw wait for the compositor's frame callback, which a hidden window doesn't get.
     */
    private static final long HIDDEN_UNPACED_FRAME_MS = 1000;
    /**
     * How long a shown window's frame callback may stay unanswered before the next wanted
     * frame runs without it. A compositor that doesn't repaint the surface doesn't answer
     * (headless KWin never does), and Android's vsync always comes: input batched for the
     * next frame, and a frame an app posted, must not wait forever. Long enough that a
     * callback merely late under load still paces frames (three 60 Hz periods); while the
     * callback stays unanswered, frames come this far apart.
     */
    private static final long STALLED_CALLBACK_MS = 50;
    /**
     * A frame callback sooner than this share of the output's refresh period after the last
     * display-paced frame ({@link #mPacedNanos}) came without the compositor waiting for a
     * refresh (KWin can answer at once for a window it doesn't show): that frame waits for the
     * period, as Android's vsync never runs frames faster than the display refreshes. Measured
     * from paced frames, not from any frame: a frame run without a callback (after one that
     * drew nothing, or after idle) starts anywhere in the refresh period, and its callback,
     * at the next refresh, used to count as early when that came soon after it. The frame then
     * waited a period from its own start, so every frame after it kept the same phase: in a
     * scroll begun from idle, frames started up to a whole period after the refresh, which
     * left them that much less time before the next one (and added it to the latency).
     */
    private static final double EARLY_SHARE = 0.75;

    /** Toplevel id; -1 when headless. */
    private int mId = -1;
    private final Resources mResources;
    private final String mSnapshot = System.getProperty("droiduin.snapshot");
    private final Handler mHandler = new Handler(Looper.myLooper());
    private final DisplayList mList = DisplayList.forWindow();
    private final Input mInput = new Input();
    private ViewRoot mRoot;
    private Runnable mFinish;
    private Runnable mConfigurationCallback;
    private Runnable mRestartCallback;
    /**
     * The size menu chose another size ({@link #onRestart}): the configures and fold changes
     * until {@link #mRestart} runs are that size, which the app restarts at.
     */
    private boolean mRestarting;
    private final Runnable mRestart = new Runnable() {
        @Override
        public void run() {
            mRestarting = false;
            if (mRoot != null && mRestartCallback != null) {
                mRestartCallback.run();
            }
            if (mRoot != null && mConfigured) {
                mRoot.setWindowSize(mWidth, mHeight);
            }
        }
    };
    /** {@link #foldPosture}. */
    private int mFoldPosture;
    private Runnable mVisibilityCallback;
    /** The compositor shows the window (not suspended, on an output). */
    private boolean mVisible = true;
    private boolean mCloseRequested;
    /** The compositor's last activation state, for roots swapped in later. */
    private boolean mFocused = true;
    /** Opacity last told to the display ({@link #setOpaque}). */
    private boolean mOpaque;
    private boolean mHoles;

    private boolean mConfigured;
    private int mWidth;
    private int mHeight;
    private int mFrameWidth;
    private int mFrameHeight;
    /** A submitted frame's callback has not fired yet. */
    private boolean mCallbackPending;
    /** Frames submitted, for the stats of frames that drew. */
    private int mSubmits;
    /** When the last frame was submitted, by this window or a sub-window. */
    private static long sSubmittedMs;
    /** The posted {@link #mUnpacedFrame} runs past an unanswered frame callback. */
    private boolean mStalled;
    /** Frames asked for a frame that has not run yet. */
    private boolean mWanted;
    private boolean mUnpacedPosted;
    /** {@link #mCallbackFrame} is posted. */
    private boolean mCallbackFramePosted;
    private long mLastFrameMs;
    /**
     * When the last frame paced by the display began: one a frame callback ran, or one an early
     * callback deferred to the refresh period after the paced frame before it. 0: none yet.
     */
    private long mPacedNanos;
    /** The posted {@link #mUnpacedFrame} is an early callback's deferred frame. */
    private boolean mDeferred;
    /** Frame callbacks answered early in a row ({@link #EARLY_SHARE}); logged once at 60. */
    private int mEarly;
    private boolean mEarlyLogged;
    /** The window driving {@link Frames}, and sub-window frame callbacks outstanding. */
    private static Window sDriver;
    private static int sSubCallbacks;
    /** What runs once the last overlay window closes: the app's end, deferred by them. */
    private static Runnable sAfterOverlays;
    private boolean mSnapshotPosted;
    private boolean mSnapshotWritten;
    /** Snapshot settling: when the first frame was drawn, and the last sign of activity. */
    private long mSnapshotStartMs;
    private long mLastBusyMs;
    private long mLastDrawMs;

    /** The title bar color last sent; -1: none yet. */
    private long mCaptionColor = -1;
    /** The root attached last has not drawn yet: its first frame sets the bar's color. */
    private boolean mCaptionPending;

    /** The window may still be cropped to a dialog root: no root that fills it shown yet. */
    private boolean mDialogRoot = true;
    /**
     * What the toplevel shows of the content while cropped (px), or null for all of it, and
     * the dialog's card in it.
     */
    private android.graphics.Rect mCrop;
    private final android.graphics.Rect mCard = new android.graphics.Rect();
    /** Reused by {@link #updateCrop}, which runs every frame while cropping. */
    private final android.graphics.Rect mNewCrop = new android.graphics.Rect();
    private final android.graphics.Rect mNewCard = new android.graphics.Rect();
    private final android.graphics.Rect mRootShown = new android.graphics.Rect();
    private final android.graphics.Rect mRootCard = new android.graphics.Rect();
    /** A dialog root of the app went on to a full window (remembered in the size file). */
    private boolean mLedToFull;

    /** Size memory: the size file, the title shown, and the last floating size in dp. */
    private java.io.File mSizeFile;
    private String mTitle;
    private int mFloatingWidthDp;
    private int mFloatingHeightDp;
    private boolean mMaximized;
    private boolean mStateFloating;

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

    /** The frame a frame callback started ({@link #postCallbackFrame}). */
    private final Runnable mCallbackFrame = new Runnable() {
        @Override
        public void run() {
            mCallbackFramePosted = false;
            runFrame();
        }
    };

    private final Runnable mUnpacedFrame = new Runnable() {
        @Override
        public void run() {
            mUnpacedPosted = false;
            mStalled = false;
            if (mDeferred) {
                mDeferred = false;
                mPacedNanos = System.nanoTime();
            }
            runFrame();
        }
    };

    /** Polls until the app has settled, then writes the snapshot. */
    private final Runnable mSettleSnapshot = new Runnable() {
        @Override
        public void run() {
            long now = SystemClock.uptimeMillis();
            // A SurfaceView surface still without a frame is the app drawing, off this thread.
            if (!Looper.myQueue().isIdle() || mLastDrawMs > mLastBusyMs
                    || Subsurface.headlessPending()) {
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
            // As a compositor stacks them: SurfaceView surfaces below the window, the window
            // in its own layer (its holes clear to them), surfaces on top, then sub-windows.
            Subsurface.drawHeadless(canvas, false);
            int layer = canvas.saveLayer(null, null);
            mRoot.drawContent(canvas);
            canvas.restoreToCount(layer);
            Subsurface.drawHeadless(canvas, true);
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
     * density. Until the app's first frame, the toplevel shows the starting window of an
     * activity themed {@code theme} ({@link StartingWindow}; {@code appIcon} gives the app's
     * icon) and, unless that activity is translucent, is opaque. With {@code parent} (another
     * app's window handle, see {@link #exportedHandle}) the toplevel is a modal child of that
     * window: an activity started in the other app's task. Returns null when there is no
     * display.
     */
    public static Window open(String title, String packageName, Resources resources, int theme,
            java.util.function.IntSupplier appIcon, String parent) {
        sAppLabel = title;
        // A new task: an end that waited for overlay windows is called off.
        sAfterOverlays = null;
        if (!Bridge.connect()) {
            return null;
        }
        Window w = new Window(resources);
        w.mTitle = title;
        w.mSizeFile = new java.io.File(android.os.Environment.appDataDirectory(packageName),
                SIZE_FILE);
        int[] size = readSize(w.mSizeFile);
        w.mFloatingWidthDp = size[0];
        w.mFloatingHeightDp = size[1];
        w.mLedToFull = size[3] != 0;
        // A dialog as the first activity: the toplevel is of fixed size from the start.
        final boolean dialog = !w.mLedToFull && isFloating(resources, theme);
        w.mId = Bridge.createWindow(w, title, packageName, size[0], size[1], size[2] != 0,
                dialog);
        if (w.mId < 0) {
            Bridge.disconnect();
            return null;
        }
        sMain = w;
        // Before its first buffer, so the compositor maps it over the caller.
        if (parent != null) {
            Bridge.setForeignParent(w.mId, parent, true);
        }
        w.updateIdleInhibit();
        // Before the configure: the window's first buffer shows it.
        StartingWindow starting = StartingWindow.resolve(resources, theme, appIcon);
        if (starting != null) {
            w.setOpaque(true, false);
            Bridge.setStarting(w.mId, starting.color, 0);
            if (starting.themed) {
                w.mCaptionColor = starting.color;
                Bridge.setCaptionColor(w.mId, starting.color);
            }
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
        if (starting != null && starting.hasPicture() && w.mConfigured) {
            // At the configured size and density.
            long picture = starting.record(resources, w.mWidth, w.mHeight);
            if (picture != 0) {
                Bridge.setStarting(w.mId, starting.color, picture);
            }
        }
        return w;
    }

    /** Whether an activity themed {@code theme} (0: none) has a floating (dialog) window. */
    private static boolean isFloating(Resources resources, int theme) {
        if (theme == 0) {
            return false;
        }
        try {
            Resources.Theme t = resources.newTheme();
            t.applyStyle(theme, true);
            android.util.TypedValue v = new android.util.TypedValue();
            return t.resolveAttribute(android.R.attr.windowIsFloating, v, true)
                    && v.type == android.util.TypedValue.TYPE_INT_BOOLEAN && v.data != 0;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Main thread: a connection droiduin-system passed with an activity start to the caller's
     * display (null for none), for this process's next window when it has no display.
     */
    public static void offerDisplay(android.os.ParcelFileDescriptor socket) {
        if (socket != null) {
            Bridge.offer(socket);
        }
    }

    /**
     * Whether {@link #open} can open a window: not a {@code droiduin.headless} run, and a
     * display named or offered ({@link #offerDisplay}).
     */
    public static boolean hasDisplay() {
        return Bridge.hasDisplay();
    }

    /**
     * A window with no display, for {@code droiduin.snapshot} or the explorer
     * ({@code droiduin.explore}), which needs frames drawn; null when neither is set.
     */
    public static Window headless(Resources resources) {
        Window w = new Window(resources);
        return w.mSnapshot != null || droiduin.explore.Explorer.ENABLED ? w : null;
    }

    /**
     * The remembered size: width and height in dp and 1 if maximized, else zeros; then 1 if a
     * dialog root went on to a full window. The file holds
     * {@code "<width> <height> <maximized 0|1>"}, then {@code " 1"} when a dialog root went on
     * to a full window.
     */
    private static int[] readSize(java.io.File file) {
        int[] size = {0, 0, 0, 0};
        try {
            String[] v = new String(java.nio.file.Files.readAllBytes(file.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8).trim().split(" ");
            size[3] = v.length > 3 && v[3].equals("1") ? 1 : 0;
            int width = Integer.parseInt(v[0]);
            int height = Integer.parseInt(v[1]);
            if (width >= MIN_SIZE_DP && height >= MIN_SIZE_DP && width <= MAX_SIZE_DP
                    && height <= MAX_SIZE_DP) {
                size[0] = width;
                size[1] = height;
                size[2] = v.length > 2 && v[2].equals("1") ? 1 : 0;
                if (Log.DIAGNOSTICS) {
                    Log.i(TAG, "Restored window size " + width + "x" + height + " dp"
                            + (size[2] != 0 ? ", maximized" : ""));
                }
            }
        } catch (java.io.IOException | RuntimeException e) {
            // No size remembered yet, or an unreadable file: the default size.
        }
        return size;
    }

    /**
     * Remembers the last floating size (and whether the window was maximized), and whether a
     * dialog root went on to a full window (with no size, 0 x 0, when it never floated).
     */
    private void saveSize() {
        if (mSizeFile == null || !mLedToFull && (mFloatingWidthDp < MIN_SIZE_DP
                || mFloatingHeightDp < MIN_SIZE_DP)) {
            return;
        }
        String text = mFloatingWidthDp + " " + mFloatingHeightDp + " " + (mMaximized ? 1 : 0)
                + (mLedToFull ? " 1" : "");
        try {
            java.io.File tmp = new java.io.File(mSizeFile.getPath() + ".tmp");
            java.nio.file.Files.write(tmp.toPath(),
                    text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            java.nio.file.Files.move(tmp.toPath(), mSizeFile.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            if (Log.DIAGNOSTICS) {
                Log.i(TAG, "Saved window size " + mFloatingWidthDp + "x" + mFloatingHeightDp
                        + " dp" + (mMaximized ? ", maximized" : ""));
            }
        } catch (java.io.IOException e) {
            Log.w(TAG, "Cannot save the window size: " + e);
        }
    }

    /** The task's window id, or -1 when headless. */
    static int mainId() {
        Window w = sMain;
        return w != null ? w.mId : -1;
    }

    /**
     * {@code decor}'s window has a new title ({@code Window.setTitle}, which
     * {@code Activity.setTitle} calls): the toplevel it is shown in, now or once it is
     * attached, takes it (dialogs have no title bar). Empty titles fall back to the app label.
     */
    public static void titleChanged(android.view.View decor, CharSequence title) {
        if (decor == null) {
            return;
        }
        String text = title != null && title.length() > 0 ? title.toString() : sAppLabel;
        sTitles.put(decor, text);
        Surface s = Bridge.surfaceOfView(decor);
        if (s instanceof Window w) {
            w.showTitle(text);
        }
    }

    /**
     * {@code decor}'s window has a new status bar color ({@code Window.setStatusBarColor}):
     * the title bar it is shown under, if any, takes it.
     */
    public static void captionColorChanged(android.view.View decor) {
        Surface s = decor != null ? Bridge.surfaceOfView(decor) : null;
        if (s instanceof Window w) {
            w.showCaptionColor(false);
        }
    }

    /** The settings changed: the title bar follows the night mode. */
    public static void settingsChanged() {
        if (sMain != null) {
            sMain.showCaptionColor(true);
        }
    }

    /** Sends the attached root's bar color; {@code always}: even when unchanged. */
    private void showCaptionColor(boolean always) {
        if (mId < 0 || mRoot == null) {
            return;
        }
        int color = captionColor(mRoot.getView());
        if (always || color != mCaptionColor) {
            mCaptionColor = color;
            Bridge.setCaptionColor(mId, color);
        }
    }

    /**
     * The color for the title bar over {@code decor}: the solid color at the middle of its top
     * edge (the background of the innermost view there that has one: a toolbar, the window
     * background), else, when that background is not a known solid color, the Activity's
     * opaque status bar color (a Material theme's {@code colorPrimaryDark}; black is a
     * pre-Material theme's default and doesn't count), else 0 (the neutral bar).
     */
    private static int captionColor(android.view.View decor) {
        long top = topColor(decor, decor.getWidth() / 2f, 0.5f);
        if (top >= 0) {
            return top >>> 24 == 0xff ? (int) top : 0;
        }
        android.content.Context c = decor.getContext();
        while (c instanceof android.content.ContextWrapper wrapper
                && !(c instanceof android.app.Activity)) {
            c = wrapper.getBaseContext();
        }
        if (c instanceof android.app.Activity activity && activity.getWindow() != null) {
            int status = activity.getWindow().getStatusBarColor();
            if (status >>> 24 == 0xff && status != 0xff000000) {
                return status;
            }
        }
        return 0;
    }

    /** {@link #topColor}: no view there has a background, or its color is unknown. */
    static final long NO_BACKGROUND = -1;
    static final long UNKNOWN_COLOR = -2;

    /**
     * The background color (ARGB, as an unsigned value) of the innermost view at
     * ({@code x}, {@code y}) in {@code v} that has a background, {@link #UNKNOWN_COLOR} when
     * that background is not a solid color, or {@link #NO_BACKGROUND}.
     */
    private static long topColor(android.view.View v, float x, float y) {
        if (v instanceof android.view.ViewGroup g) {
            for (int i = g.getChildCount() - 1; i >= 0; i--) {
                android.view.View child = g.getChildAt(i);
                float cx = x + g.getScrollX() - child.getLeft();
                float cy = y + g.getScrollY() - child.getTop();
                if (child.getVisibility() == android.view.View.VISIBLE && cx >= 0 && cy >= 0
                        && cx < child.getWidth() && cy < child.getHeight()) {
                    long inner = topColor(child, cx, cy);
                    if (inner != NO_BACKGROUND) {
                        return inner;
                    }
                    break;
                }
            }
        }
        return solidColor(v.getBackground());
    }

    /**
     * The color (ARGB, as an unsigned value) background {@code bg} fills its bounds with:
     * {@link #UNKNOWN_COLOR} when it is not a solid color, {@link #NO_BACKGROUND} for none.
     */
    static long solidColor(android.graphics.drawable.Drawable bg) {
        if (bg == null) {
            return NO_BACKGROUND;
        }
        if (bg instanceof android.graphics.drawable.ColorDrawable d) {
            return d.getColor() & 0xffffffffL;
        }
        if (bg instanceof android.graphics.drawable.GradientDrawable d && d.getColor() != null
                && d.getColors() == null) {
            return d.getColor().getDefaultColor() & 0xffffffffL;
        }
        return UNKNOWN_COLOR;
    }

    private void showTitle(String title) {
        if (mId >= 0 && !title.equals(mTitle)) {
            mTitle = title;
            Bridge.setTitle(mId, title);
        }
    }

    /** The title of a root being attached: its window's title, else its Activity's. */
    private static String titleOf(ViewRoot root) {
        String title = sTitles.get(root.getView());
        if (title != null) {
            return title;
        }
        android.content.Context c = root.getView().getContext();
        while (c instanceof android.content.ContextWrapper wrapper) {
            if (c instanceof android.app.Activity activity) {
                CharSequence t = activity.getTitle();
                return t != null && t.length() > 0 ? t.toString() : sAppLabel;
            }
            c = wrapper.getBaseContext();
        }
        return null;
    }

    /**
     * Asks the compositor to focus this window (an Activity started in response to input or
     * a notification action); nothing when it has focus or there is no display.
     */
    public void requestActivation() {
        if (mId >= 0 && !mFocused) {
            Bridge.activate(mId);
        }
    }

    /**
     * The handle of this process's task window for other processes (xdg-foreign): their
     * dialogs, and activities this app starts in other apps' processes, attach to it. Null
     * before the window is exported, or when the compositor can't tie windows together.
     */
    public static String exportedHandle() {
        return Bridge.parentHandle();
    }

    /** Asks the compositor to minimize this window; nothing when there is no display. */
    public void minimize() {
        if (mId >= 0) {
            Bridge.minimize(mId);
        }
    }

    /** As {@link #requestActivation()}, with a token another client handed over. */
    public void requestActivation(String token) {
        if (mId >= 0 && !mFocused) {
            Bridge.activate(mId, token);
        }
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
        if (mDialogRoot && (mLedToFull || !root.isWrapped())) {
            showWhole(old != null);
        }
        if (mId >= 0) {
            String title = titleOf(root);
            if (title != null) {
                showTitle(title);
            }
            mCaptionPending = true;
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

    /** Whether {@code root} is this window's content ({@link #attach}). */
    public boolean isAttached(ViewRoot root) {
        return mRoot == root;
    }

    /**
     * A root that fills the window is shown ({@code full}: after a dialog root), or the app's
     * dialog roots go on to one: the window shows all of its content from now on.
     */
    private void showWhole(boolean full) {
        mDialogRoot = false;
        mCrop = null;
        if (mId >= 0) {
            // Also when it opened cropped to all of it (Bridge.createWindow's dialog).
            Bridge.setCrop(mId, null, null);
        }
        if (full && !mLedToFull) {
            mLedToFull = true;
            if (Log.DIAGNOSTICS) {
                Log.i(TAG, "The dialog root went on to a full window; remembered");
            }
            saveSize();
        }
    }

    /**
     * Crops the toplevel to what the attached dialog root shows, with the dialog roots it is
     * drawn over ({@link ViewRoot#getUnderlay}), before its frame is submitted; a root among
     * them that fills the window ({@code Window.setLayout} to match it) ends the cropping.
     */
    private void updateCrop() {
        if (mId < 0 || mRoot == null) {
            return;
        }
        final android.graphics.Rect crop = mNewCrop;
        final android.graphics.Rect card = mNewCard;
        crop.setEmpty();
        card.setEmpty();
        for (ViewRoot root = mRoot; root != null; root = root.getUnderlay()) {
            if (!root.isWrapped()) {
                showWhole(true);
                return;
            }
            root.getShownBounds(mRootShown, mRootCard);
            crop.union(mRootShown);
            card.union(mRootCard);
        }
        if (crop.isEmpty() || crop.equals(mCrop) && card.equals(mCard)) {
            return;
        }
        mCrop = new android.graphics.Rect(crop);
        mCard.set(card);
        Bridge.setCrop(mId, crop, card);
    }

    /**
     * The window now shows an activity with these {@code ActivityInfo} values (its requested
     * orientation, aspect ratio limits, resizeability): the app's size mode may lock the
     * window's shape for it. With {@code now} (an activity about to be created), a size change
     * applies before this returns; otherwise it arrives as a configure, like any resize.
     */
    public void setShape(int orientation, float minAspect, float maxAspect, boolean resizeable,
            boolean now) {
        if (mId < 0) {
            return;
        }
        int[] size = Bridge.setShape(mId, orientation, minAspect, maxAspect, resizeable, !now);
        if (size != null && now) {
            onConfigure(size[0], size[1], mResources.getDisplayMetrics().density);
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

    /**
     * {@code callback} runs when the user chose another size in the size menu, after the
     * window took it (its Resources have the new configuration), instead of the configuration
     * callback: the app restarts at the new size, as after Android's per-app aspect ratio
     * setting. Dragging the window's edge is a configuration change.
     */
    public void setRestartCallback(Runnable callback) {
        mRestartCallback = callback;
    }

    /** {@code callback} runs when the window is hidden or shown again ({@link #isVisible}). */
    public void setVisibilityCallback(Runnable callback) {
        mVisibilityCallback = callback;
    }

    /**
     * Whether the compositor shows the window: false while it is suspended (minimized,
     * covered, on another workspace) or on no output. A hidden window gets no frames.
     */
    public boolean isVisible() {
        return mVisible;
    }

    /**
     * Destroys the window and closes the display connection; before the Looper quits. While
     * an overlay window is shown, only this window goes: the connection stays for the
     * overlays, frames go on without this window's clock, and the app's end waits for them
     * ({@link #afterOverlays}).
     */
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
            mHandler.removeCallbacks(mCallbackFrame);
            mCallbackFramePosted = false;
            mWanted = false;
            saveSize();
            if (SubWindow.anyOverlayShown()) {
                Frames.setDriver(null);
                Bridge.destroy(mId);
            } else {
                Frames.stop();
                Bridge.disconnect();
            }
            sMain = null;
            if (mFrames > 0 && Log.DIAGNOSTICS) {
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

    @Override
    int id() {
        return mId;
    }

    /** The task's window also keeps the screen on while a screen wake lock is held. */
    @Override
    boolean keepsScreenOn() {
        return super.keepsScreenOn() || (this == sMain && sScreenWakeLock);
    }

    /**
     * A screen wake lock ({@code PowerManager} {@code SCREEN_*} or {@code FULL_WAKE_LOCK}) is
     * held, or none is any more: the task's window inhibits idle while it is visible. Main
     * thread only.
     */
    public static void setScreenWakeLock(boolean held) {
        sScreenWakeLock = held;
        if (sMain != null) {
            sMain.updateIdleInhibit();
        }
    }

    Input input() {
        return mInput;
    }

    @Override
    String describe() {
        return "top-level \"" + mTitle + "\"";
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
        if (mDialogRoot) {
            updateCrop();
        }
        if (mCaptionPending) {
            // Laid out and drawn: the color at its top edge is known.
            mCaptionPending = false;
            showCaptionColor(false);
        }
        if (mId >= 0 && mConfigured) {
            // The display owns the picture from here, even if the submit fails.
            if (Bridge.submit(mId, mList.recordPicture())) {
                mCallbackPending = true;
                mSubmits++;
                sSubmittedMs = SystemClock.uptimeMillis();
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

    @Override
    public void setOpaque(boolean opaque, boolean holes) {
        if (mId >= 0 && (opaque != mOpaque || holes != mHoles)) {
            mOpaque = opaque;
            mHoles = holes;
            Bridge.setOpaque(mId, opaque, holes);
        }
    }

    /**
     * Runs {@code end} (the app's end, after its last Activity window closed) now, or once
     * the last overlay window closes when one is shown: an overlay keeps the app running, as
     * the service showing it does on Android. Opening a new task window calls it off.
     */
    public static void afterOverlays(Runnable end) {
        if (SubWindow.anyOverlayShown()) {
            Log.i(TAG, "Overlay windows still shown; the app ends when they close");
            sAfterOverlays = end;
        } else {
            end.run();
        }
    }

    /**
     * The last overlay window closed. Without a task window the display connection closes,
     * and an end that waited for the overlays runs.
     */
    static void overlaysGone() {
        if (sMain != null) {
            return;
        }
        final Runnable end = sAfterOverlays;
        sAfterOverlays = null;
        if (end != null) {
            Frames.stop();
        }
        Bridge.disconnect();
        if (end != null) {
            end.run();
        }
    }

    /** A sub-window submitted a frame: frames wait for its callback too. */
    static void subSubmitted() {
        sSubCallbacks++;
        sSubmittedMs = SystemClock.uptimeMillis();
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
            sDriver.cancelStalled();
            sDriver.postCallbackFrame();
        } else {
            sDriver.maybeRunUnpaced();
        }
    }

    // ---- frames ----

    private void maybeRunUnpaced() {
        if (!mWanted || !mConfigured || mUnpacedPosted || mCallbackFramePosted || mId < 0) {
            return;
        }
        long at = SystemClock.uptimeMillis();
        mStalled = mCallbackPending || sSubCallbacks > 0;
        if (mStalled) {
            // A hidden window's frames keep waiting: it gets no callback until shown again.
            if (!mVisible) {
                mStalled = false;
                return;
            }
            at = Math.max(at, sSubmittedMs + STALLED_CALLBACK_MS);
        }
        mUnpacedPosted = true;
        // ponytail: frames that draw nothing get no callback, so they are paced by this floor.
        long floor = mVisible ? MIN_UNPACED_FRAME_MS : HIDDEN_UNPACED_FRAME_MS;
        postUnpacedFrame(Math.max(at, mLastFrameMs + floor));
    }

    /** A frame callback came: a frame posted to run without it is called off. */
    private void cancelStalled() {
        if (mStalled) {
            mStalled = false;
            mUnpacedPosted = false;
            mHandler.removeCallbacks(mUnpacedFrame);
        }
    }

    /**
     * Posts {@link #mUnpacedFrame} for {@code uptimeMillis}, asynchronous as a vsync is on
     * Android, so a scheduled traversal's sync barrier doesn't hold the frame back.
     */
    private void postUnpacedFrame(long uptimeMillis) {
        final android.os.Message msg = android.os.Message.obtain(mHandler, mUnpacedFrame);
        msg.setAsynchronous(true);
        mHandler.sendMessageAtTime(msg, uptimeMillis);
    }

    /**
     * Runs the next frame for a frame callback as AOSP's Choreographer does for a vsync
     * ({@code FrameDisplayEventReceiver.onVsync}): as an asynchronous message at the callback's
     * time, not inline in the poll that read it, so messages queued before it run first. An
     * Activity's first frame (its decor's attach, which posts the actions views queued before
     * it, such as the options menu's preparation) then comes after the service connections
     * and other work its onCreate posted.
     */
    private void postCallbackFrame() {
        if (mCallbackFramePosted) {
            return;
        }
        mCallbackFramePosted = true;
        final android.os.Message msg = android.os.Message.obtain(mHandler, mCallbackFrame);
        msg.setAsynchronous(true);
        mHandler.sendMessageAtTime(msg, SystemClock.uptimeMillis());
    }

    private void runFrame() {
        if (!mWanted) {
            return;
        }
        mWanted = false;
        mStalled = false;
        if (mUnpacedPosted) {
            mDeferred = false;
            mHandler.removeCallbacks(mUnpacedFrame);
            mUnpacedPosted = false;
        }
        mLastFrameMs = SystemClock.uptimeMillis();
        final long start = System.nanoTime();
        final int submits = mSubmits;
        Frames.doFrame(start);
        if (mSubmits != submits) {
            long took = System.nanoTime() - start;
            mFrames++;
            mFrameNanos += took;
            mMaxFrameNanos = Math.max(mMaxFrameNanos, took);
        }
    }

    // ---- display events (Bridge upcalls) ----

    /** The toplevel state of the configure that follows. */
    void onState(boolean maximized, boolean floating) {
        mMaximized = maximized;
        mStateFloating = floating;
    }

    /**
     * The size menu's Foldable preview: the hinge's posture ({@code droiduin.app.TaskLayout}'s
     * {@code FOLD_*}; {@code FOLD_NONE} while off).
     */
    public int foldPosture() {
        return mFoldPosture;
    }

    void onFold(int posture) {
        if (posture != mFoldPosture) {
            mFoldPosture = posture;
            if (!mRestarting) {
                droiduin.app.TaskLayout.foldChanged();
            }
        }
    }

    /**
     * The size menu chose another size: the size and fold events of the same dispatch are
     * applied to the Resources only, then (before any frame) the app restarts at them
     * ({@link #setRestartCallback}).
     */
    void onRestart() {
        if (!mRestarting) {
            mRestarting = true;
            mHandler.postAtFrontOfQueue(mRestart);
        }
    }

    /**
     * The window's size in px and its density, a standard {@code densityDpi} over 160 (the
     * native side snaps it), kept as Android has it: {@code density == densityDpi / 160}
     * exactly.
     */
    void onConfigure(int width, int height, float density) {
        final int dpi = Math.round(DisplayMetrics.DENSITY_DEFAULT * density);
        density = dpi * DisplayMetrics.DENSITY_DEFAULT_SCALE;
        mConfigured = true;
        if (this == sMain) {
            Output.modes(); // the refresh period frames keep to
        }
        if (mStateFloating && density > 0) {
            mFloatingWidthDp = Math.round(width / density);
            mFloatingHeightDp = Math.round(height / density);
        }
        DisplayMetrics old = mResources.getDisplayMetrics();
        if (width != mWidth || height != mHeight || density != old.density) {
            mWidth = width;
            mHeight = height;
            setMetrics(mResources, width, height, dpi);
            // While restarting, mRestart sizes the root once the app restarted at this size.
            if (!mRestarting && mRoot != null) {
                if (mConfigurationCallback != null) {
                    mConfigurationCallback.run();
                }
                if (mRoot != null) {
                    mRoot.setWindowSize(width, height);
                }
            }
        }
        maybeRunUnpaced();
    }

    /**
     * Sets {@code res}'s display metrics to {@code width} x {@code height} px at {@code dpi}
     * ({@code density == dpi / 160}), and its configuration with them.
     */
    static void setMetrics(Resources res, int width, int height, int dpi) {
        final float density = dpi * DisplayMetrics.DENSITY_DEFAULT_SCALE;
        DisplayMetrics m = new DisplayMetrics();
        m.setTo(res.getDisplayMetrics());
        m.density = density;
        m.scaledDensity = density;
        m.densityDpi = dpi;
        m.xdpi = m.ydpi = dpi;
        m.widthPixels = width;
        m.heightPixels = height;
        res.updateConfiguration(AppResources.windowConfiguration(res.getConfiguration(), m), m);
        // AOSP ResourcesManager.applyConfigurationToResources: the system's too, with the
        // system configuration (not the app's own, which may carry its locale).
        Resources.updateSystemConfiguration(AppResources.configuration(
                res.getDisplayMetrics()), res.getDisplayMetrics());
    }

    /** Whether the task's window is open (its configures set the app's display metrics). */
    static boolean hasMain() {
        return sMain != null;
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
        cancelStalled();
        long period = Output.periodNanos();
        long now = System.nanoTime();
        if (mPacedNanos != 0 && now - mPacedNanos < (long) (period * EARLY_SHARE)) {
            if (++mEarly >= 60 && !mEarlyLogged) {
                mEarlyLogged = true;
                if (Log.DIAGNOSTICS) {
                    Log.i(TAG, "The compositor answers frame callbacks before the display"
                            + " refreshes; frames wait for the refresh period ("
                            + period / 1000 + " us)");
                }
            }
            if (!mUnpacedPosted) {
                mUnpacedPosted = true;
                mDeferred = true;
                postUnpacedFrame(SystemClock.uptimeMillis()
                        + Math.max(1, (mPacedNanos + period - now) / 1_000_000));
            }
            return;
        }
        mEarly = 0;
        mPacedNanos = now;
        postCallbackFrame();
    }

    /**
     * The user closed the window (title bar, the compositor). Every close runs the attached
     * root's close action again (the task's removal does nothing twice), so a close an earlier
     * one left unanswered still lands.
     */
    void onClose() {
        mInput.reset();
        mCloseRequested = true;
        if (mFinish != null) {
            mFinish.run();
        }
    }

    void onVisibility(boolean visible) {
        if (visible == mVisible) {
            return;
        }
        mVisible = visible;
        if (!visible) {
            cancelStalled();
        } else {
            // Shown again: the next frame comes at the display rate, not the hidden one's.
            if (mUnpacedPosted) {
                mHandler.removeCallbacks(mUnpacedFrame);
                mUnpacedPosted = false;
                mDeferred = false;
            }
            maybeRunUnpaced();
        }
        if (mVisibilityCallback != null) {
            mVisibilityCallback.run();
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
