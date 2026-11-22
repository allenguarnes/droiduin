package droiduin.view;

import android.content.Context;
import android.view.Display;
import android.view.View;
import android.view.ViewGroup;

/**
 * The {@code window} system service of a context: its display (the window's live metrics).
 * Adding views as separate windows (popups, overlays) is not implemented.
 */
public final class WindowManagerImpl implements android.view.WindowManager {
    private final Context mContext;

    public WindowManagerImpl(Context context) {
        mContext = context;
    }

    @Override
    @Deprecated
    public Display getDefaultDisplay() {
        return Display.forWindow(mContext.getResources().getDisplayMetrics());
    }

    @Override
    public void addView(View view, ViewGroup.LayoutParams params) {
        throw new droiduin.NotImplemented("android.view.ViewManager#addView(android.view.View,android.view.ViewGroup.LayoutParams)");
    }

    @Override
    public void updateViewLayout(View view, ViewGroup.LayoutParams params) {
        throw new droiduin.NotImplemented("android.view.ViewManager#updateViewLayout(android.view.View,android.view.ViewGroup.LayoutParams)");
    }

    @Override
    public void removeView(View view) {
        throw new droiduin.NotImplemented("android.view.ViewManager#removeView(android.view.View)");
    }

    @Override
    public void removeViewImmediate(View view) {
        throw new droiduin.NotImplemented("android.view.WindowManager#removeViewImmediate(android.view.View)");
    }
}
