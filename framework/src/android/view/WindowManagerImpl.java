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
        mGlobal.addView(view, params, mParentWindow, mContext);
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

    @Override
    @Deprecated
    public Display getDefaultDisplay() {
        return Display.forWindow(mContext.getResources().getDisplayMetrics());
    }
}
