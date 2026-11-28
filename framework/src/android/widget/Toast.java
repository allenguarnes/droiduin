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
// Derived from AOSP frameworks/base/core/java/android/widget/Toast.java and
// services/core/java/com/android/server/notification/NotificationManagerService.java @ android-15.0.0_r36

package android.widget;

import android.content.Context;
import android.content.res.Resources;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;

import droiduin.view.PrivateRes;

import java.util.ArrayList;

/**
 * A short message shown above the app for a moment.
 *
 * <p>Who draws it follows AOSP: for apps targeting API 30 and up, a text toast
 * ({@link #makeText} without {@link #setView}) is drawn as SystemUI draws it
 * ({@link SystemUIToast}: rounded, with the app's icon, its own placement and animations;
 * the app's gravity and margins are ignored). Custom views, and text toasts of apps
 * targeting API 29 or lower (framework-res {@code transient_notification}, in the app's
 * theme), are drawn by the app at its gravity, offsets and margins ({@link ToastPresenter}).
 *
 * <p>Queueing and timing are {@code NotificationManagerService}'s: one toast shows at a
 * time, in {@link #show} order; at most 5 wait per app (more are dropped); a toast shows
 * for {@code LENGTH_SHORT} 2 s or {@code LENGTH_LONG} 3.5 s, plus 333 ms for a text toast's
 * in animation and 250 ms after a text toast's out animation. Showing a toast that is
 * already queued only updates its duration. Background rate limits and blocked
 * background custom toasts don't apply: an app with windows counts as in the foreground.
 */
public class Toast {
    private static final String TAG = "Toast";

    public static final int LENGTH_LONG = 1;
    public static final int LENGTH_SHORT = 0;

    // NotificationManagerService
    private static final int MAX_PACKAGE_TOASTS = 5;
    private static final int LONG_DELAY = 3500;
    private static final int SHORT_DELAY = 2000;
    /** The out animation of the text toast before ({@code ToastDefaultAnimation}). */
    private static final int TEXT_OUT_DELAY = 250;
    /** The in animation of a text toast ({@code ToastDefaultAnimation}). */
    private static final int TEXT_IN_DELAY = 333;

    /**
     * NotificationManagerService's queue, on the main thread: the first one is the current
     * toast, shown if {@link #sCurrentShown}.
     */
    private static final ArrayList<Toast> sQueue = new ArrayList<>();
    private static boolean sCurrentShown;
    private static Handler sMain;

    private final Context mContext;
    private final Handler mHandler;
    private final ArrayList<Callback> mCallbacks = new ArrayList<>();
    private View mNextView;
    private CharSequence mText;
    private int mDuration;
    // TN's placement of app-drawn toasts
    private int mGravity;
    private int mX;
    private int mY;
    private float mHorizontalMargin;
    private float mVerticalMargin;

    // The queued record (NMS ToastRecord): what show() enqueued.
    private CharSequence mRecordText;
    private View mRecordView;
    private int mRecordDuration;
    /** The app-drawn toast's presenter while it is shown (TN's {@code mPresenter}). */
    private ToastPresenter mPresenter;

    private final Runnable mDurationReached = new Runnable() {
        @Override
        public void run() {
            final int index = sQueue.indexOf(Toast.this);
            if (index >= 0) {
                cancelLocked(index);
            }
        }
    };

    public Toast(android.content.Context context) {
        mContext = context;
        final Looper looper = Looper.myLooper();
        mHandler = new Handler(looper != null ? looper : Looper.getMainLooper());
        final Resources res = context.getResources();
        mY = res.getDimensionPixelSize(PrivateRes.id(res, "dimen", "toast_y_offset"));
        mGravity = res.getInteger(PrivateRes.id(res, "integer", "config_toastDefaultGravity"));
    }

    /** AOSP {@code CHANGE_TEXT_TOASTS_IN_THE_SYSTEM}: enabled after API 29. */
    private boolean textToastsInSystem() {
        return mContext.getApplicationInfo().targetSdkVersion > Build.VERSION_CODES.Q;
    }

    private boolean isSystemRenderedTextToast() {
        return textToastsInSystem() && mNextView == null;
    }

    public static android.widget.Toast makeText(android.content.Context context, CharSequence text, int duration) {
        final Toast result = new Toast(context);
        if (result.textToastsInSystem()) {
            result.mText = text;
        } else {
            result.mNextView = ToastPresenter.getTextToastView(context, text);
        }
        result.mDuration = duration;
        return result;
    }

    public static android.widget.Toast makeText(android.content.Context context, int resId, int duration) throws android.content.res.Resources.NotFoundException {
        return makeText(context, context.getResources().getText(resId), duration);
    }

    public void show() {
        if (textToastsInSystem()) {
            if (mNextView == null && mText == null) {
                throw new IllegalStateException("You must either set a text or a view");
            }
        } else if (mNextView == null) {
            throw new RuntimeException("setView must have been called");
        }
        final CharSequence text = mNextView == null ? mText : null;
        final View view = mNextView;
        final int duration = mDuration;
        onMain(new Runnable() {
            @Override
            public void run() {
                enqueue(text, view, duration);
            }
        });
    }

    /** NMS {@code enqueueToast}/{@code enqueueTextToast}. */
    private void enqueue(CharSequence text, View view, int duration) {
        int index = sQueue.indexOf(this);
        if (index >= 0) {
            // Already queued: updated in place, not moved to the end of the queue.
            mRecordDuration = duration;
            if (view != null) {
                mRecordView = view;
            }
        } else {
            if (sQueue.size() >= MAX_PACKAGE_TOASTS) {
                Log.e(TAG, "Package has already queued " + sQueue.size()
                        + " toasts. Not showing more. Package=" + mContext.getPackageName());
                return;
            }
            mRecordText = text;
            mRecordView = view;
            mRecordDuration = duration;
            sQueue.add(this);
            index = sQueue.size() - 1;
        }
        if (index == 0) {
            showNextLocked(false);
        }
    }

    public void cancel() {
        onMain(new Runnable() {
            @Override
            public void run() {
                final int index = sQueue.indexOf(Toast.this);
                if (index >= 0) {
                    cancelLocked(index);
                }
            }
        });
    }

    private static void onMain(Runnable r) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            r.run();
        } else {
            main().post(r);
        }
    }

    private static Handler main() {
        if (sMain == null) {
            sMain = new Handler(Looper.getMainLooper());
        }
        return sMain;
    }

    /** NMS {@code showNextToastLocked}. */
    private static void showNextLocked(boolean lastToastWasText) {
        if (sCurrentShown || sQueue.isEmpty()) {
            return;
        }
        final Toast record = sQueue.get(0);
        record.showRecord();
        sCurrentShown = true;
        int delay = record.mRecordDuration == LENGTH_LONG ? LONG_DELAY : SHORT_DELAY;
        if (lastToastWasText) {
            delay += TEXT_OUT_DELAY;
        }
        if (record.isTextRecord()) {
            delay += TEXT_IN_DELAY;
        }
        main().removeCallbacks(record.mDurationReached);
        main().postDelayed(record.mDurationReached, delay);
    }

    /** NMS {@code cancelToastLocked}. */
    private static void cancelLocked(int index) {
        final Toast record = sQueue.get(index);
        main().removeCallbacks(record.mDurationReached);
        record.hideRecord();
        if (index == 0) {
            sCurrentShown = false;
        }
        sQueue.remove(index);
        if (!sQueue.isEmpty()) {
            showNextLocked(record.isTextRecord());
        }
    }

    private boolean isTextRecord() {
        return mRecordView == null;
    }

    /** ToastRecord {@code show}: SystemUI's text toast, or TN shows the app's view. */
    private void showRecord() {
        if (isTextRecord()) {
            SystemUIToast.show(this, mContext, mRecordText);
            return;
        }
        if (mPresenter != null) {
            mPresenter.hide(null);
        }
        mPresenter = new ToastPresenter(mContext);
        mPresenter.show(mRecordView, mGravity, mX, mY, mHorizontalMargin, mVerticalMargin,
                shownCallback());
    }

    /** ToastRecord {@code hide}. */
    private void hideRecord() {
        if (isTextRecord()) {
            SystemUIToast.hide(this);
        } else if (mPresenter != null) {
            mPresenter.hide(hiddenCallback());
            mPresenter = null;
        }
    }

    /** Posts {@link Callback#onToastShown} to this toast's looper (AOSP CallbackBinder). */
    Runnable shownCallback() {
        return new Runnable() {
            @Override
            public void run() {
                mHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        for (Callback cb : callbacks()) {
                            cb.onToastShown();
                        }
                    }
                });
            }
        };
    }

    /** Posts {@link Callback#onToastHidden} to this toast's looper (AOSP CallbackBinder). */
    Runnable hiddenCallback() {
        return new Runnable() {
            @Override
            public void run() {
                mHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        for (Callback cb : callbacks()) {
                            cb.onToastHidden();
                        }
                    }
                });
            }
        };
    }

    private ArrayList<Callback> callbacks() {
        synchronized (mCallbacks) {
            return new ArrayList<>(mCallbacks);
        }
    }

    public void addCallback(android.widget.Toast.Callback callback) {
        if (callback == null) {
            throw new NullPointerException("Callback can't be null");
        }
        synchronized (mCallbacks) {
            mCallbacks.add(callback);
        }
    }

    public void removeCallback(android.widget.Toast.Callback callback) {
        synchronized (mCallbacks) {
            mCallbacks.remove(callback);
        }
    }

    public int getDuration() {
        return mDuration;
    }

    public void setDuration(int duration) {
        mDuration = duration;
    }

    public int getGravity() {
        if (isSystemRenderedTextToast()) {
            Log.e(TAG, "getGravity() shouldn't be called on text toasts, the result may not reflect"
                    + " actual values.");
        }
        return mGravity;
    }

    public void setGravity(int gravity, int xOffset, int yOffset) {
        if (isSystemRenderedTextToast()) {
            Log.e(TAG, "setGravity() shouldn't be called on text toasts, the values won't be used");
        }
        mGravity = gravity;
        mX = xOffset;
        mY = yOffset;
    }

    public float getHorizontalMargin() {
        if (isSystemRenderedTextToast()) {
            Log.e(TAG, "getHorizontalMargin() shouldn't be called on text toasts, the result may "
                    + "not reflect actual values.");
        }
        return mHorizontalMargin;
    }

    public float getVerticalMargin() {
        if (isSystemRenderedTextToast()) {
            Log.e(TAG, "getVerticalMargin() shouldn't be called on text toasts, the result may not"
                    + " reflect actual values.");
        }
        return mVerticalMargin;
    }

    public void setMargin(float horizontalMargin, float verticalMargin) {
        if (isSystemRenderedTextToast()) {
            Log.e(TAG, "setMargin() shouldn't be called on text toasts, the values won't be used");
        }
        mHorizontalMargin = horizontalMargin;
        mVerticalMargin = verticalMargin;
    }

    public int getXOffset() {
        if (isSystemRenderedTextToast()) {
            Log.e(TAG, "getXOffset() shouldn't be called on text toasts, the result may not reflect"
                    + " actual values.");
        }
        return mX;
    }

    public int getYOffset() {
        if (isSystemRenderedTextToast()) {
            Log.e(TAG, "getYOffset() shouldn't be called on text toasts, the result may not reflect"
                    + " actual values.");
        }
        return mY;
    }

    /** The custom view; null for a text toast of an app targeting API 30 or later. */
    @Deprecated public android.view.View getView() {
        return mNextView;
    }

    @Deprecated public void setView(android.view.View view) {
        mNextView = view;
    }

    public void setText(int resId) {
        setText(mContext.getText(resId));
    }

    public void setText(CharSequence s) {
        if (textToastsInSystem()) {
            if (mNextView != null) {
                throw new IllegalStateException(
                        "Text provided for custom toast, remove previous setView() calls if you "
                                + "want a text toast instead.");
            }
            mText = s;
        } else {
            if (mNextView == null) {
                throw new RuntimeException("This Toast was not created with Toast.makeText()");
            }
            final TextView tv = mNextView.findViewById(android.R.id.message);
            if (tv == null) {
                throw new RuntimeException("This Toast was not created with Toast.makeText()");
            }
            tv.setText(s);
        }
    }

    public abstract static class Callback {
        public Callback() {
        }
        public void onToastHidden() {
        }
        public void onToastShown() {
        }
    }
}
