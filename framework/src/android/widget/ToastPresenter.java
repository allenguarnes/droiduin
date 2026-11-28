/*
 * Copyright (C) 2020 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/widget/ToastPresenter.java @ android-15.0.0_r36

package android.widget;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.PixelFormat;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.WindowManager;

import droiduin.view.PrivateRes;

/**
 * Shows one toast view in a {@code TYPE_TOAST} window (AOSP {@code ToastPresenter}): the
 * window attributes every toast gets, placed by gravity, offsets and margins, and the
 * shown/hidden callbacks. Used for the toasts the app draws ({@link Toast}'s custom views,
 * and text toasts of apps targeting API 29 or lower) and for the text toasts SystemUI draws
 * ({@link SystemUIToast}). The window manager shows a toast window as a native popup without
 * grab or input over the Activity window.
 */
final class ToastPresenter {
    private static final String TAG = "ToastPresenter";
    private static final String WINDOW_TITLE = "Toast";

    /** The default text toast view for message {@code text} (framework-res layout). */
    static View getTextToastView(Context context, CharSequence text) {
        final View view = LayoutInflater.from(context).inflate(
                PrivateRes.id(context.getResources(), "layout", "transient_notification"), null);
        final TextView textView = view.findViewById(android.R.id.message);
        textView.setText(text);
        return view;
    }

    private final Context mContext;
    private final Resources mResources;
    private final WindowManager.LayoutParams mParams;
    private View mView;

    ToastPresenter(Context context) {
        mContext = context;
        mResources = context.getResources();
        mParams = createLayoutParams();
    }

    /** Whether a toast is shown. */
    boolean isShowing() {
        return mView != null;
    }

    private static WindowManager.LayoutParams createLayoutParams() {
        final WindowManager.LayoutParams params = new WindowManager.LayoutParams();
        params.height = WindowManager.LayoutParams.WRAP_CONTENT;
        params.width = WindowManager.LayoutParams.WRAP_CONTENT;
        params.format = PixelFormat.TRANSLUCENT;
        params.type = WindowManager.LayoutParams.TYPE_TOAST;
        params.setTitle(WINDOW_TITLE);
        params.flags = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        return params;
    }

    private void adjustLayoutParams(int gravity, int xOffset, int yOffset,
            float horizontalMargin, float verticalMargin) {
        final int absGravity = Gravity.getAbsoluteGravity(gravity,
                mResources.getConfiguration().getLayoutDirection());
        mParams.gravity = absGravity;
        if ((absGravity & Gravity.HORIZONTAL_GRAVITY_MASK) == Gravity.FILL_HORIZONTAL) {
            mParams.horizontalWeight = 1.0f;
        }
        if ((absGravity & Gravity.VERTICAL_GRAVITY_MASK) == Gravity.FILL_VERTICAL) {
            mParams.verticalWeight = 1.0f;
        }
        mParams.x = xOffset;
        mParams.y = yOffset;
        mParams.horizontalMargin = horizontalMargin;
        mParams.verticalMargin = verticalMargin;
        mParams.packageName = mContext.getPackageName();
    }

    /** Shows {@code view} at the place given, then calls {@code shown} (may be null). */
    void show(View view, int gravity, int xOffset, int yOffset, float horizontalMargin,
            float verticalMargin, Runnable shown) {
        if (mView != null) {
            throw new IllegalStateException("Only one toast at a time is allowed, call hide() first.");
        }
        mView = view;
        adjustLayoutParams(gravity, xOffset, yOffset, horizontalMargin, verticalMargin);
        final WindowManager windowManager = windowManager();
        if (mView.getParent() != null) {
            windowManager.removeView(mView);
        }
        try {
            windowManager.addView(mView, mParams);
        } catch (WindowManager.BadTokenException e) {
            // As AOSP: the window token went away (the app's last window closed).
            Log.w(TAG, "Error while attempting to show toast from " + mContext.getPackageName(), e);
            return;
        }
        if (shown != null) {
            shown.run();
        }
    }

    /** Hides the toast shown, then calls {@code hidden} (may be null). */
    void hide(Runnable hidden) {
        if (mView == null) {
            throw new IllegalStateException("No toast to hide.");
        }
        if (mView.getParent() != null) {
            windowManager().removeViewImmediate(mView);
        }
        if (hidden != null) {
            hidden.run();
        }
        mView = null;
    }

    private WindowManager windowManager() {
        WindowManager wm = (WindowManager) mContext.getSystemService(Context.WINDOW_SERVICE);
        return wm != null ? wm : new android.view.WindowManagerImpl(mContext);
    }
}
