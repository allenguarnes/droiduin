package android.view;

import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.Log;

import droiduin.display.SubWindow;
import droiduin.view.ViewRoot;

import java.util.ArrayList;

/**
 * The app's windows, bottom to top (AOSP {@code WindowManagerGlobal}): every view added
 * through a {@link WindowManager} gets a {@link ViewRoot}, and every window above an Activity
 * window gets a native surface ({@link SubWindow}) picked by its type: sub-window types
 * (panels, popups) become popups of their parent window, {@code TYPE_TOAST} a popup without
 * input, overlay types ("display over other apps": {@code TYPE_APPLICATION_OVERLAY} and the
 * deprecated system alert types, AOSP {@code isSystemAlertWindowType}) desktop windows of
 * their own without a parent, other system types popups without a grab, and application
 * types (dialogs) subsurfaces inside their parent window. Activity windows
 * ({@code TYPE_BASE_APPLICATION}) are the task window's: one whose attributes wrap it (a
 * dialog-themed Activity) is measured and placed inside it by its root
 * ({@link ViewRoot}), over the Activity below.
 *
 * <p>A window's parent is the window whose token its attributes carry, else the window of
 * the {@link Window} its window manager belongs to (a dialog shown before its Activity is
 * visible waits for it), else the topmost Activity window. An overlay has none: it needs no
 * Activity window, and closing them leaves it open.
 *
 * <p>Without a system server, this is also the input and focus policy of Android's window
 * manager, per desktop window: the task's window with the windows on top of it, and each
 * overlay with its own (the compositor stacks and focuses desktop windows). Window focus goes
 * to the topmost focusable window (AOSP {@code canReceiveKeys}: no {@code FLAG_NOT_FOCUSABLE}
 * and its root view shown, re-checked when either changes) of the desktop window that has
 * the compositor's keyboard focus (of the task's when that one has none, as for an overlay
 * that is not focusable), keys go to that window, and a press below a touch-modal window
 * (focusable, touchable and without {@code FLAG_NOT_TOUCH_MODAL}) of the same desktop window
 * is delivered to that window as {@code ACTION_OUTSIDE} instead; windows with
 * {@code FLAG_WATCH_OUTSIDE_TOUCH} above the touched one get {@code ACTION_OUTSIDE} too. A
 * window that takes no touches ({@code FLAG_NOT_TOUCHABLE}, or hidden) lets the pointer
 * through to the windows below it. The topmost window with
 * {@code FLAG_DIM_BEHIND} dims every window below it in its desktop window by its
 * {@code dimAmount}: each such window draws a black scrim over its own frame, which is the
 * dim layer's effect without a surface of its own. A window resized re-measures and re-places
 * the windows on top of it.
 *
 * <p>Stacking follows AOSP's z-order within the task ({@code WindowToken}'s comparator and
 * {@code WindowState}'s sub-layers): application windows (the Activity's, dialogs) stack in
 * the order they were added, and each one's sub-windows (popups, panels) sit just above it,
 * below every later application window. A popup covered that way by a dialog can't stay an
 * {@code xdg_popup}, which the compositor shows above everything in the toplevel:
 * {@link #updateStacking} makes it a subsurface below that dialog
 * ({@link SubWindow#setStacking}).
 */
@droiduin.Internal
public final class WindowManagerGlobal {
    private static final String TAG = "WindowManager";
    private static WindowManagerGlobal sInstance;

    /** Bottom to top. */
    private final ArrayList<Record> mWindows = new ArrayList<>();
    /**
     * AOSP's {@code mViews}: the windows' root views, kept for libraries that read it by
     * reflection or swap in a list of their own to hear windows come and go (Square's
     * Curtains, under LeakCanary and others), so it is updated with {@code add} and
     * {@code remove(int)} as AOSP does. Not final: they set it.
     */
    private ArrayList<View> mViews = new ArrayList<>();
    /** The window with window focus, as last decided (logged when it changes). */
    private Record mFocused;
    /**
     * The Activity window last pressed among Activity windows side by side (Activity
     * Embedding): it and its windows take focus before the others; null for the top's.
     */
    private Record mTouchedActivity;

    private static final class Record {
        final View view;
        final ViewRoot root;
        WindowManager.LayoutParams params;
        /** The window this one is on top of; null for Activity windows. */
        Record parent;
        /** The Activity window this one waits for, while its decor is not added yet. */
        Window pendingParent;
        /** Null for Activity windows, whose surface the launcher attaches. */
        SubWindow surface;
        boolean removing;
        /** Stopped with the Activity it is on ({@link #setStoppedState}). */
        boolean stopped;

        Record(View view, ViewRoot root, WindowManager.LayoutParams params) {
            this.view = view;
            this.root = root;
            this.params = params;
        }

        boolean isActivity() {
            return params.type == WindowManager.LayoutParams.TYPE_BASE_APPLICATION;
        }

        /**
         * The overlay this window is in (itself, or the overlay below its parents); null for
         * the task's windows.
         */
        Record overlay() {
            Record r = this;
            while (r.parent != null) {
                r = r.parent;
            }
            return r.surface != null && r.surface.isOverlay() ? r : null;
        }

        /** Whether its root view is shown (AOSP hides the surface of a window that isn't). */
        boolean shown() {
            return !removing && !stopped && view.getVisibility() == View.VISIBLE;
        }

        /** AOSP {@code WindowState.canReceiveKeys}: focusable and shown. */
        boolean focusable() {
            return (params.flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) == 0
                    && shown();
        }

        boolean touchable() {
            return (params.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0
                    && shown();
        }

        /** The Activity window this window is on (itself for one); null for an overlay. */
        Record activity() {
            Record r = this;
            while (r.parent != null) {
                r = r.parent;
            }
            return r.isActivity() ? r : null;
        }

        boolean touchModal() {
            return focusable() && touchable() && (params.flags
                    & WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL) == 0;
        }
    }

    private WindowManagerGlobal() {}

    public static synchronized WindowManagerGlobal getInstance() {
        if (sInstance == null) {
            sInstance = new WindowManagerGlobal();
        }
        return sInstance;
    }

    // ---------------------------------------------------------------------------------------
    // ViewManager

    /** Adds {@code view} as a window; {@code parentWindow} is its window manager's window. */
    public void addView(View view, ViewGroup.LayoutParams params, Window parentWindow) {
        if (view == null) {
            throw new IllegalArgumentException("view must not be null");
        }
        if (!(params instanceof WindowManager.LayoutParams)) {
            throw new IllegalArgumentException("Params must be WindowManager.LayoutParams");
        }
        if (indexOf(view) >= 0) {
            throw new IllegalStateException("View " + view
                    + " has already been added to the window manager.");
        }
        final WindowManager.LayoutParams wparams = (WindowManager.LayoutParams) params;
        view.setLayoutParams(wparams);
        final DisplayMetrics metrics = view.getResources().getDisplayMetrics();
        final int type = wparams.type;
        if (type == WindowManager.LayoutParams.TYPE_BASE_APPLICATION) {
            Record r = new Record(view, new ViewRoot(view, metrics.widthPixels,
                    metrics.heightPixels), wparams);
            mWindows.add(r);
            mViews.add(view);
            // A new Activity window is the focused one.
            mTouchedActivity = null;
            r.root.attach();
            adoptPending(r);
            updateStacking();
            updateWindowFocus();
            updateDim();
            return;
        }
        final boolean overlay = isOverlayType(type);
        Record parent = overlay ? null : parentOf(wparams, parentWindow);
        ViewRoot parentRoot = parent != null ? parent.root : null;
        ViewRoot root = new ViewRoot(view,
                parentRoot != null ? parentRoot.getWidth() : metrics.widthPixels,
                parentRoot != null ? parentRoot.getHeight() : metrics.heightPixels);
        final Record r = new Record(view, root, wparams);
        r.parent = parent;
        // On a stopped Activity (or a window stopped with it): hidden until it starts again.
        r.stopped = parent != null && (parent.stopped || parentRoot.isWindowStopped());
        if (r.stopped) {
            root.setWindowStopped(true);
        }
        if (parent == null && parentWindow != null && !overlay) {
            r.pendingParent = parentWindow;
        }
        final int kind;
        if (overlay) {
            kind = SubWindow.OVERLAY;
        } else if (type >= WindowManager.LayoutParams.FIRST_SUB_WINDOW
                && type <= WindowManager.LayoutParams.LAST_SUB_WINDOW) {
            kind = SubWindow.POPUP;
        } else if (type == WindowManager.LayoutParams.TYPE_TOAST) {
            kind = SubWindow.TOAST;
        } else if (type >= WindowManager.LayoutParams.FIRST_SYSTEM_WINDOW) {
            kind = SubWindow.POPUP;
        } else {
            kind = SubWindow.DIALOG;
        }
        root.setWindowParams(wparams, parentRoot);
        r.surface = new SubWindow(root, parentRoot, kind, wparams, new Runnable() {
                    @Override
                    public void run() {
                        closeRequested(r, kind);
                    }
                });
        mWindows.add(r);
        mViews.add(view);
        // A window added without touches (FLAG_NOT_TOUCHABLE, as androidx's STYLE_NO_INPUT
        // dialogs) lets the pointer through from its first frame on.
        r.surface.setTouchable(r.touchable());
        r.surface.attach();
        root.attach();
        updateStacking();
        updateWindowFocus();
        updateDim();
    }

    /** AOSP {@code WindowManager.LayoutParams.isSystemAlertWindowType}. */
    private static boolean isOverlayType(int type) {
        switch (type) {
            case WindowManager.LayoutParams.TYPE_PHONE:
            case WindowManager.LayoutParams.TYPE_PRIORITY_PHONE:
            case WindowManager.LayoutParams.TYPE_SYSTEM_ALERT:
            case WindowManager.LayoutParams.TYPE_SYSTEM_ERROR:
            case WindowManager.LayoutParams.TYPE_SYSTEM_OVERLAY:
            case WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY:
                return true;
            default:
                return false;
        }
    }

    /** The root views of the windows, bottom to top (AOSP {@code getWindowViews}). */
    public java.util.List<View> getWindowViews() {
        ArrayList<View> views = new ArrayList<>(mWindows.size());
        for (Record r : mWindows) {
            if (!r.removing) views.add(r.view);
        }
        return views;
    }

    /** Applies new attributes to a window. */
    public void updateViewLayout(View view, ViewGroup.LayoutParams params) {
        if (!(params instanceof WindowManager.LayoutParams)) {
            throw new IllegalArgumentException("Params must be WindowManager.LayoutParams");
        }
        final int i = indexOf(view);
        if (i < 0) {
            throw new IllegalArgumentException("View=" + view + " not attached to window manager");
        }
        final WindowManager.LayoutParams wparams = (WindowManager.LayoutParams) params;
        view.setLayoutParams(wparams);
        final Record r = mWindows.get(i);
        r.params = wparams;
        if (r.surface != null) {
            r.root.setWindowParams(wparams, r.parent != null ? r.parent.root : null);
            r.surface.setParams(wparams);
            r.surface.setTouchable(r.touchable());
        } else {
            // An Activity window's root reads its window's attributes: a new size or gravity
            // places it again (a wrapped, dialog-themed Activity).
            r.root.windowAttributesChanged();
        }
        updateWindowFocus();
        updateDim();
    }

    /**
     * Makes overlay window {@code view} a child of another process's toplevel, exported as
     * {@code handle} ({@link SubWindow#setForeignParent}): system UI a service shows for an
     * app (autofill), placed over that app's window. Call right after {@link #addView}.
     */
    public void setForeignParent(View view, String handle, boolean modal) {
        final int i = indexOf(view);
        if (i < 0) {
            throw new IllegalArgumentException("View=" + view + " not attached to window manager");
        }
        final Record r = mWindows.get(i);
        if (r.surface != null) {
            r.surface.setForeignParent(handle, modal);
        }
    }

    /** Removes a window, and every window on top of it first. */
    public void removeView(View view, boolean immediate) {
        final int i = indexOf(view);
        if (i < 0) {
            throw new IllegalArgumentException("View=" + view + " not attached to window manager");
        }
        final Record r = mWindows.get(i);
        // Removed again from its own onDetachedFromWindow (Reddit): AOSP's doDie returns
        // once mRemoved is set, so the second removal does nothing.
        if (!r.removing) {
            remove(r);
        }
    }

    /** A root died (its Activity was destroyed): forget its window and close its children. */
    public void doRemoveView(ViewRoot root) {
        final Record r = recordOf(root);
        if (r != null && !r.removing) {
            remove(r);
        }
    }

    private void remove(Record r) {
        r.removing = true;
        for (Object o : mWindows.toArray()) {
            Record child = (Record) o;
            if (child.parent == r && !child.removing) {
                if (r.isActivity()) {
                    Log.e(TAG, "Activity window has leaked window " + child.view
                            + "; removing it");
                }
                remove(child);
            }
        }
        if (r.surface != null) {
            r.surface.destroy();
        }
        r.root.die();
        mWindows.remove(r);
        if (r == mTouchedActivity) {
            mTouchedActivity = null;
        }
        final int index = mViews.indexOf(r.view);
        if (index >= 0) {
            mViews.remove(index);
        }
        updateWindowFocus();
        updateDim();
    }

    /**
     * Tells each popup whether a later application window covers it in AOSP's order (see the
     * class comment): one of the same desktop window, not on top of the popup itself, added
     * after the application window the popup belongs to; and below which of its siblings it
     * goes then: the lowest such window with the same parent.
     */
    private void updateStacking() {
        for (int i = 0, n = mWindows.size(); i < n; i++) {
            final Record p = mWindows.get(i);
            if (p.surface == null || p.removing || !isSubWindowType(p.params.type)) {
                continue;
            }
            final int base = mWindows.indexOf(applicationWindow(p));
            boolean covered = false;
            Record below = null;
            for (int j = base + 1; j < n; j++) {
                final Record q = mWindows.get(j);
                if (q.removing || q.surface == null || isSubWindowType(q.params.type)
                        || q.overlay() != p.overlay() || isOnTopOf(q, p)) {
                    continue;
                }
                final int type = q.params.type;
                if (type < WindowManager.LayoutParams.FIRST_APPLICATION_WINDOW
                        || type > WindowManager.LayoutParams.LAST_APPLICATION_WINDOW) {
                    continue; // toasts and system windows are popups above everything
                }
                covered = true;
                if (q.parent == p.parent) {
                    below = q;
                    break;
                }
            }
            p.surface.setStacking(covered, below != null ? below.surface : null);
        }
    }

    private static boolean isSubWindowType(int type) {
        return type >= WindowManager.LayoutParams.FIRST_SUB_WINDOW
                && type <= WindowManager.LayoutParams.LAST_SUB_WINDOW;
    }

    /** The application window a sub-window belongs to: its nearest non-sub-window parent. */
    private static Record applicationWindow(Record r) {
        while (r.parent != null && isSubWindowType(r.params.type)) {
            r = r.parent;
        }
        return r;
    }

    /** Whether {@code q} is on top of {@code p}: {@code p} is one of its parents. */
    private static boolean isOnTopOf(Record q, Record p) {
        for (Record r = q.parent; r != null; r = r.parent) {
            if (r == p) {
                return true;
            }
        }
        return false;
    }

    /** AOSP's dim layer: below the topmost dimming window, every window is dimmed by it. */
    private void updateDim() {
        final ArrayList<Record> dimmers = new ArrayList<>(2); // one per desktop window
        for (int i = mWindows.size() - 1; i >= 0; i--) {
            final Record r = mWindows.get(i);
            final Record group = r.overlay();
            Record dimmer = null;
            for (int j = 0; j < dimmers.size() && dimmer == null; j++) {
                if (dimmers.get(j).overlay() == group) {
                    dimmer = dimmers.get(j);
                }
            }
            r.root.setDimAmount(dimmer != null ? dimmer.params.dimAmount : 0);
            if (dimmer == null && r.shown()
                    && (r.params.flags & WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0) {
                dimmers.add(r);
            }
        }
    }

    /**
     * AOSP {@code setStoppedState}: {@code root}'s Activity stopped or started again, and with
     * it every window on top of it (its dialogs and popups, which carry its token), and theirs.
     * A stopped window shows nothing and takes neither focus nor touches, as AOSP hides the
     * surfaces of an app token that isn't visible; its root is stopped too
     * ({@link ViewRoot#setWindowStopped}).
     */
    public void setStoppedState(ViewRoot root, boolean stopped) {
        root.setWindowStopped(stopped);
        for (Object o : mWindows.toArray()) {
            Record r = (Record) o;
            if (r.parent != null && r.parent.root == root && r.stopped != stopped) {
                r.stopped = stopped;
                setStoppedState(r.root, stopped);
                if (r.surface != null) {
                    r.surface.setTouchable(r.touchable());
                }
            }
        }
        updateWindowFocus();
        updateDim();
    }

    /**
     * {@code root}'s view was shown or hidden ({@code View.setVisibility} on a window's root):
     * a hidden window takes neither focus nor touches and dims nothing, as AOSP hides its
     * surface.
     */
    public void rootVisibilityChanged(ViewRoot root) {
        final Record r = recordOf(root);
        if (r == null) {
            return;
        }
        if (r.surface != null) {
            r.surface.setTouchable(r.touchable());
        }
        updateWindowFocus();
        updateDim();
    }

    /** {@code root}'s window has a new size: the windows on top of it are measured and placed again. */
    public void windowResized(ViewRoot root) {
        for (Object o : mWindows.toArray()) {
            Record r = (Record) o;
            if (r.parent != null && r.parent.root == root && r.surface != null) {
                r.root.setWindowParams(r.params, root);
                r.surface.setParams(r.params);
            }
        }
    }

    /** The root's frame sink changed: windows waiting for its surface can open theirs. */
    public void frameSinkChanged(ViewRoot root) {
        for (Object o : mWindows.toArray()) {
            Record r = (Record) o;
            if (r.parent != null && r.parent.root == root && r.surface != null) {
                r.surface.parentSurfaceChanged();
            }
        }
    }

    private int indexOf(View view) {
        for (int i = 0, n = mWindows.size(); i < n; i++) {
            if (mWindows.get(i).view == view) {
                return i;
            }
        }
        return -1;
    }

    private Record recordOf(ViewRoot root) {
        for (int i = 0, n = mWindows.size(); i < n; i++) {
            if (mWindows.get(i).root == root) {
                return mWindows.get(i);
            }
        }
        return null;
    }

    private Record parentOf(WindowManager.LayoutParams wparams, Window parentWindow) {
        if (wparams.token != null) {
            for (int i = mWindows.size() - 1; i >= 0; i--) {
                Record r = mWindows.get(i);
                if (r.root.getWindowToken() == wparams.token) {
                    return r;
                }
            }
        }
        if (parentWindow != null) {
            final View decor = parentWindow.peekDecorView();
            final int i = decor != null ? indexOf(decor) : -1;
            return i >= 0 ? mWindows.get(i) : null;
        }
        for (int i = mWindows.size() - 1; i >= 0; i--) {
            if (mWindows.get(i).isActivity()) {
                return mWindows.get(i);
            }
        }
        return null;
    }

    /** Gives the windows waiting for {@code activity}'s window their parent, above it. */
    private void adoptPending(Record activity) {
        for (Object o : mWindows.toArray()) {
            Record r = (Record) o;
            if (r.pendingParent != null && r.pendingParent.peekDecorView() == activity.view) {
                r.pendingParent = null;
                r.parent = activity;
                mWindows.remove(r);
                mWindows.add(r);
                r.root.setWindowParams(r.params, activity.root);
                r.surface.setParent(activity.root);
            }
        }
    }

    /** The compositor closed a sub-window's surface: Back for a dialog, else an outside touch. */
    private void closeRequested(Record r, int kind) {
        if (kind == SubWindow.DIALOG) {
            final long now = SystemClock.uptimeMillis();
            r.root.dispatchKey(new KeyEvent(now, now, KeyEvent.ACTION_DOWN,
                    KeyEvent.KEYCODE_BACK, 0));
            r.root.dispatchKey(new KeyEvent(now, now, KeyEvent.ACTION_UP,
                    KeyEvent.KEYCODE_BACK, 0));
        } else {
            sendOutside(r);
        }
    }

    // ---------------------------------------------------------------------------------------
    // Focus and input policy

    /**
     * Gives window focus to the topmost focusable window while any window has the
     * compositor's keyboard focus. Returns false when no window is registered (the caller
     * applies its own focus).
     */
    public boolean updateWindowFocus() {
        if (mWindows.isEmpty()) {
            return false;
        }
        Record focused = null;
        for (int i = mWindows.size() - 1; i >= 0 && focused == null; i--) {
            if (mWindows.get(i).root.isSurfaceFocused()) {
                focused = mWindows.get(i);
            }
        }
        final Record target = focused != null ? focusTarget(focused) : null;
        if (target != mFocused) {
            mFocused = target;
            if (target != null && Log.DIAGNOSTICS) {
                Log.d(TAG, "window focus: " + target.view.getClass().getName() + " (type "
                        + target.params.type + ", flags 0x"
                        + Integer.toHexString(target.params.flags) + ")");
            }
        }
        for (Object o : mWindows.toArray()) {
            Record r = (Record) o;
            r.root.applyWindowFocus(r == target);
        }
        return true;
    }

    /**
     * The window that gets focus and keys while {@code received}'s desktop window has the
     * compositor's keyboard focus: its topmost focusable window, else (an overlay without
     * one) the task's.
     */
    private Record focusTarget(Record received) {
        final Record group = received.overlay();
        final Record top = topFocusable(group);
        return top != null || group == null ? top : topFocusable(null);
    }

    /**
     * A press went to Activity window {@code root} among Activity windows side by side
     * (Activity Embedding): it takes window focus and the keys.
     */
    public void activityTouched(ViewRoot root) {
        final Record r = recordOf(root);
        if (r != null && r.isActivity() && r != mTouchedActivity) {
            mTouchedActivity = r;
            updateWindowFocus();
        }
    }

    /**
     * The topmost focusable window of desktop window {@code group} (null: the task's), on the
     * last pressed Activity window first.
     */
    private Record topFocusable(Record group) {
        final Record touched = group == null ? mTouchedActivity : null;
        if (touched != null && touched.focusable()) {
            for (int i = mWindows.size() - 1; i >= 0; i--) {
                Record r = mWindows.get(i);
                if (r.focusable() && r.overlay() == null && r.activity() == touched) {
                    return r;
                }
            }
        }
        for (int i = mWindows.size() - 1; i >= 0; i--) {
            Record r = mWindows.get(i);
            if (r.focusable() && r.overlay() == group) {
                return r;
            }
        }
        return null;
    }

    /**
     * The topmost window that takes touches (not a toast, not {@code FLAG_NOT_TOUCHABLE}, shown,
     * not being removed); null when there is none.
     */
    public ViewRoot topTouchable() {
        for (int i = mWindows.size() - 1; i >= 0; i--) {
            Record r = mWindows.get(i);
            if (r.params.type != WindowManager.LayoutParams.TYPE_TOAST && r.touchable()) {
                return r.root;
            }
        }
        return null;
    }

    /** Where a key the compositor delivered to {@code received} goes. */
    public ViewRoot keyTarget(ViewRoot received) {
        final Record r = recordOf(received);
        final Record top = r != null ? focusTarget(r) : null;
        return top != null ? top.root : received;
    }

    /**
     * A press on {@code target}: windows above it in its desktop window that watch outside
     * touches get {@code ACTION_OUTSIDE}, and so does the first touch-modal window above it
     * there, which consumes the press (returns true).
     */
    public boolean dispatchOutsideTouch(ViewRoot target) {
        final Record t0 = recordOf(target);
        final int t = mWindows.indexOf(t0);
        if (t < 0) {
            return false;
        }
        final Record group = t0.overlay();
        final Object[] above = mWindows.subList(t + 1, mWindows.size()).toArray();
        for (int i = above.length - 1; i >= 0; i--) {
            final Record r = (Record) above[i];
            if (!mWindows.contains(r) || r.overlay() != group) {
                continue;
            }
            final boolean modal = r.touchModal();
            if (modal || (r.params.flags
                    & WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH) != 0) {
                sendOutside(r);
            }
            if (modal) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a touch-modal window of its desktop window is above {@code target} (scrolls
     * there go nowhere).
     */
    public boolean isTouchBlocked(ViewRoot target) {
        final Record r = recordOf(target);
        final int t = mWindows.indexOf(r);
        for (int i = mWindows.size() - 1; t >= 0 && i > t; i--) {
            final Record above = mWindows.get(i);
            if (above.touchModal() && above.overlay() == r.overlay()) {
                return true;
            }
        }
        return false;
    }

    /**
     * For the touch trace (detailed logs): the windows above {@code target} in its desktop
     * window that a press there passed through (not touchable: {@code FLAG_NOT_TOUCHABLE}, or
     * hidden) or that take it as {@code ACTION_OUTSIDE} (touch-modal), as
     * {@code "; above it: ..."}; empty when there are none.
     */
    public String describeAbove(ViewRoot target) {
        final Record r = recordOf(target);
        final int t = mWindows.indexOf(r);
        if (t < 0) {
            return "; not a window the window manager knows";
        }
        final StringBuilder b = new StringBuilder();
        for (int i = t + 1; i < mWindows.size(); i++) {
            final Record a = mWindows.get(i);
            if (a.overlay() != r.overlay()) {
                continue;
            }
            final String what = (a.params.flags
                    & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0
                    ? "FLAG_NOT_TOUCHABLE, passed through"
                    : !a.shown() ? "hidden, passed through"
                    : a.touchModal() ? "touch-modal, takes presses outside it" : null;
            if (what != null) {
                b.append(b.length() == 0 ? "; above it: " : ", ").append("type ")
                        .append(a.params.type).append(" \"").append(a.params.getTitle())
                        .append("\" (").append(what).append(')');
            }
        }
        return b.toString();
    }

    private static void sendOutside(Record r) {
        final long now = SystemClock.uptimeMillis();
        final MotionEvent ev = MotionEvent.obtain(now, now, MotionEvent.ACTION_OUTSIDE, 0, 0, 0);
        try {
            r.root.dispatchTouch(ev);
        } finally {
            ev.recycle();
        }
    }
}
