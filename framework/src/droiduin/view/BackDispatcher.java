package droiduin.view;

import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import java.util.ArrayList;

/**
 * A window's {@link OnBackInvokedDispatcher} (AOSP {@code WindowOnBackInvokedDispatcher}):
 * it records callbacks and their priorities. Back reaches apps through
 * {@code Activity.onBackPressed}, the path Android uses for apps that do not opt in to
 * predictive back ({@code android:enableOnBackInvokedCallback}); dispatching Back to these
 * callbacks for opted-in apps is not implemented yet.
 */
public final class BackDispatcher implements OnBackInvokedDispatcher {
    private final ArrayList<OnBackInvokedCallback> mCallbacks = new ArrayList<>();
    private final ArrayList<Integer> mPriorities = new ArrayList<>();

    @Override
    public void registerOnBackInvokedCallback(int priority, OnBackInvokedCallback callback) {
        if (priority < 0 && priority != PRIORITY_SYSTEM_NAVIGATION_OBSERVER) {
            throw new IllegalArgumentException("Application registered OnBackInvokedCallback "
                    + "cannot have negative priority. Priority: " + priority);
        }
        unregisterOnBackInvokedCallback(callback);
        mCallbacks.add(callback);
        mPriorities.add(priority);
    }

    @Override
    public void unregisterOnBackInvokedCallback(OnBackInvokedCallback callback) {
        int i = mCallbacks.indexOf(callback);
        if (i >= 0) {
            mCallbacks.remove(i);
            mPriorities.remove(i);
        }
    }
}
