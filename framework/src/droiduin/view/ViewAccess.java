package droiduin.view;

import android.view.View;
import android.view.ViewParent;
import android.view.ViewTreeObserver;

/**
 * Package-private entry points of {@code android.view.View} for {@link ViewRoot}, which
 * lives outside {@code android.view}. {@code View} installs the implementation from its
 * static initializer (the pattern of {@code droiduin.app.AppAccess}), so these stay out of
 * the public API apps compile against.
 */
public abstract class ViewAccess {
    private static ViewAccess sInstance;

    protected ViewAccess() {}

    /** Installs the implementation; only the first call (from View) is accepted. */
    public static synchronized void install(ViewAccess access) {
        if (sInstance != null) {
            throw new IllegalStateException("ViewAccess already installed");
        }
        sInstance = access;
    }

    static ViewAccess get() {
        try {
            Class.forName("android.view.View", true, ViewAccess.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            throw new LinkageError("framework.jar has no android.view.View", e);
        }
        synchronized (ViewAccess.class) {
            return sInstance;
        }
    }

    /** Makes {@code parent} the parent of the root {@code view} (AOSP {@code assignParent}). */
    public abstract void assignParent(View view, ViewParent parent);

    /** Attaches the tree under {@code root} to a window. */
    public abstract void dispatchAttachedToWindow(View root, AttachInfo info);

    /** Detaches the tree under {@code root} from its window. */
    public abstract void dispatchDetachedFromWindow(View root);

    /**
     * Tells the tree under {@code root} whether it can be seen now that its window was hidden
     * or shown (AOSP {@code dispatchVisibilityAggregated}, {@code onVisibilityAggregated}).
     */
    public abstract void dispatchVisibilityAggregated(View root, boolean visible);

    /** A new window observer (its constructor is package-private, as in AOSP). */
    public abstract ViewTreeObserver newTreeObserver();

    /** The observer's package-private dispatchers that {@link ViewRoot} fires. */
    public abstract void dispatchOnWindowAttachedChange(ViewTreeObserver observer,
            boolean attached);

    public abstract void dispatchOnWindowFocusChange(ViewTreeObserver observer, boolean hasFocus);

    public abstract void dispatchOnWindowVisibilityChange(ViewTreeObserver observer,
            int visibility);

    public abstract void dispatchOnTouchModeChanged(ViewTreeObserver observer,
            boolean inTouchMode);

    public abstract void dispatchOnScrollChanged(ViewTreeObserver observer);

    /** Clears {@code view}'s pending layout request ({@code PFLAG_FORCE_LAYOUT}). */
    public abstract void clearLayoutRequest(View view);

    /**
     * Draws the window's {@code root} view into the window's canvas as hwui's root node does
     * (AOSP {@code ThreadedRenderer.updateRootDisplayList}): its render node, brought up to
     * date, in a reorder section, so its elevation casts a shadow and its outline clips it.
     */
    public abstract void drawRoot(View root, android.graphics.Canvas canvas);

    /** The frame commit callbacks registered since the last frame, or null; the list is cleared. */
    public abstract java.util.ArrayList<Runnable> captureFrameCommitCallbacks(
            ViewTreeObserver observer);
}
