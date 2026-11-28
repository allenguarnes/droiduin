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
// Derived from AOSP frameworks/base/packages/SystemUI/src/com/android/systemui/toast/SystemUIToast.java,
// ToastUI.java and ToastDefaultAnimation.kt @ android-15.0.0_r36

package android.widget;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.util.Log;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;

import droiduin.view.PrivateRes;

/**
 * A text toast as SystemUI draws it for apps targeting API 30 and up (AOSP
 * {@code SystemUIToast}, with {@code ToastUI}'s one-at-a-time presentation and
 * {@code ToastDefaultAnimation}'s in and out animators). The view is SystemUI's
 * {@code text_toast} layout, which framework-res carries as
 * {@code transient_notification_with_icon} (same views and attributes; ids
 * {@code android:id/icon} and {@code android:id/message}), inflated in SystemUI's theme
 * ({@code Theme.DeviceDefault.SystemUI}, light or night): a rounded {@code toast_frame} pill in
 * {@code colorSurface} with the app's icon and up to two lines of text. Apps targeting API 30
 * get no icon and no line limit, as SystemUI gives them. It is placed by
 * {@code config_toastDefaultGravity} and {@code toast_y_offset}, never by the app's gravity.
 *
 * <p>Without a SystemUI process, the window is the app's own toast window (see
 * {@link ToastPresenter}), on the main thread.
 */
final class SystemUIToast {
    private static final String TAG = "SystemUIToast";

    /** The toast on screen (ToastUI's {@code mToast}/{@code mPresenter}), or null. */
    private static SystemUIToast sCurrent;
    /** The out animation running, while the last toast animates out. */
    private static OutListener sOutListener;

    private final Toast mOwner;
    private final ToastPresenter mPresenter;
    private final View mView;
    private final Animator mIn;
    private final Animator mOut;
    private final int mGravity;
    private final int mY;

    private SystemUIToast(Toast owner, Context context, CharSequence text) {
        mOwner = owner;
        mPresenter = new ToastPresenter(context);
        final Context display = themed(context);
        mView = inflate(display, context, text);
        mIn = toastIn(mView);
        mOut = toastOut(mView);
        final Resources res = display.getResources();
        mY = res.getDimensionPixelSize(PrivateRes.id(res, "dimen", "toast_y_offset"));
        mGravity = res.getInteger(PrivateRes.id(res, "integer", "config_toastDefaultGravity"));
    }

    /** SystemUI's theme over the app's configuration (its night mode and density). */
    private static Context themed(Context context) {
        final Context app = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        final int theme = PrivateRes.id(app.getResources(), "style",
                "Theme.DeviceDefault.SystemUI");
        return new ContextThemeWrapper(app, theme);
    }

    private static View inflate(Context display, Context app, CharSequence text) {
        final View toastView = LayoutInflater.from(display).inflate(PrivateRes.id(
                display.getResources(), "layout", "transient_notification_with_icon"), null);
        final TextView textView = toastView.findViewById(android.R.id.message);
        final ImageView iconView = toastView.findViewById(android.R.id.icon);
        textView.setText(text);

        final ApplicationInfo appInfo = app.getApplicationInfo();
        if (appInfo != null && appInfo.targetSdkVersion < Build.VERSION_CODES.S) {
            // no two-line limit
            textView.setMaxLines(Integer.MAX_VALUE);
            // no app icon
            iconView.setVisibility(View.GONE);
        } else {
            final Drawable icon = appIcon(app, appInfo);
            if (icon == null) {
                iconView.setVisibility(View.GONE);
            } else {
                iconView.setImageDrawable(icon);
                if (appInfo != null && appInfo.labelRes != 0) {
                    try {
                        iconView.setContentDescription(
                                app.getResources().getString(appInfo.labelRes));
                    } catch (Resources.NotFoundException e) {
                        Log.d(TAG, "Cannot find application resources for icon label.");
                    }
                }
            }
        }
        return toastView;
    }

    /**
     * The app's icon (SystemUI's {@code getBadgedIcon}; no work profiles or instant apps,
     * so never badged).
     */
    private static Drawable appIcon(Context app, ApplicationInfo appInfo) {
        if (appInfo == null) {
            return null;
        }
        final PackageManager pm = app.getPackageManager();
        return pm != null ? pm.getApplicationIcon(appInfo) : null;
    }

    // ToastDefaultAnimation: the sum of the in and out durations stays within the toast
    // window's animation buffer; the queue's delays account for both.

    private static Animator toastIn(View view) {
        final View icon = view.findViewById(android.R.id.icon);
        final View text = view.findViewById(android.R.id.message);
        final LinearInterpolator linearInterp = new LinearInterpolator();
        final PathInterpolator scaleInterp = new PathInterpolator(0f, 0f, 0f, 1f);
        final ObjectAnimator sX = ObjectAnimator.ofFloat(view, "scaleX", 0.9f, 1f);
        sX.setInterpolator(scaleInterp);
        sX.setDuration(333);
        final ObjectAnimator sY = ObjectAnimator.ofFloat(view, "scaleY", 0.9f, 1f);
        sY.setInterpolator(scaleInterp);
        sY.setDuration(333);
        final ObjectAnimator vA = ObjectAnimator.ofFloat(view, "alpha", 0f, 1f);
        vA.setInterpolator(linearInterp);
        vA.setDuration(66);
        text.setAlpha(0f); // Set now otherwise won't apply until start delay
        final ObjectAnimator tA = ObjectAnimator.ofFloat(text, "alpha", 0f, 1f);
        tA.setInterpolator(linearInterp);
        tA.setDuration(283);
        tA.setStartDelay(50);
        icon.setAlpha(0f); // Set now otherwise won't apply until start delay
        final ObjectAnimator iA = ObjectAnimator.ofFloat(icon, "alpha", 0f, 1f);
        iA.setInterpolator(linearInterp);
        iA.setDuration(283);
        iA.setStartDelay(50);
        final AnimatorSet set = new AnimatorSet();
        set.playTogether(sX, sY, vA, tA, iA);
        return set;
    }

    private static Animator toastOut(View view) {
        final View icon = view.findViewById(android.R.id.icon);
        final View text = view.findViewById(android.R.id.message);
        final LinearInterpolator linearInterp = new LinearInterpolator();
        final PathInterpolator scaleInterp = new PathInterpolator(0.3f, 0f, 1f, 1f);
        final ObjectAnimator viewScaleX = ObjectAnimator.ofFloat(view, "scaleX", 1f, 0.9f);
        viewScaleX.setInterpolator(scaleInterp);
        viewScaleX.setDuration(250);
        final ObjectAnimator viewScaleY = ObjectAnimator.ofFloat(view, "scaleY", 1f, 0.9f);
        viewScaleY.setInterpolator(scaleInterp);
        viewScaleY.setDuration(250);
        final ObjectAnimator viewElevation = ObjectAnimator.ofFloat(view, "elevation",
                view.getElevation(), 0f);
        viewElevation.setInterpolator(linearInterp);
        viewElevation.setDuration(40);
        viewElevation.setStartDelay(150);
        final ObjectAnimator viewAlpha = ObjectAnimator.ofFloat(view, "alpha", 1f, 0f);
        viewAlpha.setInterpolator(linearInterp);
        viewAlpha.setDuration(100);
        viewAlpha.setStartDelay(150);
        final ObjectAnimator textAlpha = ObjectAnimator.ofFloat(text, "alpha", 1f, 0f);
        textAlpha.setInterpolator(linearInterp);
        textAlpha.setDuration(166);
        final ObjectAnimator iconAlpha = ObjectAnimator.ofFloat(icon, "alpha", 1f, 0f);
        iconAlpha.setInterpolator(linearInterp);
        iconAlpha.setDuration(166);
        final AnimatorSet set = new AnimatorSet();
        set.playTogether(viewScaleX, viewScaleY, viewElevation, viewAlpha, textAlpha, iconAlpha);
        return set;
    }

    /**
     * ToastUI {@code showToast}: shows {@code owner}'s text toast once the toast on screen
     * (if any) has animated out.
     */
    static void show(final Toast owner, final Context context, final CharSequence text) {
        final Runnable showToast = new Runnable() {
            @Override
            public void run() {
                final SystemUIToast toast = new SystemUIToast(owner, context, text);
                sCurrent = toast;
                toast.mIn.start();
                toast.mPresenter.show(toast.mView, toast.mGravity, 0, toast.mY, 0, 0,
                        owner.shownCallback());
            }
        };
        if (sOutListener != null) {
            // if we're currently animating out a toast, show new toast after prev toast is hidden
            sOutListener.mShowNext = showToast;
        } else if (sCurrent != null) {
            // if there's a toast already showing that we haven't tried hiding yet, hide it and
            // then show the next toast after its hidden animation is done
            hideCurrent(showToast);
        } else {
            showToast.run();
        }
    }

    /** ToastUI {@code hideToast}: animates {@code owner}'s toast out, if it is on screen. */
    static void hide(Toast owner) {
        if (sCurrent == null || sCurrent.mOwner != owner) {
            Log.w(TAG, "Attempt to hide non-current toast");
            return;
        }
        hideCurrent(null);
    }

    private static void hideCurrent(Runnable next) {
        final SystemUIToast toast = sCurrent;
        sCurrent = null;
        sOutListener = new OutListener(toast, next);
        toast.mOut.addListener(sOutListener);
        toast.mOut.start();
    }

    /** ToastUI's {@code ToastOutAnimatorListener}. */
    private static final class OutListener extends AnimatorListenerAdapter {
        private final SystemUIToast mToast;
        Runnable mShowNext;

        OutListener(SystemUIToast toast, Runnable showNext) {
            mToast = toast;
            mShowNext = showNext;
        }

        @Override
        public void onAnimationEnd(Animator animation) {
            if (mToast.mPresenter.isShowing()) {
                mToast.mPresenter.hide(mToast.mOwner.hiddenCallback());
            }
            animation.removeListener(this);
            sOutListener = null;
            if (mShowNext != null) {
                final Runnable next = mShowNext;
                mShowNext = null;
                next.run();
            }
        }
    }
}
