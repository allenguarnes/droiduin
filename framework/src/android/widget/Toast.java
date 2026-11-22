package android.widget;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.WindowManager;

import droiduin.view.PrivateRes;

import java.util.ArrayList;

/**
 * A short message shown above the app for a moment ({@code LENGTH_SHORT} 2 s,
 * {@code LENGTH_LONG} 3.5 s, as Android's notification manager times them). Text toasts use
 * framework-res {@code transient_notification}; the toast is a {@code TYPE_TOAST} window,
 * which the window manager shows as a native popup without grab or input near the bottom of
 * the Activity window. Toasts queue: one shows at a time, in {@link #show} order.
 */
public class Toast {
    public static final int LENGTH_LONG = 1;
    public static final int LENGTH_SHORT = 0;

    private static final long SHORT_DURATION_MS = 2000;
    private static final long LONG_DURATION_MS = 3500;

    /** Shown or waiting toasts; the first one is on screen. */
    private static final ArrayList<Toast> sQueue = new ArrayList<>();

    private final Context mContext;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final ArrayList<Callback> mCallbacks = new ArrayList<>();
    private final WindowManager.LayoutParams mParams = new WindowManager.LayoutParams();
    private View mView;
    private TextView mTextView;
    private int mDuration;
    private boolean mShowing;
    private WindowManager mWindowManager;

    private final Runnable mHide = new Runnable() {
        @Override
        public void run() {
            hide();
        }
    };

    public Toast(android.content.Context context) {
        mContext = context;
        final Resources res = context.getResources();
        mParams.height = WindowManager.LayoutParams.WRAP_CONTENT;
        mParams.width = WindowManager.LayoutParams.WRAP_CONTENT;
        mParams.format = PixelFormat.TRANSLUCENT;
        mParams.type = WindowManager.LayoutParams.TYPE_TOAST;
        mParams.setTitle("Toast");
        mParams.flags = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        final int gravity = PrivateRes.id(res, "integer", "config_toastDefaultGravity");
        mParams.gravity = gravity != 0 ? res.getInteger(gravity)
                : Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        final int y = PrivateRes.id(res, "dimen", "toast_y_offset");
        mParams.y = y != 0 ? res.getDimensionPixelSize(y) : 0;
    }

    public static android.widget.Toast makeText(android.content.Context context, CharSequence text, int duration) {
        final Toast toast = new Toast(context);
        final View view = LayoutInflater.from(context).inflate(
                PrivateRes.id(context.getResources(), "layout", "transient_notification"), null);
        toast.mView = view;
        toast.mTextView = view.findViewById(android.R.id.message);
        toast.mTextView.setText(text);
        toast.mDuration = duration;
        return toast;
    }

    public static android.widget.Toast makeText(android.content.Context context, int resId, int duration) throws android.content.res.Resources.NotFoundException {
        return makeText(context, context.getResources().getText(resId), duration);
    }

    public void show() {
        if (mView == null) {
            throw new RuntimeException("setView must have been called");
        }
        if (sQueue.contains(this)) {
            return;
        }
        sQueue.add(this);
        if (sQueue.size() == 1) {
            display();
        }
    }

    public void cancel() {
        if (mShowing) {
            mHandler.removeCallbacks(mHide);
            hide();
        } else {
            sQueue.remove(this);
        }
    }

    private void display() {
        mWindowManager = (WindowManager) mContext.getSystemService(Context.WINDOW_SERVICE);
        if (mWindowManager == null) {
            mWindowManager = new android.view.WindowManagerImpl(mContext);
        }
        if (mView.getParent() != null) {
            mWindowManager.removeViewImmediate(mView);
        }
        mWindowManager.addView(mView, mParams);
        mShowing = true;
        for (Callback cb : new ArrayList<>(mCallbacks)) {
            cb.onToastShown();
        }
        mHandler.postDelayed(mHide, mDuration == LENGTH_LONG ? LONG_DURATION_MS
                : SHORT_DURATION_MS);
    }

    private void hide() {
        if (mShowing) {
            mShowing = false;
            if (mView.getParent() != null) {
                mWindowManager.removeViewImmediate(mView);
            }
            for (Callback cb : new ArrayList<>(mCallbacks)) {
                cb.onToastHidden();
            }
        }
        sQueue.remove(this);
        if (!sQueue.isEmpty()) {
            sQueue.get(0).display();
        }
    }

    public void addCallback(android.widget.Toast.Callback callback) {
        if (callback == null) {
            throw new NullPointerException("callback");
        }
        mCallbacks.add(callback);
    }

    public void removeCallback(android.widget.Toast.Callback callback) {
        mCallbacks.remove(callback);
    }

    public int getDuration() {
        return mDuration;
    }

    public void setDuration(int duration) {
        mDuration = duration;
    }

    public int getGravity() {
        return mParams.gravity;
    }

    public void setGravity(int gravity, int xOffset, int yOffset) {
        mParams.gravity = gravity;
        mParams.x = xOffset;
        mParams.y = yOffset;
    }

    public float getHorizontalMargin() {
        return mParams.horizontalMargin;
    }

    public float getVerticalMargin() {
        return mParams.verticalMargin;
    }

    public void setMargin(float horizontalMargin, float verticalMargin) {
        mParams.horizontalMargin = horizontalMargin;
        mParams.verticalMargin = verticalMargin;
    }

    public int getXOffset() {
        return mParams.x;
    }

    public int getYOffset() {
        return mParams.y;
    }

    @Deprecated public android.view.View getView() {
        return mTextView != null ? null : mView;
    }

    @Deprecated public void setView(android.view.View view) {
        mView = view;
        mTextView = null;
    }

    public void setText(int resId) {
        setText(mContext.getText(resId));
    }

    public void setText(CharSequence s) {
        if (mTextView == null) {
            throw new RuntimeException("This Toast was not created with Toast.makeText()");
        }
        mTextView.setText(s);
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
