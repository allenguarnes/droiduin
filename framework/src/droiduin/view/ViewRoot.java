package droiduin.view;

import android.content.res.Resources;
import android.graphics.Canvas;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.WindowManager;
import android.view.WindowManagerGlobal;
import droiduin.graphics.FrameStats;

import java.util.ArrayList;
import java.util.HashSet;

/**
 * The top of a window's view hierarchy (AOSP {@code ViewRootImpl}, which it extends): the parent of the
 * window's root view, it schedules traversals on the {@link Frames} clock and runs
 * measure (EXACTLY the window size), layout and draw. Focus changes in the window and of the
 * window go to the input method manager, which serves the focused editor. Frames are drawn into the canvas of
 * a {@link FrameSink}; without one, drawing is skipped (logged once). Traversals fire the
 * window's {@link android.view.ViewTreeObserver}: attach, global layout, pre-draw (which may
 * cancel the draw: the traversal is rescheduled), scroll and draw, plus window focus and
 * touch mode changes.
 *
 * <p>The display bridge finds the root of an Activity window as the parent of its decor
 * view, then calls {@link #setWindowSize}, {@link #setFrameSink}, {@link #setWindowFocus},
 * and {@link #dispatchTouch} / {@link #dispatchGenericMotion} / {@link #dispatchKey} for
 * input. Until it reports focus, the window takes focus after its first frame.
 *
 * <p>Sub-windows (dialogs, popups, toasts added through {@code WindowManager.addView}) get
 * their attributes and parent through {@link #setWindowParams}: they are measured against
 * the parent window's size as their {@code width}/{@code height} ask (match, wrap or exact,
 * AOSP {@code getRootMeasureSpec}), and the measured size goes to the sink
 * ({@link FrameSink#contentSize}), which sizes the surface; a size the compositor configures
 * instead wins. Window focus is the window manager's: the app's topmost focusable window
 * has it while any of the app's surfaces has the compositor's keyboard focus.
 *
 * <p>An Activity window whose attributes don't fill it both ways (a dialog-themed Activity:
 * {@code windowIsFloating} wraps it) is measured the same way, against the task window's size,
 * and placed in it as Android's window manager places a window in the task's bounds
 * ({@code Gravity.apply} of its gravity, size and x/y, then kept inside): its root view is
 * drawn there, over the Activity below it (its underlay, dimmed by its
 * {@code FLAG_DIM_BEHIND}), and input reaches it in its own coordinates, so a press outside it
 * is out of its bounds, as on Android, where a touch-modal window gets those too.
 *
 * <p>An embedded Activity window (Activity Embedding, {@code droiduin.app.TaskLayout}) has
 * its part of the task window ({@link #setEmbeddedBounds}): it is measured at that size,
 * placed and clipped there in the task window's frames, and drawn under the root beside it
 * (as an underlay), which hands it the presses in its bounds; a press there gives it window
 * focus and the keys.
 *
 * <p>The root view draws through its render node in a reorder section, as hwui's root node
 * draws it, so its render properties apply: its outline clip ({@code windowClipToOutline})
 * and its elevation shadow ({@code windowElevation}: 16 dp for Material dialogs), drawn around
 * it into the window's surface insets (see {@code droiduin.display.SubWindow}), lit by the
 * frame's light ({@link #beginLight}).
 *
 * <p>An Activity window under a translucent one stays drawn: the translucent window's root
 * draws it first ({@link #setUnderlay}), in its own frames, sized as itself; the covered root
 * keeps its traversals (layout) but has no sink, and its redraws request the covering root's.
 * Frames are opaque ({@link FrameSink#setOpaque}) when the lowest root drawn in them is an
 * Activity window whose format has no alpha: as on Android, where such a window's surface is
 * opaque and SurfaceFlinger shows black where the app drew nothing. A translucent Activity
 * window with nothing of its app beneath is backed with its theme's background color rather
 * than showing the desktop, and so opaque too.
 *
 * <p>With the system property {@code droiduin.dump_views=1}, the hierarchy (class, id,
 * window bounds) is logged after the first layout; with {@code 2}, also each TextView's text
 * (quoted) and each Checkable's state ({@code checked} or {@code unchecked}).
 */
public final class ViewRoot extends android.view.ViewRootImpl {
    private static final String TAG = "ViewRoot";
    private static final String DUMP_VIEWS_LEVEL = System.getProperty("droiduin.dump_views");
    private static final boolean DUMP_VIEWS =
            "1".equals(DUMP_VIEWS_LEVEL) || "2".equals(DUMP_VIEWS_LEVEL);
    private static final boolean DUMP_VIEW_STATE = "2".equals(DUMP_VIEWS_LEVEL);
    private static boolean sLoggedNoSink;
    private static final HashSet<String> sLoggedUnsupported = new HashSet<>();

    private final AttachInfo mAttachInfo;
    /** A view asked for the current gesture's motions unbatched ({@link #dispatchTouch}). */
    private boolean mUnbufferedGesture;
    private final Frames mFrames;
    private final Runnable mTraversalRunnable = new Runnable() {
        @Override
        public void run() {
            mTraversalScheduled = false;
            removeTraversalBarrier();
            performTraversals();
        }
    };
    /**
     * Longest a scheduled traversal holds back the thread's other messages
     * ({@link #mTraversalBarrier}). Android's vsync always comes; Wayland frame callbacks may
     * not (a hidden window's), and then posted work runs before the traversal, as it would
     * with no barrier.
     */
    private static final long TRAVERSAL_BARRIER_MAX_MS = 100;
    /**
     * AOSP {@code mTraversalBarrier}: while a traversal is scheduled, a sync barrier holds the
     * thread's ordinary messages back until it has run (frames are asynchronous messages), so
     * a {@code View.post} after a change runs after the layout it causes (Material's SearchBar
     * reads the expanded view's bounds so); valid while {@link #mBarrierPosted}.
     */
    private int mTraversalBarrier;
    private boolean mBarrierPosted;
    private final Handler mBarrierHandler = new Handler(Looper.myLooper());
    private final Runnable mReleaseTraversalBarrier = new Runnable() {
        @Override
        public void run() {
            removeTraversalBarrier();
        }
    };
    private FrameSink mSink;
    /** The window's size: its embedded bounds' when it has some, else the task window's. */
    private int mWidth;
    private int mHeight;
    /** The task window's size, from the compositor ({@link #setWindowSize}). */
    private int mTaskWidth;
    private int mTaskHeight;
    /**
     * An Activity window's part of the task window (Activity Embedding,
     * {@code droiduin.app.TaskLayout}); null when it fills it.
     */
    private android.graphics.Rect mEmbeddedBounds;
    /** Where the current gesture goes: this root or one beside it (Activity Embedding). */
    private ViewRoot mTouchTarget;
    /**
     * The window's insets controller: an Activity or Dialog window's own (so the app reaches
     * the same one through the window or any view), else this root's.
     */
    private final PhoneWindow.InsetsController mInsetsController;
    private boolean mAdded;
    private boolean mFirst = true;
    /** Insets go to the tree on the first traversal and after requestApplyInsets. */
    private boolean mApplyInsetsRequested = true;
    private boolean mTraversalScheduled;
    private boolean mLayoutRequested;
    private boolean mDirty;
    private boolean mInLayout;
    /** The second layout pass for views that requested layout during the first. */
    private boolean mHandlingLayoutInLayoutRequest;
    private boolean mWindowFocusReported;
    /** The dim of a window above this one ({@code FLAG_DIM_BEHIND}), drawn over the frame. */
    private float mDimAmount;
    /** The compositor's keyboard focus is on this window's surface. */
    private boolean mSurfaceFocused;
    /** Sub-window attributes and the window it is on top of; null for an Activity window. */
    private WindowManager.LayoutParams mParams;
    private ViewRoot mParentRoot;
    /** Size the content last measured to (sub-windows). */
    private int mContentWidth = -1;
    private int mContentHeight = -1;
    /** An unhandled Escape press went on as Back; its release does too. */
    private boolean mBackFallback;
    /** The keys this window saw go down and not up. */
    private final HeldKeys mHeldKeys = new HeldKeys();
    /** The window's back callbacks (Activity and Dialog windows); null for other windows. */
    private BackDispatcher mBackDispatcher;
    private ArrayList<View> mLayoutRequesters;
    /** The window keeps the screen on, as last told to the sink. */
    private boolean mKeepScreenOn;
    /** The system UI flags the views last heard (AOSP {@code params.subtreeSystemUiVisibility}). */
    private int mSubtreeSystemUiVisibility;
    /** A view's keep-screen-on or visibility, or the window flags, changed since. */
    private boolean mAttributesChanged = true;
    /** The root view's visibility the window manager last heard of. */
    private int mViewVisibility = View.VISIBLE;
    /** The root drawn under this one (the Activity below a translucent one), or null. */
    private ViewRoot mUnderlay;
    /** The root this one is drawn under, or null. */
    private ViewRoot mCoveredBy;
    /** A SurfaceView in the tree shows through the window ({@link #requestTransparentRegion}). */
    private boolean mTransparentRegionRequested;
    /** The window's Activity is stopped ({@link #setWindowStopped}). */
    private boolean mStopped;
    /**
     * Where the root view is in this root's frames, px: 0, 0 but for a wrapped Activity
     * window, placed in the task's window (see the class comment).
     */
    private int mFrameLeft;
    private int mFrameTop;
    /** The root view's outline, for {@link #getShownBounds} (every frame of a dialog root). */
    private android.graphics.Outline mShownOutline;
    private final android.graphics.Rect mShownOutlineRect = new android.graphics.Rect();
    /** The placement attributes a wrapped Activity window was last measured with. */
    private int mPlacedWidth = ViewGroup.LayoutParams.MATCH_PARENT;
    private int mPlacedHeight = ViewGroup.LayoutParams.MATCH_PARENT;
    private int mPlacedGravity;
    private int mPlacedX;
    private int mPlacedY;

    /**
     * The touch mode, as Android's is the display's (all windows here are on one): a window
     * starts in it, and entering or leaving it in one window does so in all
     * ({@link #ensureTouchMode}).
     */
    private static boolean sInTouchMode = true;
    /** The attached roots, which {@link #ensureTouchMode} changes together. */
    private static final java.util.ArrayList<ViewRoot> sAttached = new java.util.ArrayList<>();

    /** A root for {@code view}, sized {@code width} x {@code height} px until told otherwise. */
    public ViewRoot(View view, int width, int height) {
        super(view);
        mWidth = width;
        mHeight = height;
        mTaskWidth = width;
        mTaskHeight = height;
        mAttachInfo = new AttachInfo(this, new Handler(Looper.myLooper()), view);
        mAttachInfo.inTouchMode = sInTouchMode;
        mFrames = Frames.current();
        mInsetsController = view instanceof DecorView decor ? decor.window().mInsetsController
                : new PhoneWindow.InsetsController();
    }

    /** Adds the view to the window: it becomes this root's child and the first frame is scheduled. */
    public void attach() {
        ViewAccess.get().assignParent(mView, this);
        if (mView instanceof DecorView decor) {
            decor.window().onViewRootSet(this);
        }
        mAdded = true;
        synchronized (sAttached) {
            sAttached.add(this);
        }
        requestLayout();
        droiduin.a11y.AtSpi.windowAdded(mView);
    }

    /**
     * AOSP {@code ViewRootImpl.setWindowStopped}: the window's Activity stopped (covered by
     * another, or its window hidden) or started again. Stopping makes the window's visibility
     * GONE at once, so its SurfaceViews destroy their surfaces before {@code onStop}, as on
     * Android; started again, the window is visible from the next traversal on, where they
     * are created anew.
     */
    public void setWindowStopped(boolean stopped) {
        if (stopped == mStopped) {
            return;
        }
        mStopped = stopped;
        if (stopped) {
            dispatchWindowVisibility();
            if (mParams != null) {
                // A sub-window shows nothing while stopped (AOSP hides its surface).
                invalidate();
            }
        } else {
            // AOSP redraws the whole window on its new surface: a sub-window's surface holds
            // the empty frame it drew while stopped, so a traversal without a draw would
            // leave it invisible (yet dimming and taking input).
            invalidate();
        }
    }

    /** Whether the window is stopped ({@link #setWindowStopped}). */
    public boolean isWindowStopped() {
        return mStopped;
    }

    /** Tells the tree the window's visibility when it changed ({@link #setWindowStopped}). */
    private void dispatchWindowVisibility() {
        final int visibility = mStopped ? View.GONE : View.VISIBLE;
        if (visibility != mAttachInfo.windowVisibility) {
            mAttachInfo.windowVisibility = visibility;
            if (mView.isAttachedToWindow()) {
                mView.dispatchWindowVisibilityChanged(visibility);
                ViewAccess.get().dispatchOnWindowVisibilityChange(mAttachInfo.treeObserver,
                        visibility);
                ViewAccess.get().dispatchVisibilityAggregated(mView, visibility == View.VISIBLE);
            }
        }
    }

    /** Removes the view from the window, detaching the tree. */
    public void die() {
        if (!mAdded) {
            return;
        }
        mFrames.remove(Frames.CALLBACK_TRAVERSAL, mTraversalRunnable, null);
        mTraversalScheduled = false;
        removeTraversalBarrier();
        // AOSP: whether the tree is attached, not whether a traversal finished; a window
        // removed during its first traversal is attached already.
        if (mView.isAttachedToWindow()) {
            ViewAccess.get().dispatchOnWindowAttachedChange(mAttachInfo.treeObserver, false);
            ViewAccess.get().dispatchDetachedFromWindow(mView);
        }
        ViewAccess.get().assignParent(mView, null);
        mAdded = false;
        synchronized (sAttached) {
            sAttached.remove(this);
        }
        releaseSurfaceLayers();
        mTouchTarget = null;
        mHeldKeys.clear();
        setKeepScreenOn(false);
        setUnderlay(null);
        if (mCoveredBy != null) {
            mCoveredBy.setUnderlay(null);
        }
        // An editor served in this window is not any more.
        android.view.inputmethod.InputMethodManager.get().focusChanged(mView);
        WindowManagerGlobal.getInstance().doRemoveView(this);
        droiduin.a11y.AtSpi.windowRemoved(mView);
    }

    /**
     * Draws the underlay (if any), the view tree, then the dim scrim when a window above dims
     * this one.
     */
    public void drawContent(Canvas canvas) {
        drawContent(canvas, true);
    }

    /**
     * {@link #drawContent(Canvas)}; {@code dim} false leaves the scrim to the root drawing this
     * one as its underlay. AOSP's dim layer darkens the windows below it once, as one
     * composite: when this root is dimmed, the dimming window is above its underlay too, so
     * the underlay must not draw a scrim of its own (a translucent Activity over another,
     * showing a dialog, would dim the one below twice).
     */
    private void drawContent(Canvas canvas, boolean dim) {
        if (mUnderlay != null) {
            mUnderlay.mAttachInfo.drawingTime = SystemClock.uptimeMillis();
            mUnderlay.drawContent(canvas, dim && mDimAmount <= 0);
        }
        // A sub-window whose root view is hidden, or that is stopped with its Activity, shows
        // nothing (AOSP hides its surface).
        if (mParams == null || (mView.getVisibility() == View.VISIBLE && !mStopped)) {
            final int save = canvas.save();
            if (mEmbeddedBounds != null) {
                canvas.clipRect(mEmbeddedBounds);
            }
            canvas.translate(mFrameLeft, mFrameTop);
            ViewAccess.get().drawRoot(mView, canvas);
            canvas.restoreToCount(save);
        }
        if (dim && mDimAmount > 0) {
            canvas.drawColor(Math.round(Math.min(mDimAmount, 1f) * 255) << 24);
        }
    }

    /** Dims this window's frame by {@code amount} (0 for none), for a dimming window above. */
    public void setDimAmount(float amount) {
        if (amount != mDimAmount) {
            mDimAmount = amount;
            invalidate();
        }
    }

    /**
     * Draws {@code below} under this root's content in each frame, at this root's size (the
     * Activity below a translucent one); null for none. {@code below} has no sink of its own
     * meanwhile: its redraws request this root's.
     */
    public void setUnderlay(ViewRoot below) {
        if (below == mUnderlay) {
            return;
        }
        if (mUnderlay != null && mUnderlay.mCoveredBy == this) {
            mUnderlay.mCoveredBy = null;
        }
        mUnderlay = below;
        if (below != null) {
            if (below.mCoveredBy != null && below.mCoveredBy != this) {
                below.mCoveredBy.mUnderlay = null;
            }
            below.mCoveredBy = this;
            below.setWindowSize(mTaskWidth, mTaskHeight);
        }
        invalidate();
    }

    public int getWidth() {
        return mWidth;
    }

    public int getHeight() {
        return mHeight;
    }

    /** The task window's size in px, from the compositor's configure event. */
    public void setWindowSize(int width, int height) {
        mTaskWidth = width;
        mTaskHeight = height;
        applySize();
        if (mUnderlay != null) {
            mUnderlay.setWindowSize(width, height);
        }
    }

    /** The window's size from the task window's and the embedded bounds. */
    private void applySize() {
        final int width = mEmbeddedBounds != null ? mEmbeddedBounds.width() : mTaskWidth;
        final int height = mEmbeddedBounds != null ? mEmbeddedBounds.height() : mTaskHeight;
        if (width != mWidth || height != mHeight) {
            mWidth = width;
            mHeight = height;
            mApplyInsetsRequested = true; // the insets carry the frame size
            mView.forceLayout();
            requestLayout();
            WindowManagerGlobal.getInstance().windowResized(this);
        }
    }

    /**
     * Puts an Activity window in {@code bounds} of the task window, px (Activity Embedding,
     * {@code droiduin.app.TaskLayout}): it is measured at their size, drawn there, clipped to
     * them, and takes the presses in them from the root it is drawn under. Null: it fills the
     * task window.
     */
    public void setEmbeddedBounds(android.graphics.Rect bounds) {
        if (java.util.Objects.equals(bounds, mEmbeddedBounds)) {
            return;
        }
        mEmbeddedBounds = bounds != null ? new android.graphics.Rect(bounds) : null;
        applySize();
        requestLayout(); // placed anew
        invalidate();
    }


    /** Where frames are drawn; null skips drawing. */
    public void setFrameSink(FrameSink sink) {
        if (mKeepScreenOn && mSink != null && mSink != sink) {
            mSink.keepScreenOn(false);
        }
        if (mKeepScreenOn && sink != null && sink != mSink) {
            sink.keepScreenOn(true);
        }
        mSink = sink;
        invalidate();
        WindowManagerGlobal.getInstance().frameSinkChanged(this);
    }

    public FrameSink getFrameSink() {
        return mSink;
    }

    /**
     * Makes this a sub-window root with attributes {@code params} on top of {@code parent}
     * (null: no parent window). {@code params} is shared with the window manager, which
     * calls this again after changing it.
     */
    public void setWindowParams(WindowManager.LayoutParams params, ViewRoot parent) {
        mParams = params;
        mParentRoot = parent;
        ViewRoot top = parent;
        while (top != null && top.mParentRoot != null) {
            top = top.mParentRoot;
        }
        mAttachInfo.panelParentWindowToken = top != null ? top.mAttachInfo.windowToken : null;
        mView.forceLayout();
        requestLayout();
    }

    public WindowManager.LayoutParams getWindowParams() {
        return mParams;
    }

    /** The window this sub-window is on top of; null for Activity windows. */
    public ViewRoot getParentRoot() {
        return mParentRoot;
    }

    public android.os.IBinder getWindowToken() {
        return mAttachInfo.windowToken;
    }

    /** Where the window is relative to its Activity window, px. */
    public void setWindowPosition(int left, int top) {
        mAttachInfo.windowLeft = left;
        mAttachInfo.windowTop = top;
    }

    /** Whether the window has pointer capture (AOSP {@code ViewRootImpl.mPointerCapture}). */
    private boolean mPointerCapture;

    public boolean hasPointerCapture() {
        return mPointerCapture;
    }

    /**
     * AOSP {@code requestPointerCapture}: asks the display, which grants or ends it later
     * ({@link #pointerCaptureChanged}). As Android's input dispatcher, only a focused window
     * gets it. A release always goes out: a request not yet granted ends too.
     */
    public void requestPointerCapture(boolean enabled) {
        if (enabled && (mPointerCapture || !mAttachInfo.hasWindowFocus)) {
            return;
        }
        droiduin.display.PointerCapture.request(this, enabled);
    }

    /** The display granted or ended pointer capture (AOSP handlePointerCaptureChanged). */
    public void pointerCaptureChanged(boolean hasCapture) {
        if (mPointerCapture == hasCapture) {
            return;
        }
        mPointerCapture = hasCapture;
        if (mView != null) {
            mView.dispatchPointerCaptureChanged(hasCapture);
        }
    }

    /**
     * Delivers a captured pointer event ({@code SOURCE_MOUSE_RELATIVE}) to the focused view,
     * as AOSP's trackball stage does; nothing reaches the Activity's callbacks.
     */
    public boolean dispatchCapturedPointer(MotionEvent event) {
        if (!mAdded || mFirst || !mPointerCapture) {
            return false;
        }
        final long start = FrameStats.ENABLED ? System.nanoTime() : 0;
        final boolean handled = mView.dispatchCapturedPointerEvent(event);
        if (FrameStats.ENABLED) {
            FrameStats.input(System.nanoTime() - start);
        }
        return handled;
    }

    /** Keyboard focus from the compositor; the window manager decides window focus. */
    public void setWindowFocus(boolean hasFocus) {
        mWindowFocusReported = true;
        mSurfaceFocused = hasFocus;
        if (!WindowManagerGlobal.getInstance().updateWindowFocus()) {
            windowFocusChanged(hasFocus);
        }
    }

    /** Whether the compositor's keyboard focus is on this window's surface. */
    public boolean isSurfaceFocused() {
        return mSurfaceFocused;
    }

    /** Sets window focus as the window manager decided it. */
    public void applyWindowFocus(boolean hasFocus) {
        windowFocusChanged(hasFocus);
    }

    private void windowFocusChanged(boolean hasFocus) {
        if (!mAdded || mFirst || mAttachInfo.hasWindowFocus == hasFocus) {
            return;
        }
        mAttachInfo.hasWindowFocus = hasFocus;
        if (hasFocus) {
            mAttachInfo.keyDispatchState.reset();
        } else {
            cancelHeldKeys();
            // Capture is the focused window's (the display ends it with the surface's focus).
            if (mPointerCapture) {
                requestPointerCapture(false);
            }
        }
        mView.dispatchWindowFocusChanged(hasFocus);
        ViewAccess.get().dispatchOnWindowFocusChange(mAttachInfo.treeObserver, hasFocus);
        if (mAttachInfo.windowId != null) {
            mAttachInfo.windowId.dispatchFocusChanged(hasFocus);
        }
        android.view.inputmethod.InputMethodManager.get().focusChanged(mView);
        droiduin.a11y.AtSpi.windowFocusChanged(mView, hasFocus);
    }

    // ---------------------------------------------------------------------------------------
    // Traversals

    /**
     * A view's {@link View#setKeepScreenOn} or visibility, or the window's flags, changed: the
     * next traversal recomputes whether the window keeps the screen on.
     */
    public void windowAttributesChanged() {
        mAttributesChanged = true;
        final WindowManager.LayoutParams attrs = activityAttributes();
        if (attrs != null && (attrs.width != mPlacedWidth || attrs.height != mPlacedHeight
                || attrs.gravity != mPlacedGravity || attrs.x != mPlacedX
                || attrs.y != mPlacedY)) {
            // A wrapped Activity window's size or place (Window.setLayout, setGravity).
            requestLayout();
        }
        scheduleTraversals();
    }

    /** An Activity window's attributes (its decor's window's); null for other windows. */
    private WindowManager.LayoutParams activityAttributes() {
        return mParams == null && mView instanceof DecorView d ? d.windowAttributes() : null;
    }

    /**
     * Whether the window keeps the screen on (AOSP {@code mAttachInfo.mKeepScreenOn}):
     * {@code FLAG_KEEP_SCREEN_ON}, or a view with keep-screen-on whose ancestors are all
     * visible.
     */
    private boolean keepsScreenOn() {
        final int flags = mParams != null ? mParams.flags
                : mView instanceof DecorView d ? d.windowFlags() : 0;
        return (flags & WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0
                || keepsScreenOn(mView);
    }

    private static boolean keepsScreenOn(View view) {
        if (view.getVisibility() != View.VISIBLE) {
            return false;
        }
        if (view.getKeepScreenOn()) {
            return true;
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0, n = group.getChildCount(); i < n; i++) {
                if (keepsScreenOn(group.getChildAt(i))) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * AOSP {@code collectViewAttributes}: the system UI flags the visible views ask for, less
     * the disabled ones, plus those the window's translucent bar flags imply; the views hear
     * of a change ({@code onWindowSystemUiVisibilityChanged}).
     */
    private void collectViewAttributes() {
        mAttachInfo.recomputeGlobalAttributes = false;
        final int flags = mParams != null ? mParams.flags
                : mView instanceof DecorView d ? d.windowFlags() : 0;
        int vis = systemUiVisibility(mView) & ~mAttachInfo.disabledSystemUiVisibility;
        // AOSP getImpliedSystemUiVisibility: translucent decor flags imply a stable layout.
        if ((flags & WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS) != 0) {
            vis |= View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
        }
        if ((flags & WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION) != 0) {
            vis |= View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        }
        mAttachInfo.systemUiVisibility = vis;
        if (vis != mSubtreeSystemUiVisibility) {
            mSubtreeSystemUiVisibility = vis;
            mView.dispatchWindowSystemUiVisiblityChanged(vis);
        }
    }

    private static int systemUiVisibility(View view) {
        if (view.getVisibility() != View.VISIBLE) {
            return 0;
        }
        int vis = view.getSystemUiVisibility();
        if (view instanceof ViewGroup group) {
            for (int i = 0, n = group.getChildCount(); i < n; i++) {
                vis |= systemUiVisibility(group.getChildAt(i));
            }
        }
        return vis;
    }

    private void setKeepScreenOn(boolean on) {
        if (on != mKeepScreenOn) {
            mKeepScreenOn = on;
            if (mSink != null) {
                mSink.keepScreenOn(on);
            }
        }
    }

    /** Whether a layout pass is running (views requesting layout now get a second pass). */
    public boolean isInLayout() {
        return mInLayout;
    }

    /**
     * Records a view that requested layout during the layout pass (AOSP
     * {@code ViewRootImpl.requestLayoutDuringLayout}). Returns whether its request goes on as
     * usual: false during the second pass, whose requests wait for the next frame.
     */
    public boolean requestLayoutDuringLayout(View view) {
        if (view.getParent() == null) {
            return true;
        }
        if (mLayoutRequesters == null) {
            mLayoutRequesters = new ArrayList<>();
        }
        if (!mLayoutRequesters.contains(view)) {
            mLayoutRequesters.add(view);
        }
        return !mHandlingLayoutInLayoutRequest;
    }

    /** Schedules a redraw of the whole window. */
    public void invalidate() {
        mDirty = true;
        scheduleTraversals();
    }

    @Override
    public android.view.WindowInsetsController getInsetsController() {
        return mInsetsController;
    }

    /**
     * Runs {@code action} in the animation phase of the first frame at least
     * {@code delayMillis} from now ({@code View.postOnAnimation}), so the layout and drawing
     * it requests happen in that frame. Callable from any thread.
     */
    public void postOnAnimation(final Runnable action, final long delayMillis) {
        if (Looper.myLooper() == mAttachInfo.handler.getLooper()) {
            mFrames.post(Frames.CALLBACK_ANIMATION, action, null, delayMillis);
        } else {
            mAttachInfo.handler.post(new Runnable() {
                @Override
                public void run() {
                    mFrames.post(Frames.CALLBACK_ANIMATION, action, null, delayMillis);
                }
            });
        }
    }

    /** Drops {@code action} posted with {@link #postOnAnimation}. Callable from any thread. */
    public void removeOnAnimation(final Runnable action) {
        if (Looper.myLooper() == mAttachInfo.handler.getLooper()) {
            mFrames.remove(Frames.CALLBACK_ANIMATION, action, null);
        } else {
            mAttachInfo.handler.post(new Runnable() {
                @Override
                public void run() {
                    mFrames.remove(Frames.CALLBACK_ANIMATION, action, null);
                }
            });
        }
    }

    private void scheduleTraversals() {
        if (!mTraversalScheduled && mAdded) {
            mTraversalScheduled = true;
            mTraversalBarrier = Looper.myQueue().postSyncBarrier();
            mBarrierPosted = true;
            Message release = Message.obtain(mBarrierHandler, mReleaseTraversalBarrier);
            release.setAsynchronous(true);
            mBarrierHandler.sendMessageDelayed(release, TRAVERSAL_BARRIER_MAX_MS);
            mFrames.post(Frames.CALLBACK_TRAVERSAL, mTraversalRunnable, null, 0);
        }
    }

    private void removeTraversalBarrier() {
        if (mBarrierPosted) {
            mBarrierPosted = false;
            Looper.myQueue().removeSyncBarrier(mTraversalBarrier);
            mBarrierHandler.removeCallbacks(mReleaseTraversalBarrier);
        }
    }

    private void performTraversals() {
        // AOSP: a traversal already taken for this frame when the window was removed.
        if (!mAdded) {
            return;
        }
        final boolean first = mFirst;
        if (first) {
            ViewAccess.get().dispatchAttachedToWindow(mView, mAttachInfo);
            ViewAccess.get().dispatchOnWindowAttachedChange(mAttachInfo.treeObserver, true);
            mLayoutRequested = true;
        }
        if (first || mAttachInfo.recomputeGlobalAttributes) {
            // AOSP collects them as views attach, so the first measure sees them.
            collectViewAttributes();
        }
        dispatchWindowVisibility();
        if (mApplyInsetsRequested) {
            // AOSP dispatchApplyInsets: a desktop window has no bars, so the insets are zero.
            mApplyInsetsRequested = false;
            mView.dispatchApplyWindowInsets(
                    android.view.WindowInsets.forFrame(mWidth, mHeight));
            mLayoutRequested = true;
        }
        if (mLayoutRequested) {
            mLayoutRequested = false;
            final long start = System.nanoTime();
            measureHierarchy();
            layoutHierarchy();
            handleLayoutDuringLayout();
            final long end = System.nanoTime();
            if (FrameStats.ENABLED) {
                FrameStats.layout(end - start);
            }
            mDirty = true;
            if (first && DUMP_VIEWS) {
                Log.d(TAG, "first measure+layout " + mWidth + "x" + mHeight + " in "
                        + (end - start) / 1000 + " us");
                dump(mView, 0, new int[2], mView.getResources());
            }
            mAttachInfo.treeObserver.dispatchOnGlobalLayout();
            mAttributesChanged = true;
        }
        if (!mAdded) {
            // Removed during this traversal (AOSP removes it after): nothing left to draw.
            return;
        }
        if (mAttributesChanged) {
            mAttributesChanged = false;
            setKeepScreenOn(keepsScreenOn());
            collectViewAttributes();
            final int visibility = mView.getVisibility();
            if (visibility != mViewVisibility) {
                mViewVisibility = visibility;
                mDirty = true;
                WindowManagerGlobal.getInstance().rootVisibilityChanged(this);
            }
        }
        if (mDirty) {
            if (mAttachInfo.treeObserver.dispatchOnPreDraw()) {
                // A listener canceled this draw: try again next frame.
                scheduleTraversals();
            } else {
                draw();
            }
        }
        if (first) {
            mFirst = false;
            // Focus can apply now. An Activity window (no attributes of a sub-window or
            // overlay) without compositor focus yet takes it after the first frame, like a
            // newly mapped window.
            mAttachInfo.handler.post(new Runnable() {
                @Override
                public void run() {
                    if (!mWindowFocusReported && mParentRoot == null && mParams == null) {
                        mSurfaceFocused = true;
                    }
                    if (!WindowManagerGlobal.getInstance().updateWindowFocus()
                            && !mWindowFocusReported) {
                        windowFocusChanged(true);
                    }
                }
            });
        }
    }

    private void measureHierarchy() {
        if (mParams != null) {
            measureSubWindow();
            return;
        }
        final WindowManager.LayoutParams attrs = activityAttributes();
        if (attrs != null) {
            mPlacedWidth = attrs.width;
            mPlacedHeight = attrs.height;
            mPlacedGravity = attrs.gravity;
            mPlacedX = attrs.x;
            mPlacedY = attrs.y;
        }
        if (attrs != null && (attrs.width != ViewGroup.LayoutParams.MATCH_PARENT
                || attrs.height != ViewGroup.LayoutParams.MATCH_PARENT)) {
            measureWrapped(mWidth, mHeight, attrs);
            placeWrapped(attrs);
        } else {
            mFrameLeft = 0;
            mFrameTop = 0;
            mView.measure(View.MeasureSpec.makeMeasureSpec(mWidth, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(mHeight, View.MeasureSpec.EXACTLY));
        }
        if (mEmbeddedBounds != null) {
            // An embedded Activity window, at its place in the task window.
            mFrameLeft += mEmbeddedBounds.left;
            mFrameTop += mEmbeddedBounds.top;
        }
        setWindowPosition(mFrameLeft, mFrameTop);
    }

    /**
     * Places a wrapped Activity window's measured root view in the task's window as AOSP's
     * {@code WindowLayout.computeFrames} does: {@code Gravity.apply} (no gravity centers it),
     * then moved inside the window ({@code Gravity.applyDisplay}).
     */
    private void placeWrapped(WindowManager.LayoutParams attrs) {
        final android.graphics.Rect window = new android.graphics.Rect(0, 0, mWidth, mHeight);
        final android.graphics.Rect frame = new android.graphics.Rect();
        final int gravity = android.view.Gravity.getAbsoluteGravity(attrs.gravity,
                mView.getLayoutDirection());
        android.view.Gravity.apply(gravity, Math.min(mView.getMeasuredWidth(), mWidth),
                Math.min(mView.getMeasuredHeight(), mHeight), window, attrs.x, attrs.y, frame);
        android.view.Gravity.applyDisplay(gravity, window, frame);
        mFrameLeft = frame.left;
        mFrameTop = frame.top;
    }

    /**
     * Whether this is a wrapped Activity window: its attributes don't fill the task's window
     * both ways (a dialog-themed Activity), so it is placed in it by gravity.
     */
    public boolean isWrapped() {
        final WindowManager.LayoutParams attrs = activityAttributes();
        return attrs != null && (attrs.width != ViewGroup.LayoutParams.MATCH_PARENT
                || attrs.height != ViewGroup.LayoutParams.MATCH_PARENT);
    }

    /**
     * What a wrapped Activity window shows in the task's window, px, kept inside it: into
     * {@code shown}, its root view's frame with room around it for its elevation shadow (the
     * window's surface insets, else AOSP's for its Z: twice it on every side); into
     * {@code card}, what casts that shadow (the root view's outline: the dialog's card without
     * its background's transparent insets), else the frame. Valid once it was laid out.
     */
    public void getShownBounds(android.graphics.Rect shown, android.graphics.Rect card) {
        final WindowManager.LayoutParams attrs = activityAttributes();
        final android.graphics.Rect insets = attrs != null && attrs.hasManualSurfaceInsets
                ? attrs.surfaceInsets : null;
        final int z = (int) Math.ceil(mView.getZ() * 2);
        final int width = Math.min(mView.getMeasuredWidth(), mWidth);
        final int height = Math.min(mView.getMeasuredHeight(), mHeight);
        shown.set(mFrameLeft - (insets != null ? insets.left : z),
                mFrameTop - (insets != null ? insets.top : z),
                mFrameLeft + width + (insets != null ? insets.right : z),
                mFrameTop + height + (insets != null ? insets.bottom : z));
        card.set(0, 0, width, height);
        final android.view.ViewOutlineProvider provider = mView.getOutlineProvider();
        if (provider != null) {
            if (mShownOutline == null) {
                mShownOutline = new android.graphics.Outline();
            }
            mShownOutline.setEmpty();
            provider.getOutline(mView, mShownOutline);
            final android.graphics.Rect r = mShownOutlineRect;
            if (mShownOutline.getRect(r) && !r.isEmpty() && card.contains(r)) {
                card.set(r);
            }
        }
        card.offset(mFrameLeft, mFrameTop);
        if (!shown.intersect(0, 0, mTaskWidth, mTaskHeight) || !card.intersect(shown)) {
            shown.setEmpty();
            card.setEmpty();
        }
    }

    /** The root drawn under this one (the Activity below a translucent one), or null. */
    public ViewRoot getUnderlay() {
        return mUnderlay;
    }

    /** Where the root view is in this root's frames, px (non-zero for a wrapped Activity window). */
    public int getFrameLeft() {
        return mFrameLeft;
    }

    public int getFrameTop() {
        return mFrameTop;
    }

    private void layoutHierarchy() {
        mInLayout = true;
        try {
            mView.layout(0, 0, mView.getMeasuredWidth(), mView.getMeasuredHeight());
        } finally {
            mInLayout = false;
        }
    }

    /**
     * AOSP {@code ViewRootImpl.performLayout}: views that requested layout during the pass
     * get a second measure and layout now. Their requests stopped at ancestors that were
     * mid-layout and set {@code PFLAG_FORCE_LAYOUT} on ancestors already laid out; those
     * flags are cleared first, or a request under an ancestor whose own request is still
     * pending would stop there and never reach this root (a menu filled in during layout
     * stayed unlaid out until something else relaid the window out). Requests during the
     * second pass get the next frame.
     */
    private void handleLayoutDuringLayout() {
        ArrayList<View> valid = validLayoutRequesters(false);
        if (valid == null) {
            return;
        }
        mHandlingLayoutInLayoutRequest = true;
        try {
            for (View view : valid) {
                view.requestLayout();
            }
            measureHierarchy();
            layoutHierarchy();
        } finally {
            mHandlingLayoutInLayoutRequest = false;
        }
        final ArrayList<View> again = validLayoutRequesters(true);
        if (again != null) {
            mAttachInfo.handler.post(new Runnable() {
                @Override
                public void run() {
                    for (View view : again) {
                        view.requestLayout();
                    }
                }
            });
        }
    }

    /**
     * AOSP {@code ViewRootImpl.getValidLayoutRequesters}: the recorded requesters still
     * attached, with no GONE ancestor, and (unless {@code secondPass}, whose requests set no
     * flags) still asking for layout; or null when none. Clears the record; outside the second
     * pass also each requester's layout flags up to the first ancestor without one.
     */
    private ArrayList<View> validLayoutRequesters(boolean secondPass) {
        if (mLayoutRequesters == null || mLayoutRequesters.isEmpty()) {
            return null;
        }
        ArrayList<View> valid = null;
        for (View view : mLayoutRequesters) {
            if (view == null || !view.isAttachedToWindow() || view.getParent() == null
                    || !secondPass && !view.isLayoutRequested()) {
                continue;
            }
            boolean gone = false;
            for (View v = view; v != null; ) {
                if (v.getVisibility() == View.GONE) {
                    gone = true;
                    break;
                }
                v = v.getParent() instanceof View p ? p : null;
            }
            if (!gone) {
                if (valid == null) {
                    valid = new ArrayList<>();
                }
                valid.add(view);
            }
        }
        if (!secondPass) {
            final ViewAccess access = ViewAccess.get();
            for (View view : mLayoutRequesters) {
                for (View v = view; v != null && v.isLayoutRequested(); ) {
                    access.clearLayoutRequest(v);
                    v = v.getParent() instanceof View p ? p : null;
                }
            }
        }
        mLayoutRequesters.clear();
        return valid;
    }

    /**
     * Measures a sub-window's content against its parent's size as its attributes ask; a new
     * content size becomes the window size and goes to the sink. A size the compositor set
     * since stays, and the content is measured again at exactly that size. A wrapped width
     * is tried first at {@code config_prefDialogWidth} (320 dp; 580 dp from sw600dp), then
     * halfway to the full width, and takes the full width only if the content reports
     * {@code MEASURED_STATE_TOO_SMALL} at both (AOSP {@code ViewRootImpl.measureHierarchy}):
     * a dialog that fills its width (Compose's) is 320 dp wide, not the window's width.
     */
    private void measureSubWindow() {
        final Resources res = mView.getResources();
        final int availWidth = mParentRoot != null ? mParentRoot.mWidth
                : res.getDisplayMetrics().widthPixels;
        final int availHeight = mParentRoot != null ? mParentRoot.mHeight
                : res.getDisplayMetrics().heightPixels;
        measureWrapped(availWidth, availHeight, mParams);
        final int w = mView.getMeasuredWidth();
        final int h = mView.getMeasuredHeight();
        if (w != mContentWidth || h != mContentHeight) {
            mContentWidth = w;
            mContentHeight = h;
            mWidth = w;
            mHeight = h;
            if (mSink != null) {
                mSink.contentSize(w, h);
            }
        }
        if (mWidth != w || mHeight != h) {
            mView.measure(View.MeasureSpec.makeMeasureSpec(mWidth, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(mHeight, View.MeasureSpec.EXACTLY));
        }
    }

    /**
     * Measures the root view in {@code availWidth} x {@code availHeight} px as {@code params}
     * ask (AOSP {@code ViewRootImpl.measureHierarchy}; see {@link #measureSubWindow}).
     */
    private void measureWrapped(int availWidth, int availHeight,
            WindowManager.LayoutParams params) {
        final Resources res = mView.getResources();
        final int heightSpec = rootMeasureSpec(availHeight, params.height);
        boolean good = false;
        if (params.width == ViewGroup.LayoutParams.WRAP_CONTENT) {
            int base = (int) res.getDimension(PrivateRes.id(res, "dimen",
                    "config_prefDialogWidth"));
            if (base != 0 && availWidth > base) {
                mView.measure(rootMeasureSpec(base, params.width), heightSpec);
                if ((mView.getMeasuredWidthAndState() & View.MEASURED_STATE_TOO_SMALL) == 0) {
                    good = true;
                } else {
                    base = (base + availWidth) / 2;
                    mView.measure(rootMeasureSpec(base, params.width), heightSpec);
                    good = (mView.getMeasuredWidthAndState()
                            & View.MEASURED_STATE_TOO_SMALL) == 0;
                }
            }
        }
        if (!good) {
            mView.measure(rootMeasureSpec(availWidth, params.width), heightSpec);
        }
    }

    /** AOSP {@code ViewRootImpl.getRootMeasureSpec}. */
    private static int rootMeasureSpec(int windowSize, int dimension) {
        switch (dimension) {
            case ViewGroup.LayoutParams.MATCH_PARENT:
                return View.MeasureSpec.makeMeasureSpec(windowSize, View.MeasureSpec.EXACTLY);
            case ViewGroup.LayoutParams.WRAP_CONTENT:
                return View.MeasureSpec.makeMeasureSpec(windowSize, View.MeasureSpec.AT_MOST);
            default:
                return View.MeasureSpec.makeMeasureSpec(dimension, View.MeasureSpec.EXACTLY);
        }
    }

    private void draw() {
        mDirty = false;
        applyDrawTransactions();
        composeSurfaceLayers();
        droiduin.a11y.AtSpi.frameDrawn();
        if (mAttachInfo.viewScrollChanged) {
            mAttachInfo.viewScrollChanged = false;
            ViewAccess.get().dispatchOnScrollChanged(mAttachInfo.treeObserver);
        }
        mAttachInfo.treeObserver.dispatchOnDraw();
        // Frame commit callbacks run once this draw returns (the frame is handed over in it, or
        // drawn by a covering root, or dropped without a sink).
        final java.util.ArrayList<Runnable> commits =
                ViewAccess.get().captureFrameCommitCallbacks(mAttachInfo.treeObserver);
        if (commits != null) {
            mAttachInfo.handler.postAtFrontOfQueue(() -> {
                for (Runnable r : commits) {
                    r.run();
                }
            });
        }
        // Also without a frame sink (headless), so frames the app draws by hand there cast
        // their shadows under the same light as live ones.
        beginLight();
        final FrameSink sink = mSink;
        if (sink == null && mCoveredBy != null) {
            // Drawn in the covering root's frames.
            mCoveredBy.invalidate();
            return;
        }
        if (sink == null) {
            if (!sLoggedNoSink) {
                sLoggedNoSink = true;
                Log.i(TAG, "No frame sink; skipping draw");
            }
            return;
        }
        mAttachInfo.drawingTime = SystemClock.uptimeMillis();
        final long start = FrameStats.ENABLED ? System.nanoTime() : 0;
        final int backing = updateOpacity(sink);
        // An Activity window's frames are the task window's (an embedded one is drawn in its
        // part of them).
        final Canvas canvas = mParams == null ? sink.begin(mTaskWidth, mTaskHeight)
                : sink.begin(mWidth, mHeight);
        long mid = 0;
        try {
            if (backing != 0) {
                canvas.drawColor(backing);
            }
            drawContent(canvas);
        } finally {
            if (FrameStats.ENABLED) {
                mid = System.nanoTime();
            }
            sink.end(canvas);
        }
        if (FrameStats.ENABLED) {
            FrameStats.record(mid - start);
            FrameStats.submit(System.nanoTime() - mid);
        }
    }

    /**
     * Makes the theme's light the frame's (AOSP {@code ThreadedRenderer.setLightCenter}): x
     * half the display's width minus the window's left on it, y the light's height minus the
     * window's top. A Wayland client can't know where its toplevel is on the screen, so the
     * task's window stands for the display (its size is the display size the app sees) and
     * the window's place is its place in it ({@code windowLeft}/{@code windowTop}: a dialog's,
     * a popup's, a wrapped Activity window's). Its z is scaled with the display's smaller side.
     */
    private void beginLight() {
        droiduin.graphics.ShadowLight.beginWindowFrame(mView.getContext(),
                mAttachInfo.windowLeft, mAttachInfo.windowTop);
    }

    /**
     * Tells {@code sink} whether this frame is opaque: the lowest root drawn in it (under any
     * translucent Activity windows) is an Activity window whose format has no alpha, or a
     * translucent one with nothing of its app beneath (no underlay), which shows its theme's
     * background instead of the desktop ({@link PhoneWindow#backing}), as a phone shows the
     * launcher; dims for a dialog above apply over it. Returns that backing color, to fill
     * before drawing, or 0. A SurfaceView in any of them makes holes (AOSP turns such a
     * window's format translucent; here only what is behind the window stays drawn, the rest
     * is still black).
     */
    private int updateOpacity(FrameSink sink) {
        boolean holes = false;
        ViewRoot lowest = this;
        for (ViewRoot r = this; r != null; r = r.mUnderlay) {
            holes |= r.mTransparentRegionRequested;
            lowest = r;
        }
        boolean opaque = false;
        int backing = 0;
        if (lowest.mParams == null && lowest.mView instanceof DecorView d) {
            opaque = !android.graphics.PixelFormat.formatHasAlpha(d.windowFormat());
            backing = opaque ? 0 : d.backing();
        }
        sink.setOpaque(opaque || backing != 0, holes);
        return backing;
    }

    private static void dump(View view, int depth, int[] location, Resources res) {
        view.getLocationInWindow(location);
        StringBuilder sb = new StringBuilder(96);
        for (int i = 0; i < depth; i++) {
            sb.append("  ");
        }
        sb.append(view.getClass().getName());
        String id = idName(res, view.getId());
        if (id != null) {
            sb.append(' ').append(id);
        }
        sb.append(" [").append(location[0]).append(',').append(location[1]).append("][")
                .append(location[0] + view.getWidth()).append(',')
                .append(location[1] + view.getHeight()).append(']');
        if (view.getVisibility() != View.VISIBLE) {
            sb.append(view.getVisibility() == View.GONE ? " GONE" : " INVISIBLE");
        }
        if (DUMP_VIEW_STATE) {
            if (view instanceof android.widget.Checkable) {
                sb.append(((android.widget.Checkable) view).isChecked() ? " checked" : " unchecked");
            }
            if (view instanceof android.widget.TextView) {
                sb.append(" \"").append(((android.widget.TextView) view).getText()).append('"');
            }
        }
        Log.d(TAG, sb.toString());
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0, n = group.getChildCount(); i < n; i++) {
                dump(group.getChildAt(i), depth + 1, location, res);
            }
        }
    }

    /** {@code app:id/name} or {@code android:id/name} for a view id; null if it has none. */
    public static String idName(Resources r, int id) {
        if (r == null || id == View.NO_ID || (id >>> 24) == 0) {
            return null;
        }
        try {
            String pkg;
            switch (id & 0xff000000) {
                case 0x7f000000: pkg = "app"; break;
                case 0x01000000: pkg = "android"; break;
                default: pkg = r.getResourcePackageName(id); break;
            }
            return pkg + ":" + r.getResourceTypeName(id) + "/" + r.getResourceEntryName(id);
        } catch (Resources.NotFoundException e) {
            return null;
        }
    }

    /** Logs, once per {@code feature}, that a resource feature is not supported yet. */
    public static void logUnsupportedOnce(String feature, CharSequence example) {
        synchronized (sLoggedUnsupported) {
            if (!sLoggedUnsupported.add(feature)) {
                return;
            }
        }
        Log.w(TAG, "Not supported yet, ignored: " + feature + " (e.g. " + example + ")");
    }

    // ---------------------------------------------------------------------------------------
    // Input

    /**
     * Delivers a touch or pointer event to the window (Activity, then the tree). A view that
     * calls {@code requestUnbufferedDispatch(MotionEvent)} during it makes the rest of the
     * gesture unbatched, until its UP or CANCEL (AOSP ViewRootImpl
     * {@code mUnbufferedInputDispatch}).
     */
    public boolean dispatchTouch(MotionEvent event) {
        final boolean trace = TouchTrace.ON && TouchTrace.traced(event);
        if (!mAdded || mFirst) {
            if (trace) {
                TouchTrace.log("dispatch: " + TouchTrace.name(event) + " dropped: "
                        + traceName() + " is not laid out yet");
            }
            return false;
        }
        final int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            mTouchTarget = embeddedTarget(event.getX(), event.getY());
            if (mTouchTarget != null) {
                WindowManagerGlobal.getInstance().activityTouched(mTouchTarget);
            }
        }
        final ViewRoot beside = mTouchTarget;
        if (beside != null && beside != this) {
            // The press was in the bounds of an Activity window beside this one.
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                mTouchTarget = null;
            }
            if (trace) {
                TouchTrace.log("dispatch: " + TouchTrace.name(event) + " passed from "
                        + traceName() + " to the embedded Activity window beside it");
            }
            return beside.dispatchTouch(event);
        }
        final long start = FrameStats.ENABLED ? System.nanoTime() : 0;
        if (action == MotionEvent.ACTION_DOWN) {
            ensureTouchMode(true);
            mUnbufferedGesture = false;
        }
        mAttachInfo.unbufferedDispatchRequested = false;
        // A wrapped Activity window's root view is placed in the frame (window coordinates).
        event.offsetLocation(-mFrameLeft, -mFrameTop);
        if (trace) {
            TouchTrace.log("dispatch: " + TouchTrace.name(event) + " to " + traceName()
                    + " at " + event.getX() + "," + event.getY()
                    + WindowManagerGlobal.getInstance().describeAbove(this));
            TouchTrace.begin();
        }
        final boolean handled;
        try {
            handled = mView.dispatchTouchEvent(event);
        } finally {
            event.offsetLocation(mFrameLeft, mFrameTop);
        }
        if (trace) {
            TouchTrace.end(event, mView, handled);
        }
        if (mAttachInfo.unbufferedDispatchRequested) {
            mAttachInfo.unbufferedDispatchRequested = false;
            mUnbufferedGesture = true;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            mUnbufferedGesture = false;
        }
        if (FrameStats.ENABLED) {
            FrameStats.input(System.nanoTime() - start);
        }
        return handled;
    }

    /** This root for the touch trace: its view and window type, title and flags. */
    private String traceName() {
        final String view = "ViewRoot of " + mView.getClass().getName();
        if (mParams == null) {
            return view + " (Activity window)";
        }
        return view + " (sub-window type " + mParams.type + " \"" + mParams.getTitle()
                + "\", flags 0x" + Integer.toHexString(mParams.flags) + ")";
    }

    /**
     * Where a press at {@code x}, {@code y} (window px) goes, for embedded Activity windows
     * (Activity Embedding): this root when it fills the task window, is no Activity window or
     * has the point in its bounds; else the root drawn under it whose bounds have it. Null
     * when none of them is embedded.
     */
    private ViewRoot embeddedTarget(float x, float y) {
        if (mParams != null) {
            return null;
        }
        boolean embedded = false;
        for (ViewRoot r = this; r != null; r = r.mUnderlay) {
            if (r.mEmbeddedBounds == null) {
                return embedded ? r : null;
            }
            embedded = true;
            if (r.mEmbeddedBounds.contains((int) x, (int) y)) {
                return r;
            }
        }
        return this;
    }

    /**
     * Whether motions from {@code source} go to the window as they arrive instead of in one
     * batch per frame: a view asked for it for the current gesture or for the source
     * ({@code View.requestUnbufferedDispatch}).
     */
    public boolean unbufferedDispatch(int source) {
        return mUnbufferedGesture || (mAttachInfo.unbufferedSource() & source) != 0;
    }

    /**
     * Delivers a generic motion event to the window: hover and scroll go to the view under
     * the pointer, other sources to the focused view.
     */
    public boolean dispatchGenericMotion(MotionEvent event) {
        if (!mAdded || mFirst) {
            return false;
        }
        final ViewRoot beside = event.isFromSource(android.view.InputDevice.SOURCE_CLASS_POINTER)
                ? embeddedTarget(event.getX(), event.getY()) : null;
        if (beside != null && beside != this) {
            return beside.dispatchGenericMotion(event);
        }
        final long start = FrameStats.ENABLED ? System.nanoTime() : 0;
        event.offsetLocation(-mFrameLeft, -mFrameTop);
        final boolean handled;
        try {
            handled = mView.dispatchGenericMotionEvent(event);
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE ->
                        setPointerIcon(mView.onResolvePointerIcon(event, 0));
                case MotionEvent.ACTION_HOVER_EXIT -> setPointerIcon(null);
                default -> {
                }
            }
        } finally {
            event.offsetLocation(mFrameLeft, mFrameTop);
        }
        if (FrameStats.ENABLED) {
            FrameStats.input(System.nanoTime() - start);
        }
        return handled;
    }

    /**
     * Shows the pointer shape the views under the hovering pointer asked for as the cursor
     * (AOSP ViewRootImpl updatePointerIcon); null means the default arrow.
     */
    private void setPointerIcon(android.view.PointerIcon icon) {
        droiduin.display.Cursor.show(this, icon);
    }

    /**
     * Delivers a key event to the window (AOSP's post-IME stages): navigation keys leave
     * touch mode, then the event goes to the Activity and the focused view, and unhandled
     * arrows and tab move focus. An unhandled Escape is delivered again as Back with
     * {@code FLAG_FALLBACK} (the {@code ESCAPE -> fallback BACK} of Android's key character
     * map), so apps can use Escape and it still closes the ones that don't; so is an
     * unhandled Alt+Left, a desktop's Back shortcut (a text field takes it to move to the line
     * start). Each follows its switch in the Hub ({@link droiduin.display.BackKeys}). Back,
     * either way, goes to the window's {@link BackDispatcher} instead while it has a
     * callback; see {@link #dispatchBack}.
     */
    /** AOSP ViewPostImeInputStage: an unhandled Ctrl chord is tried as a key shortcut. */
    private boolean dispatchShortcut(KeyEvent event) {
        return event.getAction() == KeyEvent.ACTION_DOWN && event.isCtrlPressed()
                && event.getRepeatCount() == 0 && !KeyEvent.isModifierKey(event.getKeyCode())
                && mView.dispatchKeyShortcutEvent(event);
    }

    /**
     * A key event for the window. Its keys held when it loses focus get canceled releases
     * ({@link HeldKeys}).
     */
    public boolean dispatchKey(KeyEvent event) {
        if (!mAdded || mFirst) {
            return false;
        }
        mHeldKeys.track(event);
        if (FrameStats.ENABLED && event.getKeyCode() == KeyEvent.KEYCODE_F12) {
            // Benchmark window boundary; the app never sees the key.
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                FrameStats.mark();
            }
            return true;
        }
        // Alt+Left stands for Back: it doesn't leave touch mode (a navigation key would, and be
        // consumed doing it).
        final boolean altLeft = event.getKeyCode() == KeyEvent.KEYCODE_DPAD_LEFT
                && event.hasModifiers(KeyEvent.META_ALT_ON);
        if (!altLeft && checkForLeavingTouchModeAndConsume(event)) {
            return true;
        }
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            return dispatchBack(event);
        }
        final boolean handled = mView.dispatchKeyEvent(event) || dispatchShortcut(event)
                || performFocusNavigation(event);
        if (event.getKeyCode() == KeyEvent.KEYCODE_ESCAPE
                || event.getKeyCode() == KeyEvent.KEYCODE_DPAD_LEFT) {
            return fallbackToBack(event, handled);
        }
        return handled;
    }

    /**
     * Focus left the window: its held keys get their canceled releases, posted, as AOSP's come
     * through the window's input channel after the event being handled (a press that opens a
     * dialog finishes before its cancel).
     */
    private void cancelHeldKeys() {
        final KeyEvent[] ups = mHeldKeys.cancel(android.os.SystemClock.uptimeMillis());
        if (ups != null) {
            mAttachInfo.handler.post(() -> {
                for (KeyEvent up : ups) {
                    dispatchKey(up);
                }
            });
        }
    }

    /** Whether an unhandled press of {@code event} stands for Back: Escape, or Alt+Left. */
    private static boolean backShortcut(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_ESCAPE) {
            return event.hasNoModifiers() && droiduin.display.BackKeys.escape();
        }
        return event.hasModifiers(KeyEvent.META_ALT_ON) && droiduin.display.BackKeys.altLeft();
    }

    private boolean fallbackToBack(KeyEvent event, boolean handled) {
        final int action = event.getAction();
        if (action == KeyEvent.ACTION_DOWN) {
            if (event.getRepeatCount() == 0) {
                mBackFallback = !handled && backShortcut(event);
            }
            if (!mBackFallback) {
                return handled;
            }
        } else if (action == KeyEvent.ACTION_UP && mBackFallback) {
            mBackFallback = false;
        } else {
            return handled;
        }
        final KeyEvent back = new KeyEvent(event.getDownTime(), event.getEventTime(), action,
                KeyEvent.KEYCODE_BACK, event.getRepeatCount(), 0,
                event.getDeviceId(), event.getScanCode(),
                event.getFlags() | KeyEvent.FLAG_FALLBACK, event.getSource());
        return dispatchBack(back) || handled;
    }

    /**
     * A Back key event: to the top {@code OnBackInvokedCallback} if the window has one (only
     * windows whose app opted in, {@code android:enableOnBackInvokedCallback}, can), else down
     * the key path ({@code onKeyDown}/{@code onKeyUp}, {@code onBackPressed}). The views still
     * see a press that went to a callback, with its release canceled, so the key path never
     * acts on it (AOSP {@code ViewRootImpl.doOnBackKeyEvent}). An opted-in Activity's window
     * always has one (the Activity's default, below the app's). Without a callback (apps that did
     * not opt in, and dialogs), the key path stands in for the system's compat callback, which
     * sends Back as keys: {@code onBackPressed} finishes the Activity, cancels the Dialog.
     */
    private boolean dispatchBack(KeyEvent event) {
        if (mBackDispatcher == null || !mBackDispatcher.dispatchBackKey(event)) {
            return mView.dispatchKeyEvent(event);
        }
        mView.dispatchKeyEvent(event.getAction() == KeyEvent.ACTION_UP
                ? KeyEvent.changeFlags(event, event.getFlags() | KeyEvent.FLAG_CANCELED)
                : event);
        return true;
    }

    /** Set by the Activity or Dialog that owns this window. */
    public void setBackDispatcher(BackDispatcher dispatcher) {
        mBackDispatcher = dispatcher;
    }

    /** The end of {@code View.findOnBackInvokedDispatcher}: this window's dispatcher. */
    @Override
    public android.window.OnBackInvokedDispatcher findOnBackInvokedDispatcherForChild(
            View child, View requester) {
        return mBackDispatcher;
    }

    private boolean checkForLeavingTouchModeAndConsume(KeyEvent event) {
        if (!mAttachInfo.inTouchMode) {
            return false;
        }
        final int action = event.getAction();
        if (action != KeyEvent.ACTION_DOWN && action != KeyEvent.ACTION_MULTIPLE) {
            return false;
        }
        if (isNavigationKey(event)) {
            return ensureTouchMode(false);
        }
        if (event.getUnicodeChar() != 0) {
            // A typing key leaves touch mode but is not consumed.
            ensureTouchMode(false);
        }
        return false;
    }

    private static boolean isNavigationKey(KeyEvent event) {
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_PAGE_UP:
            case KeyEvent.KEYCODE_PAGE_DOWN:
            case KeyEvent.KEYCODE_MOVE_HOME:
            case KeyEvent.KEYCODE_MOVE_END:
            case KeyEvent.KEYCODE_TAB:
            case KeyEvent.KEYCODE_SPACE:
            case KeyEvent.KEYCODE_ENTER:
                return true;
            default:
                return false;
        }
    }

    /**
     * Enters or leaves touch mode in every window, this one last (on Android the other
     * windows hear of it before the event that changed it reaches this one's views); returns
     * true if leaving it moved focus in this window.
     */
    private boolean ensureTouchMode(boolean inTouchMode) {
        if (mAttachInfo.inTouchMode == inTouchMode) {
            return false;
        }
        sInTouchMode = inTouchMode;
        final ViewRoot[] roots;
        synchronized (sAttached) {
            roots = sAttached.toArray(new ViewRoot[0]);
        }
        for (ViewRoot root : roots) {
            // Windows of other threads (their own Looper) are left alone.
            if (root != this && root.mAttachInfo.handler.getLooper() == Looper.myLooper()) {
                root.ensureTouchModeLocally(inTouchMode);
            }
        }
        return ensureTouchModeLocally(inTouchMode);
    }

    /** Enters or leaves touch mode in this window; returns true if leaving it moved focus. */
    private boolean ensureTouchModeLocally(boolean inTouchMode) {
        if (mAttachInfo.inTouchMode == inTouchMode) {
            return false;
        }
        mAttachInfo.inTouchMode = inTouchMode;
        ViewAccess.get().dispatchOnTouchModeChanged(mAttachInfo.treeObserver, inTouchMode);
        final View focused = mView.findFocus();
        if (inTouchMode) {
            if (focused != null && !focused.isFocusableInTouchMode()) {
                focused.clearFocus();
            }
            return false;
        }
        if (focused != null) {
            return false;
        }
        final View next = focusSearch(null, View.FOCUS_DOWN);
        return next != null && next.requestFocus(View.FOCUS_DOWN);
    }

    private boolean performFocusNavigation(KeyEvent event) {
        if (event.getAction() != KeyEvent.ACTION_DOWN) {
            return false;
        }
        int direction = 0;
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (event.hasNoModifiers()) {
                    direction = View.FOCUS_LEFT;
                }
                break;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (event.hasNoModifiers()) {
                    direction = View.FOCUS_RIGHT;
                }
                break;
            case KeyEvent.KEYCODE_DPAD_UP:
                if (event.hasNoModifiers()) {
                    direction = View.FOCUS_UP;
                }
                break;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (event.hasNoModifiers()) {
                    direction = View.FOCUS_DOWN;
                }
                break;
            case KeyEvent.KEYCODE_TAB:
                if (event.hasNoModifiers()) {
                    direction = View.FOCUS_FORWARD;
                } else if (event.hasModifiers(KeyEvent.META_SHIFT_ON)) {
                    direction = View.FOCUS_BACKWARD;
                }
                break;
            default:
                break;
        }
        if (direction == 0) {
            return false;
        }
        final View focused = mView.findFocus();
        final View next = focused != null ? focused.focusSearch(direction)
                : focusSearch(null, direction);
        return next != null && next != focused && next.requestFocus(direction);
    }

    // ---------------------------------------------------------------------------------------
    // ViewParent

    @Override
    public void requestLayout() {
        // AOSP: the second pass for requests during layout runs now, not next frame.
        if (!mHandlingLayoutInLayoutRequest) {
            mLayoutRequested = true;
            scheduleTraversals();
        }
    }

    @Override
    public boolean isLayoutRequested() {
        return mLayoutRequested;
    }

    @Override
    public ViewParent getParent() {
        return null;
    }

    /** AOSP ViewRootImpl: the geometric search of {@link android.view.FocusFinder}. */
    @Override
    public View focusSearch(View focused, int direction) {
        if (!(mView instanceof android.view.ViewGroup)) {
            return null;
        }
        return android.view.FocusFinder.getInstance().findNextFocus(
                (android.view.ViewGroup) mView, focused, direction);
    }

    @Override
    public void requestChildFocus(View child, View focused) {
        scheduleTraversals();
        android.view.inputmethod.InputMethodManager.get().focusChanged(mView);
    }

    @Override
    public void clearChildFocus(View child) {
        scheduleTraversals();
        android.view.inputmethod.InputMethodManager.get().focusChanged(mView);
    }

    @Override
    @Deprecated
    public void invalidateChild(View child, android.graphics.Rect r) {
        invalidate();
    }

    @Override
    @Deprecated
    public ViewParent invalidateChildInParent(int[] location, android.graphics.Rect r) {
        invalidate();
        return null;
    }

    @Override
    public void onDescendantInvalidated(View child, View target) {
        invalidate();
    }

    @Override
    public void focusableViewAvailable(View v) {
    }

    @Override
    public void bringChildToFront(View child) {
    }

    @Override
    public boolean canResolveLayoutDirection() {
        return true;
    }

    @Override
    public boolean canResolveTextAlignment() {
        return true;
    }

    @Override
    public boolean canResolveTextDirection() {
        return true;
    }

    @Override
    public void childDrawableStateChanged(View child) {
    }

    @Override
    public void childHasTransientStateChanged(View child, boolean hasTransientState) {
    }

    @Override
    public void createContextMenu(android.view.ContextMenu menu) {
    }

    @Override
    public boolean getChildVisibleRect(View child, android.graphics.Rect r, android.graphics.Point offset) {
        if (child != mView) {
            throw new RuntimeException("child is not mine, honest!");
        }
        return r.intersect(0, 0, mWidth, mHeight);
    }

    @Override
    public int getLayoutDirection() {
        return View.LAYOUT_DIRECTION_LTR;
    }

    @Override
    public ViewParent getParentForAccessibility() {
        return null;
    }

    @Override
    public int getTextAlignment() {
        return View.TEXT_ALIGNMENT_GRAVITY;
    }

    @Override
    public int getTextDirection() {
        return View.TEXT_DIRECTION_FIRST_STRONG;
    }

    @Override
    public boolean isLayoutDirectionResolved() {
        return true;
    }

    @Override
    public boolean isTextAlignmentResolved() {
        return true;
    }

    @Override
    public boolean isTextDirectionResolved() {
        return true;
    }

    @Override
    public View keyboardNavigationClusterSearch(View currentCluster, int direction) {
        return null;
    }

    @Override
    public void notifySubtreeAccessibilityStateChanged(View child, View source, int changeType) {
    }

    @Override
    public boolean onNestedFling(View target, float velocityX, float velocityY, boolean consumed) {
        return false;
    }

    @Override
    public boolean onNestedPreFling(View target, float velocityX, float velocityY) {
        return false;
    }

    @Override
    public boolean onNestedPrePerformAccessibilityAction(View target, int action, android.os.Bundle arguments) {
        return false;
    }

    @Override
    public void onNestedPreScroll(View target, int dx, int dy, int[] consumed) {
    }

    @Override
    public void onNestedScroll(View target, int dxConsumed, int dyConsumed, int dxUnconsumed, int dyUnconsumed) {
    }

    @Override
    public void onNestedScrollAccepted(View child, View target, int nestedScrollAxes) {
    }

    @Override
    public boolean onStartNestedScroll(View child, View target, int nestedScrollAxes) {
        return false;
    }

    @Override
    public void onStopNestedScroll(View target) {
    }

    @Override
    public void recomputeViewAttributes(View child) {
        if (child == mView) {
            mAttachInfo.recomputeGlobalAttributes = true;
            scheduleTraversals();
        }
    }

    @Override
    public boolean requestChildRectangleOnScreen(View child, android.graphics.Rect rectangle, boolean immediate) {
        return false;
    }

    @Override
    public void requestDisallowInterceptTouchEvent(boolean disallowIntercept) {
    }

    /** The state the window's views share (AOSP {@code View.AttachInfo}). */
    public AttachInfo attachInfo() {
        return mAttachInfo;
    }

    /**
     * AOSP {@code setOnContentApplyWindowInsetsListener}: whether the framework fits the
     * window's content to its insets ({@link AttachInfo#contentFitsSystemWindows}).
     */
    void setContentFitsSystemWindows(boolean fits) {
        mAttachInfo.contentFitsSystemWindows = fits;
        // System windows will be fitted on first traversal, so no reason to request additional
        // (possibly getting executed after the first traversal).
        if (!mFirst) {
            requestFitSystemWindows();
        }
    }

    @Override
    public void requestFitSystemWindows() {
        mApplyInsetsRequested = true;
        scheduleTraversals();
    }

    @Override
    public boolean requestSendAccessibilityEvent(View child, android.view.accessibility.AccessibilityEvent event) {
        // AOSP ViewRootImpl: events only go out while an assistive technology listens.
        final android.view.accessibility.AccessibilityManager manager =
                android.view.accessibility.AccessibilityManager.getInstance();
        if (!manager.isEnabled()) {
            return false;
        }
        manager.sendAccessibilityEvent(event);
        return true;
    }

    /** A SurfaceView joined the tree: what is behind the window shows through its hole. */
    @Override
    public void requestTransparentRegion(View child) {
        mTransparentRegionRequested = true;
    }

    @Override
    public boolean showContextMenuForChild(View originalView) {
        return false;
    }

    @Override
    public boolean showContextMenuForChild(View originalView, float x, float y) {
        return false;
    }

    @Override
    public android.view.ActionMode startActionModeForChild(View originalView, android.view.ActionMode.Callback callback) {
        return null;
    }

    @Override
    public android.view.ActionMode startActionModeForChild(View originalView, android.view.ActionMode.Callback callback, int type) {
        return null;
    }
}
