package droiduin.view;

import android.view.KeyEvent;
import android.window.BackEvent;
import android.window.OnBackAnimationCallback;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import java.util.ArrayList;

/**
 * A window's {@link OnBackInvokedDispatcher} (AOSP {@code WindowOnBackInvokedDispatcher}).
 * The top callback is the last registered of the highest priority; observers
 * ({@link #PRIORITY_SYSTEM_NAVIGATION_OBSERVER}) never are. An Activity of an app that opted in
 * registers its default below every app callback ({@link #registerSystemOnBackInvokedCallback}),
 * so Back in its window always goes to a callback. While a window has a top callback,
 * its {@link ViewRoot} hands Back key events here instead of to the views (AOSP
 * {@code ViewRootImpl.doOnBackKeyEvent}): an {@link OnBackAnimationCallback} sees the press as
 * {@code onBackStarted}, and the release invokes the callback (or cancels it). As on Android,
 * only an app that opted in ({@code android:enableOnBackInvokedCallback}, of the activity or
 * else the application) can register callbacks; for others registration is ignored (AOSP
 * {@code WindowOnBackInvokedDispatcher.Checker}), so Back takes the key path to
 * {@code Activity.onBackPressed} or the dialog. AndroidX's {@code OnBackPressedDispatcher}
 * registers here on API 33+ either way: an app that overrides {@code onBackPressed} without
 * opting in keeps its override.
 */
public final class BackDispatcher implements OnBackInvokedDispatcher {
    private static final String TAG = "BackDispatcher";
    /** AOSP {@code OnBackInvokedDispatcher.PRIORITY_SYSTEM} (hidden): below every app callback. */
    private static final int PRIORITY_SYSTEM = -1;

    /** The window's context: whose manifest says whether callbacks may register. */
    private final android.content.Context mContext;
    private final ArrayList<OnBackInvokedCallback> mCallbacks = new ArrayList<>();
    private final ArrayList<Integer> mPriorities = new ArrayList<>();
    /** The callback that got the current press; null when the press took the key path. */
    private OnBackInvokedCallback mPressed;
    private boolean mInPress;

    public BackDispatcher(android.content.Context context) {
        mContext = context;
    }

    @Override
    public void registerOnBackInvokedCallback(int priority, OnBackInvokedCallback callback) {
        if (!droiduin.app.ManifestInfo.backCallbackEnabled(mContext)) {
            android.util.Log.w(TAG, "OnBackInvokedCallback is not enabled for the application."
                    + "\nSet 'android:enableOnBackInvokedCallback=\"true\"' in the"
                    + " application manifest.");
            return;
        }
        if (priority < 0 && priority != PRIORITY_SYSTEM_NAVIGATION_OBSERVER) {
            throw new IllegalArgumentException("Application registered OnBackInvokedCallback "
                    + "cannot have negative priority. Priority: " + priority);
        }
        if (callback == null) {
            throw new NullPointerException("callback");
        }
        // Registering again moves the callback to the new priority, as the latest one.
        unregisterOnBackInvokedCallback(callback);
        mCallbacks.add(callback);
        mPriorities.add(priority);
    }

    /**
     * AOSP {@code registerSystemOnBackInvokedCallback}: the framework's default for the window
     * (the Activity's), the top callback only while the app registered none.
     */
    public void registerSystemOnBackInvokedCallback(OnBackInvokedCallback callback) {
        unregisterOnBackInvokedCallback(callback);
        mCallbacks.add(callback);
        mPriorities.add(PRIORITY_SYSTEM);
    }

    @Override
    public void unregisterOnBackInvokedCallback(OnBackInvokedCallback callback) {
        int i = mCallbacks.indexOf(callback);
        if (i >= 0) {
            mCallbacks.remove(i);
            mPriorities.remove(i);
        }
    }

    /** The callback Back goes to: highest priority, last registered; null for none. */
    OnBackInvokedCallback topCallback() {
        OnBackInvokedCallback top = null;
        int best = Integer.MIN_VALUE;
        for (int i = 0; i < mCallbacks.size(); i++) {
            int p = mPriorities.get(i);
            if (p != PRIORITY_SYSTEM_NAVIGATION_OBSERVER && p >= best) {
                best = p;
                top = mCallbacks.get(i);
            }
        }
        return top;
    }

    /**
     * Hands a {@link KeyEvent#KEYCODE_BACK} event to the top callback; returns false when the
     * press started without one, so it takes the key path. A press stays on the path it
     * started on.
     */
    boolean dispatchBackKey(KeyEvent event) {
        switch (event.getAction()) {
            case KeyEvent.ACTION_DOWN:
                if (event.getRepeatCount() == 0) {
                    mInPress = true;
                    mPressed = topCallback();
                    if (mPressed instanceof OnBackAnimationCallback a) {
                        a.onBackStarted(new BackEvent(Float.NaN, Float.NaN, 0f,
                                BackEvent.EDGE_NONE));
                    }
                }
                return mPressed != null;
            case KeyEvent.ACTION_UP: {
                OnBackInvokedCallback pressed = mInPress ? mPressed : topCallback();
                mInPress = false;
                mPressed = null;
                if (pressed == null) {
                    return false;
                }
                if (event.isCanceled()) {
                    if (pressed instanceof OnBackAnimationCallback a) {
                        a.onBackCancelled();
                    }
                } else if (mCallbacks.contains(pressed)) {
                    pressed.onBackInvoked();
                }
                return true;
            }
            default:
                return mInPress && mPressed != null;
        }
    }
}
