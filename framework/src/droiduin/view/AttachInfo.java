package droiduin.view;

import android.os.Handler;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewTreeObserver;

/**
 * Window state shared by every view attached to one {@link ViewRoot} (AOSP
 * {@code View.AttachInfo}): the main-thread Handler that {@code View.post} uses, the root
 * view, the window's {@link ViewTreeObserver} and display, window focus, visibility and touch
 * mode, and the key dispatcher state.
 */
public final class AttachInfo {
    public final ViewRoot root;
    public final Handler handler;
    public final View rootView;
    public final ViewTreeObserver treeObserver = ViewAccess.get().newTreeObserver();
    public final KeyEvent.DispatcherState keyDispatchState = new KeyEvent.DispatcherState();
    /** The window's display: its size and density follow the window's metrics. */
    public final android.view.Display display;
    public boolean hasWindowFocus;
    public boolean inTouchMode = true;
    /** {@code SystemClock.uptimeMillis()} at the start of the current draw. */
    public long drawingTime;
    /** Set when a view scrolled; the next draw fires the observer's scroll listeners. */
    public boolean viewScrollChanged;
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

    AttachInfo(ViewRoot root, Handler handler, View rootView) {
        this.root = root;
        this.handler = handler;
        this.rootView = rootView;
        this.display = android.view.Display.forWindow(
                rootView.getResources().getDisplayMetrics());
    }
}
