package droiduin.view;

import android.os.Handler;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewTreeObserver;

/**
 * Window state shared by every view attached to one {@link ViewRoot} (AOSP
 * {@code View.AttachInfo}): the main-thread Handler that {@code View.post} uses, the root
 * view, the window's {@link ViewTreeObserver}, window focus and touch mode, and the key
 * dispatcher state.
 */
public final class AttachInfo {
    public final ViewRoot root;
    public final Handler handler;
    public final View rootView;
    public final ViewTreeObserver treeObserver = ViewAccess.get().newTreeObserver();
    public final KeyEvent.DispatcherState keyDispatchState = new KeyEvent.DispatcherState();
    public boolean hasWindowFocus;
    public boolean inTouchMode = true;
    /** {@code SystemClock.uptimeMillis()} at the start of the current draw. */
    public long drawingTime;
    /** Set when a view scrolled; the next draw fires the observer's scroll listeners. */
    public boolean viewScrollChanged;

    AttachInfo(ViewRoot root, Handler handler, View rootView) {
        this.root = root;
        this.handler = handler;
        this.rootView = rootView;
    }
}
