package droiduin.view;

import android.content.Context;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.FrameLayout;

/**
 * The root view of an Activity window (AOSP {@code DecorView}). Touch, generic motion and
 * key events go first to the window callback (the Activity), which hands them back to the
 * tree through {@link PhoneWindow}'s {@code superDispatch*} methods. Attach and focus changes are reported to the
 * callback too, and context menus of views in it open through the window. There is no
 * system bar area. Legacy
 * system UI visibility flags are mirrored into the window's insets controller (light bars as
 * appearance, fullscreen/hide-navigation as hidden types), as AOSP's ViewRootImpl does. A
 * window measured {@code AT_MOST} (a wrapped width: dialogs) is at least the theme's minimum
 * width for the display's orientation (AOSP {@code DecorView.onMeasure}), floating or not.
 */
public final class DecorView extends FrameLayout {
    private final PhoneWindow mWindow;

    DecorView(Context context, PhoneWindow window) {
        super(context);
        mWindow = window;
    }

    /** The window's {@code WindowManager.LayoutParams} flags. */
    int windowFlags() {
        return mWindow.getAttributes().flags;
    }

    /** The window's {@code WindowManager.LayoutParams} format. */
    int windowFormat() {
        return mWindow.getAttributes().format;
    }

    /** {@link PhoneWindow#backing}: this window's color where nothing is beneath it, or 0. */
    int backing() {
        return mWindow.backing();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.AT_MOST) {
            return;
        }
        final android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        final boolean portrait = metrics.widthPixels < metrics.heightPixels;
        final android.util.TypedValue tv = portrait ? mWindow.mMinWidthMinor
                : mWindow.mMinWidthMajor;
        final int min;
        if (tv.type == android.util.TypedValue.TYPE_DIMENSION) {
            min = (int) tv.getDimension(metrics);
        } else if (tv.type == android.util.TypedValue.TYPE_FRACTION) {
            min = (int) tv.getFraction(metrics.widthPixels, metrics.widthPixels);
        } else {
            return;
        }
        if (getMeasuredWidth() < min) {
            // Not capped by the spec (AOSP): a window first measured at the preferred dialog
            // width (ViewRoot) still grows to the theme's minimum.
            super.onMeasure(MeasureSpec.makeMeasureSpec(min, MeasureSpec.EXACTLY),
                    heightMeasureSpec);
        }
    }

    @Override
    @Deprecated
    public void setSystemUiVisibility(int visibility) {
        super.setSystemUiVisibility(visibility);
        final PhoneWindow.InsetsController c = mWindow.mInsetsController;
        int appearance = 0;
        if ((visibility & SYSTEM_UI_FLAG_LIGHT_STATUS_BAR) != 0) {
            appearance |= WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS;
        }
        if ((visibility & SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR) != 0) {
            appearance |= WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        }
        c.setLegacyLightBars(appearance);
        int hidden = 0;
        if ((visibility & SYSTEM_UI_FLAG_FULLSCREEN) != 0) {
            hidden |= WindowInsets.Type.statusBars();
        }
        if ((visibility & SYSTEM_UI_FLAG_HIDE_NAVIGATION) != 0) {
            hidden |= WindowInsets.Type.navigationBars();
        }
        c.mHiddenTypes = (c.mHiddenTypes & ~WindowInsets.Type.systemBars()) | hidden;
    }

    /** AOSP: the window opens a context menu for any view in it, as a popup. */
    @Override
    public boolean showContextMenuForChild(android.view.View originalView) {
        return mWindow.showContextMenu(originalView, Float.NaN, Float.NaN);
    }

    @Override
    public boolean showContextMenuForChild(android.view.View originalView, float x, float y) {
        return mWindow.showContextMenu(originalView, x, y);
    }

    @Override
    public WindowInsetsController getWindowInsetsController() {
        return mWindow.mInsetsController;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        final Window.Callback cb = mWindow.getCallback();
        return cb != null ? cb.dispatchTouchEvent(ev) : super.dispatchTouchEvent(ev);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        final Window.Callback cb = mWindow.getCallback();
        return cb != null ? cb.dispatchKeyEvent(event) : super.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent ev) {
        final Window.Callback cb = mWindow.getCallback();
        return cb != null ? cb.dispatchGenericMotionEvent(ev) : super.dispatchGenericMotionEvent(ev);
    }

    boolean superDispatchGenericMotionEvent(MotionEvent event) {
        return super.dispatchGenericMotionEvent(event);
    }

    boolean superDispatchTouchEvent(MotionEvent event) {
        return super.dispatchTouchEvent(event);
    }

    boolean superDispatchKeyEvent(KeyEvent event) {
        return super.dispatchKeyEvent(event);
    }

    /**
     * AOSP DecorView: the callback (the Activity, or AppCompat's wrapper with its toolbar menu)
     * first, then the options menu's shortcuts.
     */
    @Override
    public boolean dispatchKeyShortcutEvent(KeyEvent event) {
        final Window.Callback cb = mWindow.getCallback();
        if (cb != null ? cb.dispatchKeyShortcutEvent(event)
                : super.dispatchKeyShortcutEvent(event)) {
            return true;
        }
        return mWindow.performPanelShortcut(Window.FEATURE_OPTIONS_PANEL, event.getKeyCode(),
                event, android.view.Menu.FLAG_PERFORM_NO_CLOSE);
    }

    boolean superDispatchKeyShortcutEvent(KeyEvent event) {
        return super.dispatchKeyShortcutEvent(event);
    }

    @Override
    public android.view.ActionMode startActionMode(android.view.ActionMode.Callback callback) {
        return startActionModeForChild(this, callback, android.view.ActionMode.TYPE_PRIMARY);
    }

    @Override
    public android.view.ActionMode startActionMode(android.view.ActionMode.Callback callback,
            int type) {
        return startActionModeForChild(this, callback, type);
    }

    @Override
    public android.view.ActionMode startActionModeForChild(android.view.View originalView,
            android.view.ActionMode.Callback callback) {
        return startActionModeForChild(originalView, callback,
                android.view.ActionMode.TYPE_PRIMARY);
    }

    /**
     * Action modes start through the window callback (AOSP DecorView), whose
     * {@code onWindowStartingActionMode} may start one: AppCompat's callback starts its own in
     * its toolbar. The framework's own (the action bar's context bar, the floating toolbar) are
     * not implemented, so without the callback's none starts: null, which callers handle.
     */
    @Override
    public android.view.ActionMode startActionModeForChild(android.view.View originalView,
            android.view.ActionMode.Callback callback, int type) {
        final Window.Callback cb = mWindow.getCallback();
        if (cb == null) {
            return null;
        }
        android.view.ActionMode mode;
        try {
            mode = cb.onWindowStartingActionMode(callback, type);
        } catch (AbstractMethodError e) {
            // A callback written before API 23 has only the one-argument method.
            mode = type == android.view.ActionMode.TYPE_PRIMARY
                    ? cb.onWindowStartingActionMode(callback) : null;
        }
        if (mode != null) {
            try {
                cb.onActionModeStarted(mode);
            } catch (AbstractMethodError e) {
                // Pre-API 11 callback.
            }
        }
        return mode;
    }

    @Override
    public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        final Window.Callback cb = mWindow.getCallback();
        if (cb != null) {
            cb.onWindowFocusChanged(hasWindowFocus);
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        final Window.Callback cb = mWindow.getCallback();
        if (cb != null) {
            cb.onAttachedToWindow();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        final Window.Callback cb = mWindow.getCallback();
        if (cb != null) {
            cb.onDetachedFromWindow();
        }
    }
}
