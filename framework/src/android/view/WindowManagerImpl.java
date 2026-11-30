package android.view;

import android.content.Context;

/**
 * A context's {@link WindowManager} (AOSP {@code WindowManagerImpl}): it forwards to the app's
 * {@link WindowManagerGlobal}, naming the {@link Window} it belongs to (an Activity's or a
 * dialog's), whose window becomes the parent of the windows added here.
 */
@droiduin.Internal
public final class WindowManagerImpl implements WindowManager {
    private final WindowManagerGlobal mGlobal = WindowManagerGlobal.getInstance();
    private final Context mContext;
    private final Window mParentWindow;

    public WindowManagerImpl(Context context) {
        this(context, null);
    }

    private WindowManagerImpl(Context context, Window parentWindow) {
        mContext = context;
        mParentWindow = parentWindow;
    }

    /** The window manager of {@code parentWindow}, a window of this context. */
    public WindowManagerImpl createLocalWindowManager(Window parentWindow) {
        return new WindowManagerImpl(mContext, parentWindow);
    }

    @Override
    public void addView(View view, ViewGroup.LayoutParams params) {
        mGlobal.addView(view, params, mParentWindow);
    }

    @Override
    public void updateViewLayout(View view, ViewGroup.LayoutParams params) {
        mGlobal.updateViewLayout(view, params);
    }

    @Override
    public void removeView(View view) {
        mGlobal.removeView(view, false);
    }

    @Override
    public void removeViewImmediate(View view) {
        mGlobal.removeView(view, true);
    }

    /**
     * The window's bounds with no insets: an embedded Activity's place in the task window
     * (Activity Embedding, {@code droiduin.app.TaskLayout}), else the window's size.
     */
    @Override
    public WindowMetrics getCurrentWindowMetrics() {
        final android.graphics.Rect embedded = droiduin.app.TaskLayout.embeddedBoundsOf(mContext);
        if (embedded == null) {
            return WindowManager.super.getCurrentWindowMetrics();
        }
        return new WindowMetrics(embedded, new WindowInsets.Builder().build(),
                mContext.getResources().getDisplayMetrics().density);
    }

    /**
     * The context's display, as AOSP's {@code mContext.getDisplayNoVerify()}: through its base
     * context, not an Activity's {@code getResources} override (whose metrics the app may
     * keep from before a resize).
     */
    @Override
    @Deprecated
    public Display getDefaultDisplay() {
        return mContext.getDisplay();
    }
}
