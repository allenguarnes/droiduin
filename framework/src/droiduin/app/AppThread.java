package droiduin.app;

import android.os.Binder;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcel;
import android.util.Log;

/**
 * This process's application thread: the binder through which droiduin-system's activity
 * manager ({@link AmClient}) asks it to host the app's components for other apps (start,
 * stop, bind and unbind services, run manifest receivers, hand out a provider, start an
 * activity, send one of its PendingIntents another app sent, run an account request for its
 * authenticator). Only the broker holds it, and every call is checked to come from the broker
 * itself (the system uid it stamps its own calls with). Calls run on the main thread, as on
 * Android.
 *
 * <p>The main process attaches ({@link #attach}) when the broker starts the app in the
 * background ({@code droiduin run --background}: no window until an activity starts), or
 * when the broker asks a running app to (a launch message). An attached process does not
 * end with its last activity: once nothing runs in it (no activity, started or bound
 * service, receiver) for {@link #IDLE_MS}, it asks the broker to detach, which refuses while
 * work for it is under way, and exits; the broker starts it again for later work.
 */
public final class AppThread extends Binder {
    private static final String TAG = "AppThread";
    /** How long a process with nothing running stays (Android keeps it cached longer). */
    private static final long IDLE_MS = 3000;

    private static final Object sLock = new Object();
    private static AppThread sInstance;
    private static boolean sAttached;
    private static Handler sMain;
    /** Manifest receivers running for other apps (main thread). */
    private static int sReceivers;

    private final Runnable mIdleCheck = this::idleCheck;

    private AppThread() {}

    /** The main thread's handler, set by the bootstrap. */
    static void init(Looper main) {
        sMain = new Handler(main);
    }

    /** Takes cross-app work from now on (main process only); whether the broker agreed. */
    public static boolean attach() {
        synchronized (sLock) {
            if (sAttached) {
                return true;
            }
            if (!Processes.isMainProcess()) {
                Log.w(TAG, "Only the main process hosts components for other apps");
                return false;
            }
            if (sInstance == null) {
                sInstance = new AppThread();
            }
            Parcel p = Parcel.obtain();
            p.writeStrongBinder(sInstance);
            sAttached = AmClient.callInt(AmClient.ATTACH, p, AmClient.RESULT_FAILED)
                    == AmClient.RESULT_OK;
            if (!sAttached) {
                Log.w(TAG, "droiduin-system did not take this process");
            } else if (Log.DIAGNOSTICS) {
                Log.i(TAG, "Attached to droiduin-system");
            }
        }
        idle();
        return sAttached;
    }

    /** Attaches again on a new connection to droiduin-system, if it was attached. */
    static void reattach() {
        synchronized (sLock) {
            if (!sAttached) {
                return;
            }
            sAttached = false;
        }
        attach();
    }

    /** Whether the process hosts components for other apps (it then outlives its task). */
    static boolean attached() {
        synchronized (sLock) {
            return sAttached;
        }
    }

    /** Something that kept the process running ended: it may be idle soon. */
    static void idle() {
        AppThread t;
        synchronized (sLock) {
            t = sAttached ? sInstance : null;
        }
        if (t != null && sMain != null) {
            sMain.removeCallbacks(t.mIdleCheck);
            sMain.postDelayed(t.mIdleCheck, IDLE_MS);
        }
    }

    static void receiverStarted() {
        sReceivers++;
    }

    static void receiverFinished() {
        sReceivers--;
        idle();
    }

    /** Main thread: nothing runs in the process. */
    private static boolean nothingRuns() {
        return sReceivers == 0 && Services.isIdle() && !ActivityTask.isRunning()
                && !AccountSessions.running();
    }

    /** Main thread: exits if nothing runs and the broker agrees. */
    private void idleCheck() {
        if (!nothingRuns()) {
            return;
        }
        int granted = AmClient.callInt(AmClient.DETACH, Parcel.obtain(), 0);
        if (granted != 1 || !nothingRuns()) {
            return;
        }
        Log.i(TAG, "Nothing runs: exiting");
        Looper.getMainLooper().quitSafely();
    }

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
        if (!AmClient.fromSystem()) {
            Log.w(TAG, "Refused call " + code + " from uid " + Binder.getCallingUid());
            return false;
        }
        ClassLoader loader = Services.application() != null
                ? Services.application().getClassLoader() : null;
        String pkg = android.app.ActivityThread.currentPackageName();
        Runnable work;
        switch (code) {
            case AmClient.SCHEDULE_START_SERVICE, AmClient.SCHEDULE_STOP_SERVICE -> {
                String cls = data.readString();
                android.content.Intent intent = AmClient.readIntent(data, loader)
                        .setComponent(new android.content.ComponentName(pkg, cls));
                work = code == AmClient.SCHEDULE_START_SERVICE
                        ? () -> Services.start(intent) : () -> Services.stop(intent);
            }
            case AmClient.SCHEDULE_BIND_SERVICE -> {
                long id = data.readLong();
                String cls = data.readString();
                android.content.Intent intent = AmClient.readIntent(data, loader)
                        .setComponent(new android.content.ComponentName(pkg, cls));
                work = () -> RemoteServices.hostBind(id, intent);
            }
            case AmClient.SCHEDULE_UNBIND_SERVICE -> {
                long id = data.readLong();
                work = () -> RemoteServices.hostUnbind(id);
            }
            case AmClient.SCHEDULE_RECEIVER -> {
                long id = data.readLong();
                boolean ordered = data.readInt() != 0;
                int resultCode = data.readInt();
                String resultData = data.readString();
                String cls = data.readString();
                android.content.Intent intent = AmClient.readIntent(data, loader);
                work = () -> RemoteBroadcasts.hostReceive(id, ordered, resultCode, resultData,
                        cls, intent);
            }
            case AmClient.SCHEDULE_GET_PROVIDER -> {
                long id = data.readLong();
                String authority = data.readString();
                // Providers were installed at startup: no need for the main thread.
                RemoteProviders.publish(id, authority);
                return true;
            }
            case AmClient.SCHEDULE_ACTIVITY -> {
                long result = data.readLong();
                String caller = data.readString();
                String cls = data.readString();
                android.content.Intent intent = AmClient.readIntent(data, loader)
                        .setComponent(new android.content.ComponentName(pkg, cls));
                work = () -> Launcher.startForOtherApp(intent, caller, result);
            }
            case AmClient.SCHEDULE_ACCOUNT_SESSION -> {
                // Another app's account request for this app's authenticator.
                AccountSessions.Request request = AccountSessions.read(data, loader, pkg);
                work = () -> AccountSessions.run(request);
            }
            case AmClient.SCHEDULE_SEND_PENDING -> {
                // Another app sent a PendingIntent of this app: send it as this app.
                int kind = data.readInt();
                String permission = data.readString();
                android.content.Intent intent = AmClient.readIntent(data, loader);
                android.app.Application app = Services.application();
                work = switch (kind) {
                    case AmClient.PENDING_BROADCAST -> () -> app.sendBroadcast(intent, permission);
                    case AmClient.PENDING_SERVICE -> () -> app.startService(intent);
                    case AmClient.PENDING_FOREGROUND_SERVICE ->
                            () -> app.startForegroundService(intent);
                    default -> null;
                };
                if (work == null) {
                    return false;
                }
            }
            default -> {
                return false;
            }
        }
        sMain.post(() -> {
            try {
                work.run();
            } catch (RuntimeException e) {
                Log.w(TAG, "Call " + code + " from droiduin-system failed", e);
            }
            idle();
        });
        return true;
    }
}
