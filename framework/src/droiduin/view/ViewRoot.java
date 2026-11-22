package droiduin.view;

import android.content.res.Resources;
import android.graphics.Canvas;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import java.util.ArrayList;
import java.util.HashSet;

/**
 * The top of a window's view hierarchy (AOSP {@code ViewRootImpl}): the parent of the
 * window's root view, it schedules traversals on the {@link Frames} clock and runs
 * measure (EXACTLY the window size), layout and draw. Frames are drawn into the canvas of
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
 * <p>With the system property {@code droiduin.dump_views=1}, the hierarchy (class, id,
 * window bounds) is logged after the first layout.
 */
public final class ViewRoot implements ViewParent {
    private static final String TAG = "ViewRoot";
    private static final boolean DUMP_VIEWS = "1".equals(System.getProperty("droiduin.dump_views"));
    private static boolean sLoggedNoSink;
    private static final HashSet<String> sLoggedUnsupported = new HashSet<>();

    private final View mView;
    private final AttachInfo mAttachInfo;
    private final Frames mFrames;
    private final Runnable mTraversalRunnable = new Runnable() {
        @Override
        public void run() {
            mTraversalScheduled = false;
            performTraversals();
        }
    };
    private FrameSink mSink;
    private int mWidth;
    private int mHeight;
    private boolean mAdded;
    private boolean mFirst = true;
    private boolean mTraversalScheduled;
    private boolean mLayoutRequested;
    private boolean mDirty;
    private boolean mInLayout;
    private boolean mWindowFocusReported;
    /** An unhandled Escape press went on as Back; its release does too. */
    private boolean mBackFallback;
    private ArrayList<View> mLayoutRequesters;

    /** A root for {@code view}, sized {@code width} x {@code height} px until told otherwise. */
    public ViewRoot(View view, int width, int height) {
        mView = view;
        mWidth = width;
        mHeight = height;
        mAttachInfo = new AttachInfo(this, new Handler(Looper.myLooper()), view);
        mFrames = Frames.current();
    }

    /** Adds the view to the window: it becomes this root's child and the first frame is scheduled. */
    public void attach() {
        ViewAccess.get().assignParent(mView, this);
        mAdded = true;
        requestLayout();
    }

    /** Removes the view from the window, detaching the tree. */
    public void die() {
        if (!mAdded) {
            return;
        }
        mFrames.remove(Frames.CALLBACK_TRAVERSAL, mTraversalRunnable, null);
        mTraversalScheduled = false;
        if (!mFirst) {
            ViewAccess.get().dispatchOnWindowAttachedChange(mAttachInfo.treeObserver, false);
            ViewAccess.get().dispatchDetachedFromWindow(mView);
        }
        ViewAccess.get().assignParent(mView, null);
        mAdded = false;
    }

    public View getView() {
        return mView;
    }

    public int getWidth() {
        return mWidth;
    }

    public int getHeight() {
        return mHeight;
    }

    /** The window's size in px, from the compositor's configure event. */
    public void setWindowSize(int width, int height) {
        if (width != mWidth || height != mHeight) {
            mWidth = width;
            mHeight = height;
            mView.forceLayout();
            requestLayout();
        }
    }

    /** Where frames are drawn; null skips drawing. */
    public void setFrameSink(FrameSink sink) {
        mSink = sink;
        invalidate();
    }

    /** Window focus, from the compositor (activation). */
    public void setWindowFocus(boolean hasFocus) {
        mWindowFocusReported = true;
        windowFocusChanged(hasFocus);
    }

    private void windowFocusChanged(boolean hasFocus) {
        if (!mAdded || mFirst || mAttachInfo.hasWindowFocus == hasFocus) {
            return;
        }
        mAttachInfo.hasWindowFocus = hasFocus;
        if (hasFocus) {
            mAttachInfo.keyDispatchState.reset();
        }
        mView.dispatchWindowFocusChanged(hasFocus);
        ViewAccess.get().dispatchOnWindowFocusChange(mAttachInfo.treeObserver, hasFocus);
    }

    // ---------------------------------------------------------------------------------------
    // Traversals

    /** Whether a layout pass is running (views requesting layout now get a second pass). */
    public boolean isInLayout() {
        return mInLayout;
    }

    /** Records a view that requested layout during the layout pass. */
    public void requestLayoutDuringLayout(View view) {
        if (mLayoutRequesters == null) {
            mLayoutRequesters = new ArrayList<>();
        }
        if (!mLayoutRequesters.contains(view)) {
            mLayoutRequesters.add(view);
        }
    }

    /** Schedules a redraw of the whole window. */
    public void invalidate() {
        mDirty = true;
        scheduleTraversals();
    }

    private void scheduleTraversals() {
        if (!mTraversalScheduled && mAdded) {
            mTraversalScheduled = true;
            mFrames.post(Frames.CALLBACK_TRAVERSAL, mTraversalRunnable, null, 0);
        }
    }

    private void performTraversals() {
        final boolean first = mFirst;
        if (first) {
            ViewAccess.get().dispatchAttachedToWindow(mView, mAttachInfo);
            ViewAccess.get().dispatchOnWindowAttachedChange(mAttachInfo.treeObserver, true);
            mLayoutRequested = true;
        }
        if (mLayoutRequested) {
            mLayoutRequested = false;
            final long start = System.nanoTime();
            mView.measure(View.MeasureSpec.makeMeasureSpec(mWidth, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(mHeight, View.MeasureSpec.EXACTLY));
            mInLayout = true;
            try {
                mView.layout(0, 0, mView.getMeasuredWidth(), mView.getMeasuredHeight());
            } finally {
                mInLayout = false;
            }
            final long end = System.nanoTime();
            if (mLayoutRequesters != null && !mLayoutRequesters.isEmpty()) {
                // Their requests stopped at ancestors that were mid-layout; request again
                // now so they reach this root and get the next pass.
                Object[] views = mLayoutRequesters.toArray();
                mLayoutRequesters.clear();
                for (Object v : views) {
                    ((View) v).requestLayout();
                }
            }
            mDirty = true;
            if (first && DUMP_VIEWS) {
                Log.d(TAG, "first measure+layout " + mWidth + "x" + mHeight + " in "
                        + (end - start) / 1000 + " us");
                dump(mView, 0, new int[2], mView.getResources());
            }
            mAttachInfo.treeObserver.dispatchOnGlobalLayout();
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
            if (!mWindowFocusReported) {
                // No compositor focus yet: take focus after the first frame, like a newly
                // mapped window.
                mAttachInfo.handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!mWindowFocusReported) {
                            windowFocusChanged(true);
                        }
                    }
                });
            }
        }
    }

    private void draw() {
        mDirty = false;
        if (mAttachInfo.viewScrollChanged) {
            mAttachInfo.viewScrollChanged = false;
            ViewAccess.get().dispatchOnScrollChanged(mAttachInfo.treeObserver);
        }
        mAttachInfo.treeObserver.dispatchOnDraw();
        final FrameSink sink = mSink;
        if (sink == null) {
            if (!sLoggedNoSink) {
                sLoggedNoSink = true;
                Log.i(TAG, "No frame sink; skipping draw");
            }
            return;
        }
        mAttachInfo.drawingTime = SystemClock.uptimeMillis();
        final Canvas canvas = sink.begin(mWidth, mHeight);
        try {
            mView.draw(canvas);
        } finally {
            sink.end(canvas);
        }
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

    /** Delivers a touch or pointer event to the window (Activity, then the tree). */
    public boolean dispatchTouch(MotionEvent event) {
        if (!mAdded || mFirst) {
            return false;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            ensureTouchMode(true);
        }
        return mView.dispatchTouchEvent(event);
    }

    /**
     * Delivers a generic motion event to the window: hover and scroll go to the view under
     * the pointer, other sources to the focused view.
     */
    public boolean dispatchGenericMotion(MotionEvent event) {
        if (!mAdded || mFirst) {
            return false;
        }
        return mView.dispatchGenericMotionEvent(event);
    }

    /**
     * Delivers a key event to the window (AOSP's post-IME stages): navigation keys leave
     * touch mode, then the event goes to the Activity and the focused view, and unhandled
     * arrows and tab move focus. An unhandled Escape is delivered again as Back with
     * {@code FLAG_FALLBACK} (the {@code ESCAPE -> fallback BACK} of Android's key character
     * map), so apps can use Escape and it still closes the ones that don't.
     */
    /** AOSP ViewPostImeInputStage: an unhandled Ctrl chord is tried as a key shortcut. */
    private boolean dispatchShortcut(KeyEvent event) {
        return event.getAction() == KeyEvent.ACTION_DOWN && event.isCtrlPressed()
                && event.getRepeatCount() == 0 && !KeyEvent.isModifierKey(event.getKeyCode())
                && mView.dispatchKeyShortcutEvent(event);
    }

    public boolean dispatchKey(KeyEvent event) {
        if (!mAdded || mFirst) {
            return false;
        }
        if (checkForLeavingTouchModeAndConsume(event)) {
            return true;
        }
        final boolean handled = mView.dispatchKeyEvent(event) || dispatchShortcut(event)
                || performFocusNavigation(event);
        if (event.getKeyCode() == KeyEvent.KEYCODE_ESCAPE) {
            return fallbackToBack(event, handled);
        }
        return handled;
    }

    private boolean fallbackToBack(KeyEvent event, boolean handled) {
        final int action = event.getAction();
        if (action == KeyEvent.ACTION_DOWN) {
            if (event.getRepeatCount() == 0) {
                mBackFallback = !handled && event.hasNoModifiers();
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
                KeyEvent.KEYCODE_BACK, event.getRepeatCount(), event.getMetaState(),
                event.getDeviceId(), event.getScanCode(),
                event.getFlags() | KeyEvent.FLAG_FALLBACK, event.getSource());
        return mView.dispatchKeyEvent(back) || handled;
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

    /** Enters or leaves touch mode; returns true if leaving it moved focus. */
    private boolean ensureTouchMode(boolean inTouchMode) {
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
        mLayoutRequested = true;
        scheduleTraversals();
    }

    @Override
    public boolean isLayoutRequested() {
        return mLayoutRequested;
    }

    @Override
    public ViewParent getParent() {
        return null;
    }

    /**
     * The next focusable view in tree order: forward, down and right go to the next one
     * (tab wraps around), backward, up and left to the previous one. AOSP's FocusFinder
     * searches geometrically for arrow keys; this is the Phase 1 approximation.
     */
    @Override
    public View focusSearch(View focused, int direction) {
        ArrayList<View> focusables = new ArrayList<>();
        mView.addFocusables(focusables, direction, View.FOCUSABLES_ALL);
        final int count = focusables.size();
        if (count == 0) {
            return null;
        }
        final boolean forward = direction == View.FOCUS_FORWARD || direction == View.FOCUS_DOWN
                || direction == View.FOCUS_RIGHT;
        final int index = focused == null ? -1 : focusables.indexOf(focused);
        if (index < 0) {
            return forward ? focusables.get(0) : focusables.get(count - 1);
        }
        final int next = index + (forward ? 1 : -1);
        if (next >= 0 && next < count) {
            return focusables.get(next);
        }
        if (direction == View.FOCUS_FORWARD || direction == View.FOCUS_BACKWARD) {
            return focusables.get((next + count) % count);
        }
        return null;
    }

    @Override
    public void requestChildFocus(View child, View focused) {
        scheduleTraversals();
    }

    @Override
    public void clearChildFocus(View child) {
        scheduleTraversals();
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
    }

    @Override
    public boolean requestChildRectangleOnScreen(View child, android.graphics.Rect rectangle, boolean immediate) {
        return false;
    }

    @Override
    public void requestDisallowInterceptTouchEvent(boolean disallowIntercept) {
    }

    @Override
    public void requestFitSystemWindows() {
    }

    @Override
    public boolean requestSendAccessibilityEvent(View child, android.view.accessibility.AccessibilityEvent event) {
        return false;
    }

    @Override
    public void requestTransparentRegion(View child) {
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
