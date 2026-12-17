package droiduin.app;

import android.os.Binder;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcel;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * This process's application thread: the binder through which droiduin-system's activity
 * manager ({@link AmClient}) asks it to host the app's components for other apps, and its
 * services and providers for the app's other processes ({@link Processes}) (start,
 * stop, bind and unbind services, run manifest receivers, hand out a provider, start an
 * activity, send one of its PendingIntents another app sent, run an account request for its
 * authenticator). Only the broker holds it, and every call is checked to come from the broker
 * itself (the system uid it stamps its own calls with). Calls run on the main thread, as on
 * Android.
 *
 * <p>A process attaches ({@link #attach}) when the broker starts the app in the background
 * for it ({@code droiduin run --background [--process <name>]}: no window until an activity
 * starts) or asks a running app for it (a launch message, which reaches another process
 * than the main one as an envelope, from the main process or, while none runs, from the
 * supervisor, starting it if needed); the main process also when its
 * task ends while a foreground service runs. A process asked while it is attached attaches
 * again: the broker that asks is not the one it knew (that one ended, and this process did
 * not reach its successor). An attached process does not end with its last activity: once
 * nothing needs it for its idle time, it asks the broker to detach, which refuses while
 * work for it is under way. The idle time is none for an isolated process, {@link #IDLE_MS}
 * for the main process and {@link #EMPTY_MS} for the others, which hold the services other
 * apps bind again and again (a push service bound every few seconds was started ten times in
 * 150 s with the short time); tests shorten the latter ({@code Settings.Global
 * "activity_manager_constants"} {@code max_empty_time_millis}, the name of AOSP's limit for
 * an empty process). The process then exits, and the broker starts it again for later work;
 * or, with background caching on (off by default), the broker keeps it as a cached process,
 * as Android keeps the processes nothing needs in its LRU list, so the next broadcast,
 * provider request or bind finds it warm; when the broker evicts it (the cache is full, it
 * was cached for its time, or memory is low) it asks again and exits. On a machine with little
 * RAM a cached process's memory goes to swap, as Android compacts its cached processes
 * ({@link #nCached}). A process that showed
 * an activity task is never cached once the task ended: closing an app's last window is
 * removing its task on Android, which kills the app's processes.
 * What needs
 * it, as Android's process importance counts it: an activity task, a foreground service, a
 * binding from another app or another of the app's processes, a provider of it another app
 * or process holds (the broker counts those, and says when the last one goes), a receiver or
 * account request running, or a started service.
 * Bindings a process made to its own services don't count (AOSP's OomAdjuster skips a
 * process's bindings to itself): such a process is cached on Android, and exits here. Nor do
 * bindings from the app's other processes once those are idle too, as Android ranks a
 * process by its clients: a process kept only by bindings asks to detach all the same, and
 * the broker decides; refused, it counts as idle for the others until something of its own
 * runs again, which it then reports ({@code DETACH(0)}). So two processes bound to each other
 * both exit.
 *
 * <p>Background limits (API 26+), as AOSP's ActiveServices.stopInBackgroundLocked: a
 * process with no task, no foreground service and no binding from another app is in the
 * background; once it has been for the background settle time
 * ({@code Settings.Global "activity_manager_constants"} {@code background_settle_time},
 * default 60 s, as ActivityManagerConstants), the started services of an app targeting API
 * 26 or later, or of an app whose background activity the user restricted (any target, as
 * AOSP's {@code appRestrictedInBackgroundLOSP}), are stopped ("Stopping service due to app
 * idle") and the process exits once idle. Older targets otherwise keep their started
 * services, as Android's background check exempts them. Android also exempts apps on the battery-optimization allowlist; here that report is
 * a stand-in every app gets, so no app is exempt, only microG's push connection while push
 * notifications are turned on ({@code Services.allowlisted}). A restricted app started in the background
 * (another app's provider query or binding) can't start its own services there at all
 * ({@link #serviceStartsRefused}), so it exits once idle when its clients let go, instead of
 * a foreground service keeping it for good.
 *
 * <p>Orphaned: a process that attached (or was asked to) and now has no broker to work for
 * (its broker ended and none can be reached, or the broker did not take it). Nothing can send
 * it work, and while it runs no other broker can start the package ({@code droiduin run}
 * hands the start to it): Android's apps die with system_server. So it does not wait for the settle or
 * idle times: unless the user sees it (an activity task, a foreground service), its started
 * services are stopped and it exits at once. A test's runtime dir removed under a background
 * microG left it holding its package this way, and the next broker's start of microG, and
 * Maps waiting on microG's providers, never finished.
 *
 * <p>For {@code droiduin setup}, every process (attached or not) keeps
 * {@code <data dir>/.droiduin_state.<process index>} saying whether it is in use (an activity
 * task or a foreground service: "foreground") or not ("background"); setup stops the app's
 * processes after an update only when none is in use. A process ending with its task removes
 * its file.
 */
public final class AppThread extends Binder {
    private static final String TAG = "AppThread";
    /** How long the main process with nothing running waits before it asks to detach. */
    private static final long IDLE_MS = 3000;
    /** How long another process with nothing running waits. */
    private static final long EMPTY_MS = 30_000;
    /** AOSP ActivityManagerConstants.DEFAULT_BACKGROUND_SETTLE_TIME. */
    private static final long BACKGROUND_SETTLE_MS = 60_000;
    /** The process state file's name, before the process index (read by droiduin setup). */
    private static final String STATE_FILE = ".droiduin_state.";

    private static final Object sLock = new Object();
    private static AppThread sInstance;
    private static boolean sAttached;
    /** The process has no broker to work for (see the class doc); guarded by sLock. */
    private static boolean sOrphaned;
    private static Handler sMain;
    /** Manifest receivers running for other apps (main thread). */
    private static int sReceivers;
    /** When the process went to the background (uptime ms); 0 in the foreground (sLock). */
    private static long sBackgroundSince;
    /** The in-use state last written to the state file; null: none written (sLock). */
    private static Boolean sStateWritten;
    /** An activity task ran in this process: it isn't cached (see the class doc; sLock). */
    private static boolean sHadTask;
    /** The broker counts this process as idle (see the class doc); written on the main thread. */
    private static volatile boolean sIdleReported;
    /** Work posted to binder threads and not done: incoming calls, death notices. */
    private static final AtomicInteger sBinderWork = new AtomicInteger();
    /** An idle check found binder work and runs again once that is done. */
    private static volatile boolean sIdleDeferred;

    /** The process quit its main looper because nothing runs (main thread). */
    private static boolean sEndedIdle;

    private final Runnable mIdleCheck = this::idleCheck;
    private static final Runnable sBusyCheck = AppThread::busyCheck;

    private AppThread() {}

    /** The main thread's handler, set by the bootstrap. */
    static void init(Looper main) {
        sMain = new Handler(main);
    }

    /**
     * Takes droiduin-system's work for this process from now on (again, when it was
     * attached: see the class doc); whether the broker agreed.
     */
    public static boolean attach() {
        synchronized (sLock) {
            if (sInstance == null) {
                sInstance = new AppThread();
            }
            Parcel p = Parcel.obtain();
            p.writeStrongBinder(sInstance);
            p.writeString(Processes.isMainProcess() ? null : Processes.name());
            sAttached = AmClient.callInt(AmClient.ATTACH, p, AmClient.RESULT_FAILED)
                    == AmClient.RESULT_OK;
            sOrphaned = !sAttached;
            if (!sAttached) {
                Log.w(TAG, "droiduin-system did not take this process");
            } else if (Log.DIAGNOSTICS) {
                Log.i(TAG, "Attached to droiduin-system");
            }
        }
        idle();
        return sAttached;
    }

    /**
     * Attaches again on a new connection to droiduin-system, if it was attached (or asked to:
     * an orphaned process has work again).
     */
    static void reattach() {
        synchronized (sLock) {
            if (!sAttached && !sOrphaned) {
                return;
            }
            sAttached = false;
        }
        attach();
    }

    /**
     * The connection to droiduin-system ended and could not be opened again (any thread): an
     * attached process is orphaned (see the class doc).
     */
    static void unreachable() {
        synchronized (sLock) {
            if (sAttached) {
                sAttached = false;
                sOrphaned = true;
            }
        }
        idle();
    }

    /**
     * Whether the main looper ended because nothing runs (see the class doc), so the process
     * ends with 0 even when an app's uncaught exception handler ran that looper.
     */
    static boolean endedIdle() {
        return sEndedIdle;
    }

    /** Whether the process hosts components for others (it then outlives its task). */
    static boolean attached() {
        synchronized (sLock) {
            return sAttached;
        }
    }

    /**
     * Something that keeps the process running started or ended (any thread): the background
     * clock and the state file follow, and an attached (or orphaned) process checks whether it
     * is idle soon.
     */
    static void idle() {
        boolean inUse = inUse();
        backgroundSince(inUse || RemoteServices.hosting());
        AppThread t;
        boolean orphaned;
        boolean write;
        synchronized (sLock) {
            sHadTask |= ActivityTask.isRunning();
            orphaned = sOrphaned;
            t = sAttached || orphaned ? sInstance : null;
            write = sStateWritten == null || sStateWritten != inUse;
            sStateWritten = inUse;
        }
        if (write) {
            writeState(inUse);
        }
        if (t != null && sMain != null) {
            if (sIdleReported && !orphaned) {
                sMain.post(sBusyCheck);
            }
            sMain.removeCallbacks(t.mIdleCheck);
            // An isolated process goes as soon as its service is unbound, as on Android.
            sMain.postDelayed(t.mIdleCheck, orphaned || Processes.isIsolated() ? 0
                    : Processes.isMainProcess() ? IDLE_MS
                    : constant("max_empty_time_millis", EMPTY_MS));
        }
    }

    private static boolean orphaned() {
        synchronized (sLock) {
            return sOrphaned;
        }
    }

    /**
     * Notes whether the process is in the foreground (in use, or bound by another app); when it
     * went to the background (uptime ms), 0 while in the foreground.
     */
    private static long backgroundSince(boolean foreground) {
        synchronized (sLock) {
            if (foreground) {
                sBackgroundSince = 0;
            } else if (sBackgroundSince == 0) {
                sBackgroundSince = SystemClock.uptimeMillis();
            }
            return sBackgroundSince;
        }
    }

    /** The process ends (its task ended, or idle): its state file goes. */
    static void exiting() {
        File f = stateFile();
        if (f != null) {
            f.delete();
        }
    }

    /**
     * Whether the app's own service starts from this process are refused (any thread): the
     * user restricted the app's background activity, and the process was started in the
     * background for another app or process (it attached as it started) and has shown no
     * activity task and runs no foreground service. AOSP ActiveServices refuses a restricted
     * app's starts while its uid is not active ({@code forcedStandby}).
     * shortcut: by this process's own state, so a background-started process of an app whose
     * window is open in another process is refused too; the app-wide state is the
     * supervisor's, which processes can't ask.
     */
    static boolean serviceStartsRefused() {
        synchronized (sLock) {
            if (!sAttached || sHadTask) {
                return false;
            }
        }
        return !inUse() && Processes.backgroundRestricted();
    }

    /** Whether the user sees the app: an activity task, or a foreground service. */
    private static boolean inUse() {
        return ActivityTask.isRunning() || Services.hasForeground();
    }

    private static File stateFile() {
        android.app.Application app = Services.application();
        return app == null ? null : new File(app.getDataDir(), STATE_FILE + Processes.index());
    }

    /** Writes the state file (see the class doc) through a temporary file and a rename. */
    private static void writeState(boolean inUse) {
        File f = stateFile();
        if (f == null) {
            return;
        }
        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write((inUse ? "foreground\n" : "background\n").getBytes(
                    java.nio.charset.StandardCharsets.US_ASCII));
        } catch (IOException e) {
            Log.w(TAG, "State not written: " + e);
            return;
        }
        if (!tmp.renameTo(f)) {
            tmp.delete();
        }
    }

    static void receiverStarted() {
        sReceivers++;
    }

    static void receiverFinished() {
        sReceivers--;
        idle();
    }

    /** Main thread: nothing of its own needs the process, bindings to it aside. */
    private static boolean nothingRuns() {
        return sReceivers == 0 && !inUse() && !AccountSessions.running()
                && !Services.anyStarted();
    }

    /**
     * This process set an alarm in droiduin-system (android.app.AlarmManager): it attaches,
     * if it hasn't, so an alarm due while it runs reaches it, not a second start (any thread).
     */
    public static void alarmSet() {
        if (!attached()) {
            attach();
        }
    }

    /** Main thread: tells the broker the process is busy again once it is (class doc). */
    private static void busyCheck() {
        if (sIdleReported && !nothingRuns()) {
            reportBusy();
        }
    }

    private static void reportBusy() {
        sIdleReported = false;
        Parcel p = Parcel.obtain();
        p.writeInt(AmClient.DETACH_BUSY);
        AmClient.post(AmClient.DETACH, p);
    }

    /** BinderTransport posted work to a binder thread (any thread). */
    public static void binderWorkPosted() {
        sBinderWork.incrementAndGet();
    }

    /** A binder thread finished work {@link #binderWorkPosted} counted (any thread). */
    public static void binderWorkDone() {
        if (sBinderWork.decrementAndGet() == 0 && sIdleDeferred) {
            sIdleDeferred = false;
            idle();
        }
    }

    /**
     * Main thread: whether binder threads still run work (a call, or a death notice that came
     * before the broker's answer to a detach), which an exit for idleness would cut short;
     * the idle check then runs again once they are done.
     */
    private static boolean binderWorking() {
        // Set before the count is read: work done meanwhile sees it (binderWorkDone).
        sIdleDeferred = true;
        if (sBinderWork.get() != 0) {
            return true;
        }
        sIdleDeferred = false;
        return false;
    }

    /**
     * Main thread: stops the started services once the process has been in the background for
     * the settle time (see the class doc), then exits if nothing runs and the broker agrees.
     * An orphaned process has no settle time and no broker to ask.
     */
    private void idleCheck() {
        long since = backgroundSince(inUse() || RemoteServices.hosting());
        boolean busy = sReceivers != 0 || AccountSessions.running();
        boolean orphaned = orphaned();
        if (since != 0 && !busy && (orphaned ? Services.anyStarted()
                : Services.anyLimited() && restrictedInBackground())) {
            long left = orphaned ? 0
                    : since + constant("background_settle_time", BACKGROUND_SETTLE_MS)
                            - SystemClock.uptimeMillis();
            if (left > 0) {
                sMain.removeCallbacks(mIdleCheck);
                sMain.postDelayed(mIdleCheck, left);
                return;
            }
            // Stopped services' onDestroy runs before the next check.
            Services.stopInBackground(orphaned);
            idle();
            return;
        }
        if (!nothingRuns() || binderWorking()) {
            return;
        }
        if (orphaned) {
            Log.i(TAG, "No droiduin-system to work for: exiting");
            exiting();
            sEndedIdle = true;
            Looper.getMainLooper().quitSafely();
            return;
        }
        boolean hadTask;
        synchronized (sLock) {
            hadTask = sHadTask;
        }
        detach(hadTask ? AmClient.DETACH_EXIT : AmClient.DETACH_IDLE);
    }

    /** Main thread: the broker evicted the process from its cache (see the class doc). */
    private static void evicted() {
        if (nothingRuns() && !orphaned()) {
            detach(AmClient.DETACH_EXIT);
        }
    }

    /**
     * Main thread: asks the broker to detach, nothing of its own running ({@code mode}: idle,
     * or evicted from the cache), and exits if it may.
     */
    private static void detach(int mode) {
        Parcel p = Parcel.obtain();
        p.writeInt(mode);
        // With no broker to ask (it ended and none can be reached), nothing can send work
        // here: the process goes, and the next broker starts it again when needed.
        int granted = AmClient.callInt(AmClient.DETACH, p, AmClient.DETACH_GRANTED);
        if (granted != AmClient.DETACH_GRANTED) {
            // Kept by its clients (bindings, providers held), or cached: it tells the broker
            // when something of its own runs again (see the class doc).
            sIdleReported = true;
            if (granted == AmClient.DETACH_CACHED) {
                if (Log.DIAGNOSTICS) {
                    Log.i(TAG, "Nothing runs: cached");
                }
                nCached();
            }
            return;
        }
        if (!nothingRuns() || binderWorking()) {
            // Something started since, or binder threads still run work that came before the
            // answer: the broker keeps sending work.
            reportBusy();
            return;
        }
        Log.i(TAG, "Nothing runs: exiting");
        exiting();
        sEndedIdle = true;
        Looper.getMainLooper().quitSafely();
    }

    /**
     * Whether background limits apply: the app targets API 26+ (AOSP's background check), or
     * the user restricted its background activity, whatever its target (AOSP
     * {@code appRestrictedInBackgroundLOSP}: Settings denies {@code RUN_IN_BACKGROUND} too
     * for an older app).
     */
    private static boolean restrictedInBackground() {
        android.app.Application app = Services.application();
        return app != null && (app.getApplicationInfo().targetSdkVersion
                >= android.os.Build.VERSION_CODES.O || Processes.backgroundRestricted());
    }

    /**
     * {@code key} of {@code Settings.Global "activity_manager_constants"} (milliseconds), or
     * {@code fallback}.
     */
    private static long constant(String key, long fallback) {
        String constants = android.provider.Settings.Global.getString(null,
                "activity_manager_constants");
        if (constants != null) {
            for (String pair : constants.split(",")) {
                int eq = pair.indexOf('=');
                if (eq > 0 && pair.substring(0, eq).trim().equals(key)) {
                    try {
                        return Math.max(0, Long.parseLong(pair.substring(eq + 1).trim()));
                    } catch (NumberFormatException e) {
                        break;
                    }
                }
            }
        }
        return fallback;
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
            case AmClient.SCHEDULE_TIME_ZONE -> {
                // As ActivityThread.updateTimeZone: the default zone follows the system's
                // (persist.sys.timezone, which user.timezone answers here).
                System.setProperty("user.timezone", data.readString());
                java.util.TimeZone.setDefault(null);
                return true;
            }
            case AmClient.SCHEDULE_EXIT -> {
                sMain.post(AppThread::evicted);
                return true;
            }
            case AmClient.SCHEDULE_PROVIDERS_RELEASED -> {
                // No other app holds its providers now: it may be idle.
                idle();
                return true;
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
                // The caller's window, which a window opened for the activity is a child of.
                String window = data.readString();
                android.content.Intent intent = AmClient.readIntent(data, loader)
                        .setComponent(new android.content.ComponentName(pkg, cls));
                // The caller's display, when this process has none (a broker of an older
                // version sends no entry).
                android.os.ParcelFileDescriptor display = data.dataAvail() >= 4
                        ? data.readFileDescriptor() : null;
                work = () -> {
                    droiduin.display.Window.offerDisplay(display);
                    Launcher.startForOtherApp(intent, caller, result, window);
                };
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
                // An alarm's broadcast is ordered (AOSP's alarm manager passes onFinished).
                boolean ordered = data.readInt() != 0;
                android.content.Intent intent = AmClient.readIntent(data, loader);
                android.app.Application app = Services.application();
                work = switch (kind) {
                    case AmClient.PENDING_BROADCAST -> ordered
                            ? () -> app.sendOrderedBroadcast(intent, permission)
                            : () -> app.sendBroadcast(intent, permission);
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

    /** The process was cached: gives its memory back where RAM is short (the launcher's mem_trim). */
    private static native void nCached();
}
