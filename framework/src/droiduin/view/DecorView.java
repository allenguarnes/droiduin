/*
 * Copyright (C) 2015 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
// Derived from AOSP frameworks/base/core/java/com/android/internal/policy/DecorView.java @ android-15.0.0_r36
// (onMeasure, onLayout and the floating insets of onApplyWindowInsets)

package droiduin.view;

import android.content.Context;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Window;
import android.view.WindowManager;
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
 * appearance, fullscreen/hide-navigation as hidden types), as AOSP's ViewRootImpl does.
 * Measuring and layout are AOSP's: a window measured {@code AT_MOST} (wrapped: dialogs)
 * takes the theme's fixed width and height for the orientation
 * ({@code windowFixedWidthMinor} etc.) and is at least its minimum width
 * ({@code windowMinWidthMinor}/{@code Major}), floating or not; a wrapped window not laid out
 * in screen keeps clear of the system window insets (always zero here, as desktop windows
 * have no system bars and the desktop's input method never covers them).
 */
public final class DecorView extends FrameLayout {
    private final PhoneWindow mWindow;
    /** System window insets a wrapped window keeps clear of (AOSP {@code mFloatingInsets}). */
    private final android.graphics.Rect mFloatingInsets = new android.graphics.Rect();
    private boolean mApplyFloatingVerticalInsets;
    private boolean mApplyFloatingHorizontalInsets;

    DecorView(Context context, PhoneWindow window) {
        super(context);
        mWindow = window;
    }

    /** The window's {@code WindowManager.LayoutParams} flags. */
    int windowFlags() {
        return mWindow.getAttributes().flags;
    }

    /** The window's {@code WindowManager.LayoutParams}. */
    WindowManager.LayoutParams windowAttributes() {
        return mWindow.getAttributes();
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
        final android.content.res.Resources res = getContext().getResources();
        final android.util.DisplayMetrics metrics = res.getDisplayMetrics();
        final boolean isPortrait = getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_PORTRAIT;

        final int widthMode = MeasureSpec.getMode(widthMeasureSpec);
        final int heightMode = MeasureSpec.getMode(heightMeasureSpec);

        boolean fixedWidth = false;
        mApplyFloatingHorizontalInsets = false;
        if (widthMode == MeasureSpec.AT_MOST) {
            final TypedValue tvw = isPortrait ? mWindow.mFixedWidthMinor
                    : mWindow.mFixedWidthMajor;
            if (tvw != null && tvw.type != TypedValue.TYPE_NULL) {
                final int w;
                if (tvw.type == TypedValue.TYPE_DIMENSION) {
                    w = (int) tvw.getDimension(metrics);
                } else if (tvw.type == TypedValue.TYPE_FRACTION) {
                    w = (int) tvw.getFraction(metrics.widthPixels, metrics.widthPixels);
                } else {
                    w = 0;
                }
                final int widthSize = MeasureSpec.getSize(widthMeasureSpec);
                if (w > 0) {
                    widthMeasureSpec = MeasureSpec.makeMeasureSpec(
                            Math.min(w, widthSize), MeasureSpec.EXACTLY);
                    fixedWidth = true;
                } else {
                    widthMeasureSpec = MeasureSpec.makeMeasureSpec(
                            widthSize - mFloatingInsets.left - mFloatingInsets.right,
                            MeasureSpec.AT_MOST);
                    mApplyFloatingHorizontalInsets = true;
                }
            }
        }

        mApplyFloatingVerticalInsets = false;
        if (heightMode == MeasureSpec.AT_MOST) {
            final TypedValue tvh = isPortrait ? mWindow.mFixedHeightMajor
                    : mWindow.mFixedHeightMinor;
            if (tvh != null && tvh.type != TypedValue.TYPE_NULL) {
                final int h;
                if (tvh.type == TypedValue.TYPE_DIMENSION) {
                    h = (int) tvh.getDimension(metrics);
                } else if (tvh.type == TypedValue.TYPE_FRACTION) {
                    h = (int) tvh.getFraction(metrics.heightPixels, metrics.heightPixels);
                } else {
                    h = 0;
                }
                final int heightSize = MeasureSpec.getSize(heightMeasureSpec);
                if (h > 0) {
                    heightMeasureSpec = MeasureSpec.makeMeasureSpec(
                            Math.min(h, heightSize), MeasureSpec.EXACTLY);
                } else if ((mWindow.getAttributes().flags
                        & WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN) == 0) {
                    heightMeasureSpec = MeasureSpec.makeMeasureSpec(
                            heightSize - mFloatingInsets.top - mFloatingInsets.bottom,
                            MeasureSpec.AT_MOST);
                    mApplyFloatingVerticalInsets = true;
                }
            }
        }

        super.onMeasure(widthMeasureSpec, heightMeasureSpec);

        int width = getMeasuredWidth();
        boolean measure = false;

        widthMeasureSpec = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY);

        if (!fixedWidth && widthMode == MeasureSpec.AT_MOST) {
            final TypedValue tv = isPortrait ? mWindow.mMinWidthMinor : mWindow.mMinWidthMajor;
            final float availableWidth = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP,
                    res.getConfiguration().screenWidthDp, metrics);
            if (tv.type != TypedValue.TYPE_NULL) {
                final int min;
                if (tv.type == TypedValue.TYPE_DIMENSION) {
                    min = (int) tv.getDimension(metrics);
                } else if (tv.type == TypedValue.TYPE_FRACTION) {
                    min = (int) tv.getFraction(availableWidth, availableWidth);
                } else {
                    min = 0;
                }

                if (width < min) {
                    widthMeasureSpec = MeasureSpec.makeMeasureSpec(min, MeasureSpec.EXACTLY);
                    measure = true;
                }
            }
        }

        // TODO: Support height?

        if (measure) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        }
    }

    /**
     * AOSP; its {@code updateElevation} only changes freeform windows' shadows, and the
     * legacy navigation bar background isn't drawn here.
     */
    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (mApplyFloatingVerticalInsets) {
            offsetTopAndBottom(mFloatingInsets.top);
        }
        if (mApplyFloatingHorizontalInsets) {
            offsetLeftAndRight(mFloatingInsets.left);
        }
    }

    /** AOSP's floating insets: a wrapped window keeps clear of the system window insets. */
    @Override
    public WindowInsets onApplyWindowInsets(WindowInsets insets) {
        final WindowManager.LayoutParams attrs = mWindow.getAttributes();
        mFloatingInsets.setEmpty();
        if ((attrs.flags & WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN) == 0) {
            // For dialog windows we want to make sure they don't go over the status bar or nav bar.
            // We consume the system insets and we will reuse them later during the measure phase.
            // We allow the app to ignore this and handle insets itself by using
            // FLAG_LAYOUT_IN_SCREEN.
            if (attrs.height == WindowManager.LayoutParams.WRAP_CONTENT) {
                mFloatingInsets.top = insets.getSystemWindowInsetTop();
                mFloatingInsets.bottom = insets.getSystemWindowInsetBottom();
                insets = insets.inset(0, insets.getSystemWindowInsetTop(),
                        0, insets.getSystemWindowInsetBottom());
            }
            if (mWindow.getAttributes().width == WindowManager.LayoutParams.WRAP_CONTENT) {
                mFloatingInsets.left = insets.getSystemWindowInsetTop();
                mFloatingInsets.right = insets.getSystemWindowInsetBottom();
                insets = insets.inset(insets.getSystemWindowInsetLeft(), 0,
                        insets.getSystemWindowInsetRight(), 0);
            }
        }
        return super.onApplyWindowInsets(insets);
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
