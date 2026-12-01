package droiduin.app;

import android.content.ComponentName;
import android.content.Intent;
import android.os.Parcel;
import android.os.ServiceManager;
import android.os.SystemClock;
import android.util.Log;

/**
 * Background activity starts (Android 10+), this process's side. droiduin-system's activity
 * manager decides every start across apps (crates/system/src/broker/am/background.rs); this
 * class tells it the process's state over the process's connection ({@code VISIBILITY}: its
 * task's window shown or hidden, a user action on one of its notifications or a launch from
 * the desktop), sent when the state changes while connected and when a connection opens, and
 * checks the starts this process makes ({@link ActivityTask#startActivities}).
 *
 * <p>A start is allowed at once while the task's window is shown (a headless run counts as
 * shown), within {@link #GRACE_MS} after it was hidden, and within {@link #GRACE_MS} after a
 * user action. Another app's activity is the broker's to decide as it starts it. Otherwise
 * the broker decides when this process is connected (it knows the
 * app's other processes and who binds it with {@code BIND_ALLOW_ACTIVITY_STARTS}); else the
 * start is blocked, logged as AOSP logs it, and nothing starts.
 */
public final class BackgroundStarts {
    private static final String TAG = "ActivityTask";
    /** As the broker's grace period (AOSP {@code ACTIVITY_BG_START_GRACE_PERIOD_MS}). */
    private static final long GRACE_MS = 10_000;

    // VISIBILITY states.
    private static final int HIDDEN = 0;
    private static final int SHOWN = 1;
    private static final int USER_ACTION = 2;

    /** Guarded by the class. */
    private static boolean sShown;
    /** Whether the task was ever shown (guarded by the class). */
    private static boolean sEverShown;
    private static long sRecentUntil;

    private BackgroundStarts() {}

    /** The task's window was shown or hidden, or the task started or ended (main thread). */
    static void update(boolean shown) {
        boolean first;
        synchronized (BackgroundStarts.class) {
            if (shown == sShown) {
                return;
            }
            sShown = shown;
            if (!shown) {
                sRecentUntil = SystemClock.uptimeMillis() + GRACE_MS;
            }
            first = shown && !sEverShown;
            sEverShown |= shown;
        }
        if (first) {
            Processes.shown();
        }
        report(shown ? SHOWN : HIDDEN);
    }

    /** The user acted on the app: a notification's action, a launch from the desktop. */
    public static void userAction() {
        synchronized (BackgroundStarts.class) {
            sRecentUntil = SystemClock.uptimeMillis() + GRACE_MS;
        }
        report(USER_ACTION);
    }

    /**
     * A connection to droiduin-system opened (any thread, before the call that opened it is
     * sent): it learns the state, unless that is the default (hidden).
     */
    public static void connected() {
        int state;
        synchronized (BackgroundStarts.class) {
            state = sShown ? SHOWN : recent() ? USER_ACTION : HIDDEN;
        }
        if (state != HIDDEN) {
            send(state);
        }
    }

    private static boolean recent() {
        return SystemClock.uptimeMillis() < sRecentUntil;
    }

    private static void report(int state) {
        if (ServiceManager.isConnected()) {
            send(state);
        }
    }

    private static void send(int state) {
        Parcel p = Parcel.obtain();
        p.writeInt(state);
        AmClient.post(AmClient.VISIBILITY, p);
    }

    /** Whether this process may start {@code intent} now; logs a blocked start. */
    static boolean mayStart(Intent intent) {
        synchronized (BackgroundStarts.class) {
            if (sShown || recent()) {
                return true;
            }
        }
        ComponentName c = intent.getComponent();
        if (c != null && !c.getPackageName().equals(
                android.app.ActivityThread.currentPackageName())) {
            // Another app's activity: the broker decides as it starts it.
            return true;
        }
        String pkg = c != null ? c.getPackageName()
                : intent.getPackage() != null ? intent.getPackage() : "";
        String what = c != null ? c.getClassName()
                : intent.getAction() != null ? intent.getAction() : "";
        if (ServiceManager.isConnected()) {
            Parcel p = Parcel.obtain();
            p.writeString(pkg);
            p.writeString(what);
            // The broker logs its decision.
            return AmClient.callInt(AmClient.MAY_START_ACTIVITY, p, 0) == 1;
        }
        Log.w(TAG, "Background activity launch blocked: " + intent);
        return false;
    }
}
