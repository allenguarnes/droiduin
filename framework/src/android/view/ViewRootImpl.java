package android.view;

import java.util.ArrayList;

/**
 * The hidden AOSP class ({@code @hide}) at the top of every window's view hierarchy: the
 * parent of the window's root view (an Activity window's decor view). Apps walk a view's
 * parents and stop at {@code parent instanceof ViewRootImpl}, else cast the parent to
 * {@link View} (Instagram), so every Droiduin window root is one: {@code droiduin.view.ViewRoot}
 * extends this and does the work. Holds what AOSP has here and apps read: {@link #mView} and
 * {@link #getView()}. Not public API.
 *
 * <p>It is the window's {@link AttachedSurfaceControl} ({@link View#getRootSurfaceControl}):
 * layers reparented to its {@link #getSurfaceControl} (the window's own surface) are composed
 * in the window, those with a negative z below its content, the others above it
 * ({@link SurfaceLayers}).
 */
@droiduin.Internal
public abstract class ViewRootImpl implements ViewParent, AttachedSurfaceControl {
    /** AOSP {@code mView}: the window's root view, whose parent this is. */
    protected final View mView;
    /**
     * AOSP: the window's accessibility query handler, made when a service first asks; none
     * does here, so it stays null. Native libraries look the field up (TikTok's).
     */
    AccessibilityInteractionController mAccessibilityInteractionController;

    /** The window's root layer, made on first use; under {@code SurfaceLayers.LOCK}. */
    private SurfaceLayers.Layer mLayer;
    private SurfaceControl mSurfaceControl;
    /** Transactions to apply with the next frame drawn ({@link #applyTransactionOnDraw}). */
    private final ArrayList<SurfaceControl.Transaction> mDrawTransactions = new ArrayList<>();

    protected ViewRootImpl(View view) {
        mView = view;
    }

    /** AOSP {@code getView}: the window's root view. */
    public View getView() {
        return mView;
    }

    /** Schedules a redraw of the whole window. */
    public abstract void invalidate();

    /**
     * AOSP {@code getInsetsController}: the window's insets controller. Every window has one;
     * an Activity or Dialog window's is its {@link Window#getInsetsController}.
     */
    public abstract WindowInsetsController getInsetsController();

    /** The window's root layer, made on first use. */
    final SurfaceLayers.Layer surfaceLayer() {
        synchronized (SurfaceLayers.LOCK) {
            if (mLayer == null) {
                mLayer = SurfaceLayers.forWindow(this);
            }
            return mLayer;
        }
    }

    /** The window's root layer, null if nothing made it yet. */
    final SurfaceLayers.Layer surfaceLayerIfAny() {
        synchronized (SurfaceLayers.LOCK) {
            return mLayer;
        }
    }

    /** AOSP {@code getSurfaceControl}: the window's root layer. */
    public SurfaceControl getSurfaceControl() {
        synchronized (SurfaceLayers.LOCK) {
            if (mSurfaceControl == null) {
                mSurfaceControl = new SurfaceControl(surfaceLayer());
            }
            return mSurfaceControl;
        }
    }

    @Override
    public SurfaceControl.Transaction buildReparentTransaction(SurfaceControl child) {
        return new SurfaceControl.Transaction().reparent(child, getSurfaceControl());
    }

    @Override
    public boolean applyTransactionOnDraw(SurfaceControl.Transaction t) {
        synchronized (mDrawTransactions) {
            mDrawTransactions.add(t);
        }
        invalidate();
        return true;
    }

    /** Applies the transactions waiting for this frame; called as the frame is drawn. */
    protected final void applyDrawTransactions() {
        SurfaceControl.Transaction[] ts;
        synchronized (mDrawTransactions) {
            if (mDrawTransactions.isEmpty()) {
                return;
            }
            ts = mDrawTransactions.toArray(new SurfaceControl.Transaction[0]);
            mDrawTransactions.clear();
        }
        for (SurfaceControl.Transaction t : ts) {
            t.apply();
        }
    }

    /**
     * Composes the window's layers for the frame being drawn (its size or a SurfaceView may
     * have moved them). Main thread.
     */
    protected final void composeSurfaceLayers() {
        SurfaceLayers.composeInTraversal(this);
    }

    /** The window is gone: its layers are unmapped, the tree under it offscreen. Main thread. */
    protected final void releaseSurfaceLayers() {
        SurfaceLayers.Layer layer = surfaceLayerIfAny();
        if (layer != null) {
            SurfaceLayers.windowRemoved(layer);
        }
        synchronized (mDrawTransactions) {
            mDrawTransactions.clear();
        }
    }

    @Override
    public int getBufferTransformHint() {
        return Surface.ROTATION_0;
    }

    /** No jank data is collected here: the listener is registered and never called. */
    @Override
    public SurfaceControl.OnJankDataListenerRegistration registerOnJankDataListener(
            java.util.concurrent.Executor executor, SurfaceControl.OnJankDataListener listener) {
        return new SurfaceControl.OnJankDataListenerRegistration();
    }
}
