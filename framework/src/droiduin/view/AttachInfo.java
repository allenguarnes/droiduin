package droiduin.view;

import android.os.Handler;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewTreeObserver;

/**
 * Window state shared by every view attached to one {@link ViewRoot} (AOSP
 * {@code View.AttachInfo}): the main-thread Handler that {@code View.post} uses, the root
 * view, the window's {@link ViewTreeObserver} and display, window focus, visibility and touch
 * mode, the key dispatcher state, and the views' requests for unbatched input.
 */
public final class AttachInfo {
    public final ViewRoot root;
    public final Handler handler;
    public final View rootView;
    public final ViewTreeObserver treeObserver = ViewAccess.get().newTreeObserver();
    public final KeyEvent.DispatcherState keyDispatchState = new KeyEvent.DispatcherState();
    /** The window's display: its size and density follow the window's metrics. */
    public final android.view.Display display;
    /**
     * AOSP {@code mContentOnApplyWindowInsetsListener != null}: the window's decor fits
     * system windows, so the framework fits its content to the insets (set by
     * {@link PhoneWindow} for its decor; other windows have no listener).
     */
    public boolean contentFitsSystemWindows;
    /**
     * AOSP {@code mSystemUiVisibility}: the system UI flags the window's visible views ask
     * for, less {@link #disabledSystemUiVisibility}, plus those the window's flags imply
     * ({@code View.getWindowSystemUiVisibility}); collected by {@link ViewRoot}.
     */
    public int systemUiVisibility;
    /** AOSP {@code mDisabledSystemUiVisibility} ({@code View.setDisabledSystemUiVisibility}). */
    public int disabledSystemUiVisibility;
    /**
     * AOSP {@code mAccessibilityFetchFlags} with
     * {@code FLAG_SERVICE_REQUESTS_INCLUDE_NOT_IMPORTANT_VIEWS}: the node tree being built has
     * every view, not only those important for accessibility ({@code View.includeForAccessibility}).
     */
    public boolean includeNotImportantViews;
    /** A view's attributes changed: the next traversal collects them again. */
    public boolean recomputeGlobalAttributes;
    public boolean hasWindowFocus;
    public boolean inTouchMode = true;
    /** {@code SystemClock.uptimeMillis()} at the start of the current draw. */
    public long drawingTime;
    /** Set when a view scrolled; the next draw fires the observer's scroll listeners. */
    public boolean viewScrollChanged;
    /** The view whose {@code requestLayout} is walking up to the root (AOSP), or null. */
    public View viewRequestingLayout;
    /** The window's identity ({@code View.getWindowToken}). */
    public final android.os.IBinder windowToken = new WindowToken();
    /** The window's {@code View.getWindowId}, made on first use. */
    public android.view.WindowId windowId;
    /** For a sub-window, the token of the Activity window it belongs to; else null. */
    public android.os.IBinder panelParentWindowToken;
    /** The window's place relative to its Activity window, px ({@code getLocationOnScreen}). */
    public int windowLeft;
    public int windowTop;
    /**
     * {@code View.getWindowVisibility}: GONE while the window's Activity is stopped
     * ({@link ViewRoot#setWindowStopped}).
     */
    public int windowVisibility = View.VISIBLE;
    /**
     * Set by {@code View.requestUnbufferedDispatch(MotionEvent)} during a pointer dispatch:
     * the rest of that gesture goes unbatched ({@link ViewRoot#dispatchTouch}).
     */
    public boolean unbufferedDispatchRequested;
    /** Attached views that asked for unbatched sources, and the sources each asked for. */
    private final java.util.ArrayList<View> mUnbufferedViews = new java.util.ArrayList<>(1);
    private int[] mUnbufferedSources = new int[1];

    /**
     * Records {@code View.requestUnbufferedDispatch(int)} for an attached view; 0 forgets
     * it (also on detach).
     */
    public void setUnbufferedSource(View view, int source) {
        int i = mUnbufferedViews.indexOf(view);
        if (source == 0) {
            if (i >= 0) {
                final int last = mUnbufferedViews.size() - 1;
                mUnbufferedSources[i] = mUnbufferedSources[last];
                mUnbufferedViews.set(i, mUnbufferedViews.get(last));
                mUnbufferedViews.remove(last);
            }
            return;
        }
        if (i < 0) {
            i = mUnbufferedViews.size();
            mUnbufferedViews.add(view);
            if (i == mUnbufferedSources.length) {
                mUnbufferedSources = java.util.Arrays.copyOf(mUnbufferedSources, i * 2);
            }
        }
        mUnbufferedSources[i] = source;
    }

    /**
     * The input sources the window delivers unbatched, as AOSP's ViewGroup
     * {@code onDescendantUnbufferedRequested} folds them up to the root: pointer sources any
     * attached view asked for (pointer events need not go to the focused view), other sources
     * only those the views on the focus path asked for.
     */
    public int unbufferedSource() {
        int source = 0;
        for (int i = 0, n = mUnbufferedViews.size(); i < n; i++) {
            final int s = mUnbufferedSources[i];
            if ((s & android.view.InputDevice.SOURCE_CLASS_POINTER) != 0) {
                source |= android.view.InputDevice.SOURCE_CLASS_POINTER;
            }
            if (mUnbufferedViews.get(i).hasFocus()) {
                source |= s & ~android.view.InputDevice.SOURCE_CLASS_POINTER;
            }
        }
        return source;
    }

    AttachInfo(ViewRoot root, Handler handler, View rootView) {
        this.root = root;
        this.handler = handler;
        this.rootView = rootView;
        // AOSP: the display the window was added on, its context's.
        this.display = rootView.getContext().getDisplay();
    }
}
