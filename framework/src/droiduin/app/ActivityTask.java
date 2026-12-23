package droiduin.app;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Rect;
import android.graphics.Region;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.MessageQueue;

import java.util.ArrayList;
import java.util.List;

/**
 * The app's one task: its back stack of Activities, each driven by a {@link Launcher}. All in
 * this process, with no activity manager: starting an Activity resolves the intent against the
 * app's own manifest ({@link ApplicationPackageManager}), or hands it to the host
 * ({@link HostIntents}) or, for Android's document picker, the desktop's file chooser
 * ({@link DocumentPicker}), or for a media store request, the media provider
 * ({@link MediaProvider#runRequest}), or for {@code VpnService.prepare}'s confirmation,
 * Droiduin's VPN consent dialog ({@link android.net.VpnService#confirm}), which stands in for
 * Android's activity over the caller ({@link #startOutside}); a web link goes to another app
 * approved for its host
 * (App Links, {@link RemoteActivities}) before the host's browser; else it throws
 * {@link ActivityNotFoundException}, as Android does; the launch itself runs from the main
 * loop, after the caller returns. Android's chooser
 * ({@code ACTION_CHOOSER}, which has no UI here) picks the host when it handles the chosen
 * intent, before the app's own filters: an app asking the user to choose wants another app (an
 * "Open in browser" chooser for a link the app's own filters take too, as NewPipe's), and can
 * always start its own activity directly.
 *
 * <p>Lifecycle order is Android's. Starting B from A: A.onPause, B.onCreate/onStart/onResume,
 * then A.onStop (and its state save). Finishing B: B.onPause, A.onRestart/onStart, A's
 * new intents and results, A.onResume, then B.onStop/onDestroy. When the last Activity
 * finishes, the window closes and the main loop ends once its queue is idle.
 *
 * <p>Launch modes and flags: {@code standard}; {@code singleTop} and
 * {@code FLAG_ACTIVITY_SINGLE_TOP} deliver {@code onNewIntent} to an equal top Activity;
 * {@code singleTask}, {@code singleInstance} and {@code FLAG_ACTIVITY_CLEAR_TOP} finish the
 * Activities above an existing instance, which gets {@code onNewIntent} (a {@code standard}
 * one without {@code SINGLE_TOP} is finished and created again, as on Android);
 * {@code FLAG_ACTIVITY_NEW_TASK} stays in this task; with {@code FLAG_ACTIVITY_CLEAR_TASK} it
 * finishes every other Activity first; {@code noHistory} Activities finish once covered.
 *
 * <p>Translucent Activities ({@link Launcher#isTranslucent}) leave the one below visible, as on
 * Android: it is only paused, not stopped (a stopped one is restarted when a translucent one
 * comes back on top of it), and its window root is drawn under theirs
 * ({@link droiduin.view.ViewRoot#setUnderlay}). Input goes to the top Activity only.
 *
 * <p>Activity Embedding ({@link TaskLayout}): an Activity may take only part of the window,
 * where the organizer (the window extensions' split controller) puts it before it starts. Each
 * record covers its bounds; one the records above it don't cover stays visible, drawn beside
 * them, and one none of them overlaps stays resumed (two Activities side by side are both
 * resumed): starting an Activity beside the resumed one doesn't pause it. A press goes to the
 * Activity whose bounds it is in, which takes window focus.
 *
 * <p>The task has one window ({@link droiduin.display.Window}): the resumed Activity's decor
 * is swapped into it, so starting an Activity opens no new toplevel, but asks the compositor
 * to focus the window if it lacks focus. Closing the window removes the task, as removing it
 * from Android's recents does ({@link #removeTask}): every Activity finishes, launches still
 * pending or started meanwhile are dropped, started services get {@code onTaskRemoved}, and
 * the process ends. Each close asks again, so a close the app outlived is never lost.
 *
 * <p>An Activity of another of the app's processes ({@link Processes}) is started there: the
 * envelope goes out before {@code startActivity} returns, since callers often exit right
 * after (crash screens, ProcessPhoenix); no result comes back.
 *
 * <p>Intents from outside the app (a later {@code droiduin run}, see {@link Launcher}) start
 * like the app's own, but only its own activities handle them. Focus requests may carry an
 * xdg-activation token from the desktop ({@link #offerActivationToken}): one a later launch
 * or a notification action brought, valid for {@link #TOKEN_MS}.
 *
 * <p>An app in the background starts nothing ({@link BackgroundStarts}, Android 10+'s
 * background activity start restrictions): its task's window hidden past a grace period, or
 * no task at all, with no user action and no exemption the broker knows of.
 */
public final class ActivityTask {
    /** {@code Activity.getTaskId()}: there is one task. */
    public static final int TASK_ID = 1;
    /** How long the main loop may stay busy after the last Activity is destroyed. */
    private static final long END_DEADLINE_MS = 1000;

    /** How long an offered activation token is used for the next focus request. */
    private static final long TOKEN_MS = 10_000;

    private static ActivityTask sCurrent;
    /** The desktop's activation token for the next focus request; guarded by the class. */
    private static String sToken;
    private static long sTokenTime;

    private final String mPackageName;
    private final ApplicationPackageManager mPackageManager;
    private final droiduin.display.Window mWindow;
    private final Looper mMainLooper;
    private final Handler mMain;
    /** Bottom first. Records leave it as soon as they finish, before their teardown. */
    private final ArrayList<Launcher> mStack = new ArrayList<>();
    /** The first Activity's record: creates records when the stack is empty. */
    private Launcher mTemplate;
    /** Launches posted by start and not yet run: the task does not end while one waits. */
    private int mPendingLaunches;
    /** The task is being removed ({@link #removeTask}): no Activity starts any more. */
    private boolean mRemoving;
    /** {@link #end} ran: the window is closed and the loop quits. */
    private boolean mEnded;
    /** The broker result the next launched record reports to ({@link #startForOtherApp}). */
    private long mNextRemoteResult;
    /** Where the next launched record's result goes ({@link #startForCallback}). */
    private java.util.function.BiConsumer<Integer, Intent> mNextResultCallback;
    private String mNextRemoteCaller;
    /** The {@code ActivityOptions} bundle of the next launched record, or null. */
    private android.os.Bundle mNextOptions;
    /** The bottom Activity's intent when finishing every Activity began. */
    private Intent mRootIntent;
    private final Runnable mCloseRequest;
    /** The window is hidden and its visible Activities were stopped ({@link #hide}). */
    private boolean mHidden;
    /** The window is hidden but its Activities keep running: the app plays media. */
    private boolean mKeptForMedia;
    /** What runs outside the app over records of the task ({@link #startOutside}). */
    private final ArrayList<Outside> mOutside = new ArrayList<>();
    /**
     * The organizer is deciding the layout ({@link TaskLayout.Organizer}): the bounds it sets
     * apply together, by its caller, after it returns.
     */
    private int mLayoutBatch;
    /**
     * The app is restarting at a size chosen in the size menu ({@link #restartAtNewSize}):
     * bounds the organizer sets meanwhile are no configuration change.
     */
    private boolean mRestarting;
    private final Runnable mHide = new Runnable() {
        @Override
        public void run() {
            hide();
        }
    };

    ActivityTask(String packageName, ApplicationPackageManager packageManager,
            droiduin.display.Window window, Looper mainLooper) {
        mPackageName = packageName;
        mPackageManager = packageManager;
        mWindow = window;
        mMainLooper = mainLooper;
        mMain = new Handler(mainLooper);
        final Runnable remove = new Runnable() {
            @Override
            public void run() {
                removeTask(null);
            }
        };
        mCloseRequest = new Runnable() {
            @Override
            public void run() {
                mMain.post(remove);
            }
        };
        if (window != null) {
            window.setConfigurationCallback(new Runnable() {
                @Override
                public void run() {
                    taskResized();
                }
            });
            window.setRestartCallback(new Runnable() {
                @Override
                public void run() {
                    restartAtNewSize();
                }
            });
            window.setVisibilityCallback(new Runnable() {
                @Override
                public void run() {
                    visibilityChanged();
                }
            });
        }
        droiduin.settings.SystemSettings.setListener(
                new droiduin.settings.SystemSettings.Listener() {
            @Override
            public void onSettingsChanged(boolean assets) {
                droiduin.display.Window.settingsChanged();
                Launcher top = top();
                if (top != null) {
                    top.applySettings(assets);
                    // The others shown beside or under it (TaskLayout).
                    int[] shown = visibility();
                    for (int i = mStack.size() - 2; i >= 0; i--) {
                        if (shown[i] != HIDDEN) {
                            mStack.get(i).onConfigurationChanged(assets
                                    ? ActivityInfo.CONFIG_ASSETS_PATHS : 0);
                        }
                    }
                }
            }
        });
        sCurrent = this;
        // The supervisor keeps a restricted app's processes while a task is open.
        Processes.task(true);
        BackgroundStarts.update(window == null || window.isVisible());
        // In use now: the background clock and setup's state file (AppThread).
        AppThread.idle();
    }

    /**
     * Launches the task's first Activity (the launcher Activity, or an envelope's last), with
     * {@code belowInfos}/{@code belowIntents} under it, created when the user goes back.
     */
    void start(Launcher first, List<ActivityInfo> belowInfos, List<Intent> belowIntents) {
        mTemplate = first;
        for (int i = 0; i < belowInfos.size(); i++) {
            mStack.add(first.create(belowInfos.get(i), belowIntents.get(i), null, -1));
        }
        mStack.add(first);
        first.launchOrThrow();
    }

    /**
     * An intent from outside the app, on the main thread: started as {@code startActivity}
     * from a non-Activity context when the app's own activities handle it, else only the window
     * is raised. {@code token} is the launcher's activation token, or null.
     */
    void startExternal(Intent intent, String token) {
        offerActivationToken(token);
        BackgroundStarts.userAction();
        List<ResolveInfo> found =
                mPackageManager.queryOwn(intent, PackageManager.MATCH_DEFAULT_ONLY);
        if (found.isEmpty()) {
            android.util.Log.w("ActivityTask", "No activity of " + mPackageName + " handles "
                    + intent);
            activate();
            return;
        }
        if (DocumentPicker.overridesApp(intent)) {
            // Another app chose this app's picker: it opens, not the desktop's.
            intent = new Intent(intent).setComponent(
                    new ComponentName(mPackageName, found.get(0).activityInfo.name));
        }
        start(null, new Intent[] {intent}, -1, null);
    }

    /** A later launch without an intent: focus the window. */
    void raise(String token) {
        offerActivationToken(token);
        BackgroundStarts.userAction();
        activate();
    }

    /**
     * {@code token}, an xdg-activation token from the desktop (a notification action's, or a
     * later launch's), for the next focus request within {@link #TOKEN_MS}; null does nothing.
     */
    public static void offerActivationToken(String token) {
        if (token != null && !token.isEmpty()) {
            synchronized (ActivityTask.class) {
                sToken = token;
                sTokenTime = android.os.SystemClock.uptimeMillis();
            }
        }
    }

    /** The offered activation token if still fresh, once; else null. */
    private static String takeActivationToken() {
        synchronized (ActivityTask.class) {
            String token = sToken;
            sToken = null;
            boolean fresh = android.os.SystemClock.uptimeMillis() - sTokenTime < TOKEN_MS;
            return fresh ? token : null;
        }
    }

    /** Asks the compositor to focus the window (a no-op while it has focus). */
    private void activate() {
        String token = takeActivationToken();
        if (token != null && android.util.Log.DIAGNOSTICS) {
            android.util.Log.i("ActivityTask", "activation token " + token);
        }
        if (mWindow != null) {
            // A handed-over token (later launch, notification action) beats one for our own
            // latest input serial, which compositors may refuse while another app has focus.
            if (token != null) {
                mWindow.requestActivation(token);
            } else {
                mWindow.requestActivation();
            }
        }
    }

    /** What closing the window does: {@link #removeTask}, from the loop; any number of times. */
    Runnable closeRequest() {
        return mCloseRequest;
    }

    // ---- entry points: Activity and Context ----

    /**
     * {@code startActivity}, {@code startActivityForResult} ({@code requestCode >= 0}) and
     * {@code startActivities} of {@code caller}, or of a non-Activity context when it is null.
     * Resolves every intent now (throwing {@link ActivityNotFoundException}) and launches from
     * the loop. Of several intents only the last is created; the others are created when the
     * user goes back to them.
     */
    /** The process's task, or null before the first one (or in a background process). */
    static ActivityTask current() {
        return sCurrent;
    }

    /** Whether a task runs in this process (an activity is up or starting). */
    static boolean isRunning() {
        ActivityTask task = sCurrent;
        return task != null && !task.mEnded;
    }

    /**
     * Starts this app's activity {@code intent} (its component set) for another app; when it
     * finishes, its result goes to the broker's result {@code remoteResult} (0: none).
     */
    static void startForOtherApp(Intent intent, String caller, long remoteResult) {
        ActivityTask task = sCurrent;
        List<ResolveInfo> found = task.mPackageManager.queryOwn(intent, 0);
        if (found.isEmpty()) {
            android.util.Log.w("ActivityTask", "No activity for " + intent);
            if (remoteResult != 0) {
                AmClient.activityResult(remoteResult, Activity.RESULT_CANCELED, null);
            }
            return;
        }
        ActivityInfo info = found.get(0).activityInfo;
        task.mNextRemoteResult = remoteResult;
        task.mNextRemoteCaller = caller;
        task.launch(null, new Intent[] {intent}, new ActivityInfo[] {info}, -1);
        task.activate();
    }

    /**
     * Starts this app's activity {@code intent} in this process, its result going to
     * {@code result} (its code and data, on the main thread) instead of an Activity: what
     * autofill's session host starts for the service's authentication. Any thread; false when
     * no activity of this process takes the intent.
     */
    public static boolean startForCallback(Intent intent,
            java.util.function.BiConsumer<Integer, Intent> result) {
        return Launcher.startForCallback(intent, result);
    }

    /** Main thread: {@link #startForCallback} joining the running task. */
    static void startForCallback(Intent intent, ActivityInfo info,
            java.util.function.BiConsumer<Integer, Intent> result) {
        ActivityTask task = sCurrent;
        task.mNextResultCallback = result;
        task.launch(null, new Intent[] {intent}, new ActivityInfo[] {info}, -1);
        task.activate();
    }

    public static void startActivities(Activity caller, Intent[] intents, int requestCode) {
        startActivities(caller, intents, requestCode, null);
    }

    /** With {@code options}, an {@code ActivityOptions} bundle or null. */
    public static void startActivities(Activity caller, Intent[] intents, int requestCode,
            android.os.Bundle options) {
        if (intents.length > 0 && intents[intents.length - 1] != null
                && !BackgroundStarts.mayStart(intents[intents.length - 1])) {
            // Blocked as an app in the background (BackgroundStarts): nothing starts.
            if (requestCode >= 0 && caller != null) {
                postResult(caller, requestCode, Activity.RESULT_CANCELED, null);
            }
            return;
        }
        ActivityTask task = sCurrent;
        if (task == null) {
            // A process started in the background (for a service or provider of it).
            Launcher.startWithoutTask(intents);
            return;
        }
        if (task.mEnded) {
            // The app outlived its task (an overlay window kept it): a new task, as for a
            // later launch.
            Launcher.startNewTask(intents[intents.length - 1]);
            return;
        }
        task.start(caller, intents, requestCode, options);
    }

    /**
     * {@code Activity.setRequestedOrientation}: when {@code activity} is the one the window
     * shows, the window may turn to the new orientation (its size mode decides).
     */
    public static void orientationRequested(Activity activity) {
        ActivityTask task = sCurrent;
        Launcher top = task != null ? task.top() : null;
        if (top != null && top.activity() == activity) {
            top.applyShape(false);
        }
    }

    /** Whether an Activity of the task is resumed (the app is in the foreground). */
    public static boolean hasResumed() {
        ActivityTask task = sCurrent;
        return task != null && task.resumed() != null;
    }

    /** {@code Activity.isTaskRoot()}: whether {@code activity} is the bottom of the task. */
    public static boolean isTaskRoot(Activity activity) {
        ActivityTask task = sCurrent;
        return task != null && !task.mStack.isEmpty()
                && task.mStack.get(0).activity() == activity;
    }

    /**
     * {@code Activity.moveTaskToBack(nonRoot)}: as on Android, refused (false) only when
     * {@code nonRoot} is false and {@code activity} is not the task's root. The task goes to
     * the back as its window minimizing (closing where the compositor can't minimize: see
     * the display's {@code minimize}); the Activities stay as they are. Any thread may ask, as
     * on Android (Unity games do from their own thread); the window is the main thread's.
     */
    public static boolean moveTaskToBack(Activity activity, boolean nonRoot) {
        ActivityTask task = sCurrent;
        if (task == null || task.indexOf(activity) < 0 || (!nonRoot && !isTaskRoot(activity))) {
            return false;
        }
        final droiduin.display.Window window = task.mWindow;
        if (window != null) {
            task.mMain.post(new Runnable() {
                @Override
                public void run() {
                    window.minimize();
                }
            });
        }
        return true;
    }

    /** {@code Activity.finishAffinity()}: finishes {@code activity} and those below it. */
    public static void finishAffinity(final Activity activity) {
        final ActivityTask task = sCurrent;
        task.mMain.post(new Runnable() {
            @Override
            public void run() {
                int i = task.indexOf(activity);
                if (i >= 0) {
                    task.finish(reversed(task.mStack.subList(0, i + 1)), task.mStack.get(i),
                            false);
                }
            }
        });
    }

    /**
     * {@code Activity.finishAndRemoveTask()}: finishes every Activity; when that ends the task,
     * its services see it removed ({@link Services#taskRemoved}). Launches the app made just
     * before stay: on Android those may go to a task of their own.
     */
    public static void finishTask(final Activity activity) {
        final ActivityTask task = sCurrent;
        task.mMain.post(new Runnable() {
            @Override
            public void run() {
                int i = task.indexOf(activity);
                task.finish(reversed(task.mStack), i >= 0 ? task.mStack.get(i) : null, true);
            }
        });
    }

    /**
     * The window was closed: the task is removed, as the user removing it from Android's
     * recents. Every Activity finishes (top first, each {@code onPause}/{@code onStop}/
     * {@code onDestroy}; {@code self}, if one, passes its own result), launches posted and not
     * yet run are dropped and so is any start from now on (an Activity starting another from
     * its teardown would otherwise keep the window open), then the task ends. Main thread.
     */
    private void removeTask(Launcher self) {
        if (!mRemoving) {
            android.util.Log.i("ActivityTask", "Removing the task: finishing " + mStack.size()
                    + (mStack.size() == 1 ? " activity" : " activities"));
        }
        mRemoving = true;
        if (mStack.isEmpty()) {
            // Closed again after the task ended (the loop is quitting), or between a trampoline
            // finishing and its launch: end now.
            end(true);
            return;
        }
        finish(reversed(mStack), self, true);
    }

    /** {@code Activity.finishActivity(requestCode)}: finishes what it started for a result. */
    public static void finishActivity(final Activity caller, final int requestCode) {
        final ActivityTask task = sCurrent;
        task.mMain.post(new Runnable() {
            @Override
            public void run() {
                ArrayList<Launcher> started = new ArrayList<>();
                for (int i = task.mStack.size() - 1; i >= 0; i--) {
                    Launcher r = task.mStack.get(i);
                    if (r.mResultTo != null && r.mResultTo.activity() == caller
                            && r.mRequestCode == requestCode) {
                        started.add(r);
                    }
                }
                task.finish(started, null, false);
            }
        });
    }

    /**
     * {@code Activity.navigateUpTo}, as Android's {@code Task.navigateUpTo}: if an Activity of
     * {@code upIntent}'s class is below {@code activity}, the Activities above it finish and it
     * gets the intent as a {@code FLAG_ACTIVITY_CLEAR_TOP} start (a {@code standard} one is
     * created again); otherwise only {@code activity} finishes. Returns whether it was found.
     */
    public static boolean navigateUpTo(Activity activity, Intent upIntent) {
        final ActivityTask task = sCurrent;
        final ComponentName dest = upIntent.getComponent();
        boolean found = false;
        if (task != null && dest != null && task.mPackageName.equals(dest.getPackageName())) {
            for (int i = task.indexOf(activity) - 1; i >= 0 && !found; i--) {
                found = task.mStack.get(i).mInfo.name.equals(dest.getClassName());
            }
        }
        if (!found) {
            activity.finish();
            return false;
        }
        task.start(activity,
                new Intent[] {new Intent(upIntent).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)}, -1, null);
        return true;
    }

    /**
     * {@code Activity.setTranslucent}: {@code activity} lets the one below show, or no longer
     * does; applied from the loop.
     */
    public static void setTranslucent(final Activity activity, final boolean translucent) {
        final ActivityTask task = sCurrent;
        if (task == null) {
            return;
        }
        task.mMain.post(new Runnable() {
            @Override
            public void run() {
                int i = task.indexOf(activity);
                if (i >= 0) {
                    task.mStack.get(i).mTranslucent = translucent;
                    if (activity.getWindow() instanceof droiduin.view.PhoneWindow w) {
                        w.setTranslucent(translucent);
                    }
                    task.updateVisibility(null);
                }
            }
        });
    }

    /** The task's affinity: its root Activity's, or null without one. */
    public static String taskAffinity() {
        final ActivityTask task = sCurrent;
        return task == null || task.mStack.isEmpty() ? null : task.mStack.get(0).mInfo.taskAffinity;
    }

    // ---- starting ----

    private void start(final Activity caller, Intent[] intents, final int requestCode,
            final android.os.Bundle options) {
        final int n = intents.length;
        if (n == 0) {
            throw new IllegalArgumentException("No intents");
        }
        if (mRemoving) {
            android.util.Log.w("ActivityTask", "Not starting " + intents[n - 1]
                    + ": the task is being removed");
            return;
        }
        final Intent[] resolved = new Intent[n];
        final ActivityInfo[] infos = new ActivityInfo[n];
        for (int i = 0; i < n; i++) {
            if (intents[i] == null) {
                throw new IllegalArgumentException("null intent at " + i);
            }
            Intent intent = new Intent(intents[i]);
            if (Intent.ACTION_CHOOSER.equals(intent.getAction())) {
                Intent target = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
                if (target != null) {
                    intent = new Intent(target);
                    if (n == 1 && !droiduin.explore.Explorer.ENABLED
                            && HostIntents.start(intent, mPackageName)) {
                        if (requestCode >= 0 && caller != null) {
                            postResult(caller, requestCode, Activity.RESULT_CANCELED, null);
                        }
                        return;
                    }
                }
            }
            if (HostIntents.standsIn(intent.getComponent())) {
                // What resolveActivity reported (Android's resolver, its Settings app), started
                // by name: the intent's action and data decide, as in those activities.
                intent.setComponent(null);
            }
            List<ResolveInfo> found = n == 1 && DocumentPicker.overridesApp(intent) ? List.of()
                    : mPackageManager.queryOwn(intent, PackageManager.MATCH_DEFAULT_ONLY);
            if (n == 1 && !droiduin.explore.Explorer.ENABLED
                    && ApplicationPackageManager.ambiguous(found)) {
                choose(caller, intent, found, requestCode, options);
                return;
            }
            if (!found.isEmpty()) {
                infos[i] = found.get(0).activityInfo;
                resolved[i] = intent.setComponent(new ComponentName(mPackageName,
                        infos[i].name));
                continue;
            }
            ComponentName component = intent.getComponent();
            // The explorer keeps the app in its process: what would leave it is recorded.
            final boolean blocked = n == 1 && droiduin.explore.Explorer.blocksExternal(intents[i]);
            // Another app's launch (its launcher activity, or MAIN for its package) starts it.
            String other = component != null ? component.getPackageName() : intent.getPackage();
            ComponentName launcher = blocked || n != 1 || other == null
                    ? null : mPackageManager.otherLauncher(other);
            if (launcher != null && (component != null ? launcher.equals(component)
                    : Intent.ACTION_MAIN.equals(intent.getAction()))) {
                HostIntents.launch(other);
                if (requestCode >= 0 && caller != null) {
                    postResult(caller, requestCode, Activity.RESULT_CANCELED, null);
                }
                return;
            }
            if (!blocked && n == 1 && AccountChooser.handles(intent)) {
                AccountChooser.start(intent, caller, requestCode);
                return;
            }
            // Consent asked outside the app: VpnService.prepare's confirmation (Droiduin's
            // dialog), and screen capture's, declined at once (no capture here). Android's
            // are dialog activities over the caller: it pauses meanwhile.
            final boolean vpn = android.net.VpnService.isConfirmation(intent);
            if (!blocked && n == 1 && (vpn || android.media.projection.MediaProjectionManager
                    .isConsent(intent))) {
                final Outside outside = startOutside(caller, requestCode, false);
                Thread t = new Thread(() -> {
                    boolean agreed = vpn && android.net.VpnService.confirm();
                    outside.finish(agreed ? Activity.RESULT_OK : Activity.RESULT_CANCELED, null);
                }, "Consent");
                t.setDaemon(true);
                t.start();
                return;
            }
            if (!blocked && n == 1 && AutofillServices.handles(intent)) {
                AutofillServices.start(intent, caller, requestCode);
                return;
            }
            if (!blocked && n == 1 && droiduin.credentials.CredentialProviders.handles(intent)) {
                droiduin.credentials.CredentialProviders.start(intent, caller, requestCode);
                return;
            }
            // The desktop's browser is no app: its activity is the host's (HostIntents).
            boolean browser = HostBrowser.isActivity(component);
            if (component != null && !browser && !blocked && n == 1
                    && RemoteActivities.start(caller, intent, requestCode)) {
                return;
            }
            if (component != null && !browser && !blocked) {
                throw new ActivityNotFoundException("Unable to find explicit activity class {"
                        + component.flattenToShortString()
                        + "}; have you declared this activity in your AndroidManifest.xml?");
            }
            if (!blocked && n == 1 && MediaWrites.handlesRequest(intent)) {
                int result = MediaWrites.runRequest(intent);
                if (requestCode >= 0 && caller != null) {
                    postResult(caller, requestCode, result, null);
                }
                return;
            }
            if (!blocked && n == 1 && Uninstaller.handles(intent)) {
                Launcher top = top();
                Activity host = caller != null ? caller : top != null ? top.activity() : null;
                if (host != null) {
                    Uninstaller.start(intent, host, caller, requestCode);
                } else {
                    android.util.Log.w("ActivityTask", "No window to ask in for " + intent);
                }
                return;
            }
            Installer.checkFileUri(intent);
            if (!blocked && n == 1 && Installer.handles(intent)) {
                Installer.start(intent, caller, requestCode);
                return;
            }
            if (!blocked && n == 1 && DocumentPicker.handles(intent)) {
                DocumentPicker.start(intent, caller, requestCode);
                return;
            }
            if (!blocked && n == 1 && TtsIntents.handles(intent)) {
                TtsIntents.start(intent, caller, requestCode);
                return;
            }
            // A web link opens in another app approved for its host (App Links: the broker
            // decides), else in the browser.
            if (!blocked && n == 1 && webLinkForOthers(intent)
                    && RemoteActivities.start(caller, intent, requestCode)) {
                return;
            }
            if (blocked || n == 1 && HostIntents.start(intent, mPackageName)) {
                if (requestCode >= 0 && caller != null) {
                    postResult(caller, requestCode, Activity.RESULT_CANCELED, null);
                }
                return;
            }
            if (n == 1 && RemoteActivities.start(caller, intent, requestCode)) {
                return;
            }
            throw new ActivityNotFoundException("No Activity found to handle " + intent);
        }
        int process = Processes.indexOf(infos[n - 1].processName);
        if (process != Processes.index()) {
            // For a result: through droiduin-system, as another app's activity, whose result
            // comes back the same way (envelopes carry none).
            if (requestCode >= 0 && caller != null && n == 1
                    && RemoteActivities.start(caller, resolved[0], requestCode)) {
                return;
            }
            if (requestCode >= 0) {
                android.util.Log.w("ActivityTask", "No result from another process for "
                        + resolved[n - 1]);
            }
            Processes.startActivities(process, resolved, takeActivationToken());
            return;
        }
        mPendingLaunches++;
        mMain.post(new Runnable() {
            @Override
            public void run() {
                mPendingLaunches--;
                if (mRemoving) {
                    android.util.Log.w("ActivityTask", "Not starting " + resolved[n - 1]
                            + ": the task is being removed");
                    if (mStack.isEmpty() && mPendingLaunches == 0) {
                        end(true);
                    }
                    return;
                }
                mNextOptions = options;
                launch(caller, resolved, infos, requestCode);
                // Unused when a running activity took the intent.
                mNextOptions = null;
                // Started from input in another window, a notification action or a later
                // launch: ask for focus (a no-op while the window has it).
                activate();
            }
        });
    }

    /**
     * Android's resolver over {@code caller} for {@code intent}, which several of the app's
     * activities ({@code found}, best first) take alike: Droiduin's dialog
     * ({@link HostIntents#choose}) asks which, and the one picked starts as if named, for
     * {@code caller}'s result. The caller pauses under the dialog, as under ResolverActivity;
     * dismissed, it gets {@code RESULT_CANCELED}. ("Always" isn't offered: nothing remembers
     * a preferred activity.)
     */
    private void choose(Activity caller, Intent intent, List<ResolveInfo> found,
            int requestCode, android.os.Bundle options) {
        String[] labels = new String[found.size()];
        java.util.Set<String> seen = new java.util.HashSet<>();
        boolean twice = false;
        for (int i = 0; i < labels.length; i++) {
            CharSequence label = found.get(i).loadLabel(mPackageManager);
            labels[i] = label != null ? label.toString() : found.get(i).activityInfo.name;
            twice |= !seen.add(labels[i]);
        }
        if (twice) {
            // Alike labels (the app's name): each with its activity's name under it.
            for (int i = 0; i < labels.length; i++) {
                String name = found.get(i).activityInfo.name;
                labels[i] += "\n" + name.substring(name.lastIndexOf('.') + 1);
            }
        }
        final Outside outside = startOutside(caller, -1, false);
        Thread t = new Thread(() -> {
            int picked = HostIntents.choose(intent.getAction(), labels);
            outside.finish(() -> {
                if (picked >= 0 && picked < labels.length) {
                    start(caller, new Intent[] {new Intent(intent).setComponent(
                            new ComponentName(mPackageName,
                                    found.get(picked).activityInfo.name))}, requestCode,
                            options);
                } else if (requestCode >= 0 && caller != null) {
                    deliverResult(caller, requestCode, Activity.RESULT_CANCELED, null);
                }
            });
        }, "Resolver");
        t.setDaemon(true);
        t.start();
    }

    /**
     * Whether {@code intent} is a web link ({@code VIEW} of {@code http} or {@code https})
     * that another installed app may take: implicit, or for another app's package. The
     * broker opens one for no package only in an app verified (or chosen by the user) for
     * its host, as Android 12+ does; one for a package in that package, as on Android.
     */
    private boolean webLinkForOthers(Intent intent) {
        String scheme = intent.getScheme();
        String pkg = intent.getPackage();
        return intent.getComponent() == null && Intent.ACTION_VIEW.equals(intent.getAction())
                && ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                && (pkg == null || !pkg.equals(HostBrowser.PACKAGE) && !pkg.equals(mPackageName));
    }

    /**
     * Gives {@code caller} the result of what it started for {@code requestCode} outside the
     * app (the host, the file chooser) or a result PendingIntent sent
     * ({@code Activity.createPendingResult}), from any thread: it gets
     * {@code onActivityResult} from the main loop, before it next resumes (at once if it is
     * resumed). Nothing happens once it has finished.
     */
    public static void postResult(final Activity caller, final int requestCode, final int resultCode,
            final Intent data) {
        final ActivityTask task = sCurrent;
        if (task == null || caller == null || requestCode < 0) {
            return;
        }
        task.mMain.post(new Runnable() {
            @Override
            public void run() {
                task.deliverResult(caller, requestCode, resultCode, data);
            }
        });
    }

    /**
     * Something outside the app (Droiduin's dialog, in a process of its own) stands in for the
     * activity Android starts over the task for {@code caller}'s intent: a dialog activity
     * (VPN consent, the account chooser, the permission dialog) or, {@code opaque}, a
     * full-screen one (Settings' autofill service picker, DocumentsUI). As under that
     * activity, {@code caller} (null: the resumed Activity) pauses and, {@code opaque}, stops
     * too (its state saved; apps watching the process lifecycle see it go to the background),
     * from the main loop. {@link Outside#finish} ends it. Any thread.
     */
    public static Outside startOutside(Activity caller, int requestCode, boolean opaque) {
        final ActivityTask task = sCurrent;
        final Outside outside = new Outside(task, caller, requestCode, opaque);
        if (task != null) {
            task.mMain.post(() -> task.cover(outside));
        }
        return outside;
    }

    /** A stand-in outside the app for an activity over the task ({@link #startOutside}). */
    public static final class Outside {
        private final ActivityTask mTask;
        private final Activity mCaller;
        private final int mRequestCode;
        private final boolean mOpaque;
        /** The record it covers, once covered (main thread). */
        private Launcher mRecord;
        private final java.util.concurrent.atomic.AtomicBoolean mFinished =
                new java.util.concurrent.atomic.AtomicBoolean();

        private Outside(ActivityTask task, Activity caller, int requestCode, boolean opaque) {
            mTask = task;
            mCaller = caller;
            mRequestCode = requestCode;
            mOpaque = opaque;
        }

        /**
         * It ended with {@code resultCode} and {@code data}, as Android's activity finishing:
         * from the main loop, the caller gets them in {@code onActivityResult} (when it asked
         * for a result), after {@code onRestart}/{@code onStart} and before
         * {@code onResume}, and the window asks for focus again. Any thread; once.
         */
        public void finish(int resultCode, Intent data) {
            final ActivityTask task = mTask;
            if (task != null && mFinished.compareAndSet(false, true)) {
                task.mMain.post(() -> task.uncover(this, resultCode, data, null));
            }
        }

        /**
         * {@link #finish(int, Intent)} for a result Android delivers otherwise than
         * {@code onActivityResult} ({@code onRequestPermissionsResult}): {@code delivery}
         * runs on the main loop in the result's place, before {@code onResume}.
         */
        public void finish(Runnable delivery) {
            final ActivityTask task = mTask;
            if (task == null) {
                delivery.run();
            } else if (mFinished.compareAndSet(false, true)) {
                task.mMain.post(() -> task.uncover(this, 0, null, delivery));
            }
        }
    }

    private void cover(Outside o) {
        Launcher r = o.mCaller != null ? recordOf(o.mCaller) : resumed();
        if (r == null || !r.isActive() || mRemoving) {
            return;
        }
        o.mRecord = r;
        mOutside.add(o);
        r.pause();
        if (o.mOpaque) {
            r.stop();
        }
    }

    private void uncover(Outside o, int resultCode, Intent data, Runnable delivery) {
        mOutside.remove(o);
        Launcher r = o.mRecord;
        if (r == null || !mStack.contains(r)) {
            // Nothing was covered (the caller had gone, or none was resumed), or it is gone.
            if (delivery != null) {
                delivery.run();
            } else if (r == null && o.mCaller != null && o.mRequestCode >= 0) {
                deliverResult(o.mCaller, o.mRequestCode, resultCode, data);
            }
            return;
        }
        if (delivery != null) {
            r.addResult(delivery);
        } else if (o.mCaller != null && o.mRequestCode >= 0) {
            r.addResult(o.mRequestCode, resultCode, data);
        }
        if (r.isResumed()) {
            r.pause();
            r.resume();
        } else if (r == top()) {
            if (!mHidden && !mRemoving) {
                resumeTop(r);
                activate();
            }
        } else {
            updateVisibility(null);
        }
    }

    /** What outside the app covers {@code r} (an opaque one first), or null. */
    private Outside coverOf(Launcher r) {
        Outside found = null;
        for (Outside o : mOutside) {
            if (o.mRecord == r && (found == null || o.mOpaque)) {
                found = o;
            }
        }
        return found;
    }

    /**
     * Resumes {@code top}, the task's top record, unless something outside the app still
     * covers it ({@link #startOutside}): then it is only started again under a dialog, and
     * stays stopped under a full-screen one.
     */
    private void resumeTop(Launcher top) {
        Outside o = coverOf(top);
        if (o == null) {
            top.resume();
        } else if (!o.mOpaque) {
            top.restart();
        }
    }

    private void deliverResult(Activity caller, int requestCode, int resultCode, Intent data) {
        int i = indexOf(caller);
        if (i < 0) {
            return;
        }
        Launcher r = mStack.get(i);
        r.addResult(requestCode, resultCode, data);
        if (r.isResumed()) {
            r.pause();
            r.resume();
        }
    }

    private void launch(Activity caller, Intent[] intents, ActivityInfo[] infos,
            int requestCode) {
        Launcher prev = resumed();
        int from = caller != null ? indexOf(caller) : -1;
        Launcher resultTo = requestCode >= 0 && from >= 0 ? mStack.get(from) : null;
        // Finished here, torn down once the new top resumed; top first.
        ArrayList<Launcher> removed = new ArrayList<>();
        int last = intents.length - 1;
        Intent intent = intents[last];
        ActivityInfo info = infos[last];
        int flags = intents[0].getFlags();
        if ((flags & Intent.FLAG_ACTIVITY_NEW_TASK) != 0
                && (flags & Intent.FLAG_ACTIVITY_CLEAR_TASK) != 0) {
            for (Launcher r : reversed(mStack)) {
                remove(r, false);
                removed.add(r);
            }
        } else if (last == 0) {
            flags = intent.getFlags();
            int mode = info.launchMode;
            boolean singleTop = mode == ActivityInfo.LAUNCH_SINGLE_TOP
                    || (flags & Intent.FLAG_ACTIVITY_SINGLE_TOP) != 0;
            boolean clearTop = mode == ActivityInfo.LAUNCH_SINGLE_TASK
                    || mode == ActivityInfo.LAUNCH_SINGLE_INSTANCE
                    || (flags & Intent.FLAG_ACTIVITY_CLEAR_TOP) != 0;
            Launcher top = top();
            Launcher existing = clearTop ? find(info.name) : null;
            if (existing != null) {
                for (int i = mStack.size() - 1; mStack.get(i) != existing; i--) {
                    Launcher r = mStack.get(i);
                    remove(r, false);
                    removed.add(r);
                }
                if (mode != ActivityInfo.LAUNCH_MULTIPLE || singleTop) {
                    if (prev != null && prev != existing) {
                        prev.pause();
                    }
                    existing.addNewIntent(intent);
                    if (existing == prev) {
                        existing.pause();
                    }
                    existing.resume();
                    updateVisibility(removed);
                    destroy(removed);
                    return;
                }
                remove(existing, false);
                removed.add(existing);
            } else if (singleTop && top != null && top.isActive()
                    && info.name.equals(top.mInfo.name)) {
                top.pause();
                top.addNewIntent(intent);
                top.resume();
                return;
            }
        }
        // Activity Embedding: where the new activity goes (TaskLayout). A resumed activity it
        // goes beside stays resumed, as an Android activity in another TaskFragment does.
        IBinder token = new android.os.Binder();
        Rect bounds = placeNew(caller, intent, info, token);
        if (prev != null && !(bounds != null
                && !Rect.intersects(prev.boundsIn(taskBounds()), bounds))) {
            prev.pause();
        }
        Launcher template = prev != null ? prev : !removed.isEmpty() ? removed.get(0)
                : top() != null ? top() : mTemplate;
        for (int i = 0; i < last; i++) {
            mStack.add(template.create(infos[i], intents[i], null, -1));
        }
        Launcher record = template.create(info, intent, resultTo, requestCode);
        record.mRemoteResult = mNextRemoteResult;
        record.mRemoteCaller = mNextRemoteCaller;
        record.mResultCallback = mNextResultCallback;
        record.mOptions = mNextOptions;
        mNextOptions = null;
        mNextRemoteResult = 0;
        mNextRemoteCaller = null;
        record.mToken = token;
        record.setBounds(bounds, true);
        mNextResultCallback = null;
        mStack.add(record);
        record.launchOrThrow();
        if (record.isResumed()) {
            updateVisibility(removed);
        }
        destroy(removed);
    }

    // ---- finishing ----

    /** Finishes {@code record}: its own {@code finish()}, run from the loop. */
    void finish(Launcher record) {
        ArrayList<Launcher> one = new ArrayList<>(1);
        one.add(record);
        finish(one, record, false);
    }

    /**
     * Finishes {@code records} (top first). {@code self}, if one of them, called finish and
     * passes its result; the others pass RESULT_CANCELED. If the top changes, the new top
     * resumes before the finished ones stop; if none is left, the task ends
     * ({@code removeTask}: as removed, see {@link #end}).
     */
    private void finish(List<Launcher> records, Launcher self, boolean removeTask) {
        Launcher oldTop = top();
        if (removeTask && !mStack.isEmpty()) {
            mRootIntent = mStack.get(0).rootIntent();
        }
        for (Launcher r : records) {
            if (mStack.contains(r)) {
                remove(r, r == self);
            }
        }
        if (mStack.isEmpty()) {
            destroy(records);
            // An Activity that started another and finished (a trampoline): the task goes on,
            // unless it is being removed.
            if (mPendingLaunches == 0 || mRemoving) {
                end(removeTask || mRemoving);
            }
            return;
        }
        Launcher newTop = top();
        if (newTop != oldTop) {
            if (oldTop != null) {
                oldTop.pause();
            }
            resumeTop(newTop);
        }
        ArrayList<Launcher> removed = new ArrayList<>(records);
        updateVisibility(removed);
        destroy(removed);
    }

    /**
     * Takes {@code record} off the stack and queues its result for its caller (here, or in
     * another app: {@link Launcher#mRemoteResult}).
     */
    private void remove(Launcher record, boolean ownResult) {
        mStack.remove(record);
        TaskLayout.Organizer organizer = TaskLayout.organizer();
        if (organizer != null) {
            // Its split partner may take its place or finish with it (TaskLayout); the caller
            // updates what shows.
            mLayoutBatch++;
            try {
                organizer.onActivityRemoved(record.mToken);
            } catch (RuntimeException e) {
                android.util.Log.e("ActivityTask", "Activity embedding failed", e);
            } finally {
                mLayoutBatch--;
            }
        }
        if (record.mResultCallback != null) {
            Activity activity = record.activity();
            Intent[] data = new Intent[1];
            int code = ownResult && activity != null ? AppAccess.get().result(activity, data)
                    : Activity.RESULT_CANCELED;
            java.util.function.BiConsumer<Integer, Intent> callback = record.mResultCallback;
            record.mResultCallback = null;
            mMain.post(() -> callback.accept(code, data[0]));
            return;
        }
        if (record.mRemoteResult != 0) {
            Activity activity = record.activity();
            Intent[] data = new Intent[1];
            int code = ownResult && activity != null ? AppAccess.get().result(activity, data)
                    : Activity.RESULT_CANCELED;
            AmClient.activityResult(record.mRemoteResult, code, data[0]);
            record.mRemoteResult = 0;
            return;
        }
        Launcher to = record.mResultTo;
        if (to == null || record.mRequestCode < 0 || !mStack.contains(to)) {
            return;
        }
        Activity activity = record.activity();
        if (ownResult && activity != null) {
            Intent[] data = new Intent[1];
            int code = AppAccess.get().result(activity, data);
            to.addResult(record.mRequestCode, code, data[0]);
        } else {
            to.addResult(record.mRequestCode, Activity.RESULT_CANCELED, null);
        }
    }

    private static void destroy(List<Launcher> records) {
        for (Launcher r : records) {
            r.destroy();
        }
    }

    /**
     * The last Activity is gone: close the window and end the main loop once its queue goes
     * idle (after the overlay windows still shown close), so the app's last posts (from
     * onDestroy, coroutine dispatches) still run. An app
     * that keeps the queue busy is cut off after {@link #END_DEADLINE_MS}. {@code removed}:
     * the task was removed, which its started services hear first
     * ({@link Services#taskRemoved}). Once only.
     */
    private void end(boolean removed) {
        if (mEnded) {
            return;
        }
        mEnded = true;
        BackgroundStarts.update(false);
        if (removed) {
            Services.taskRemoved(mRootIntent);
        }
        if (mWindow != null) {
            mWindow.close();
        }
        if (sCurrent == this && Processes.isMainProcess() && !AppThread.attached()
                && Services.hasForeground()) {
            // A foreground service keeps the process, as Android keeps a removed task's
            // process with one (ActivityTaskSupervisor.killTaskProcessesIfPossible): it runs
            // on attached, so it ends once idle.
            AppThread.attach();
        }
        if (AppThread.attached()) {
            // The process hosts components for other apps: it ends once idle (AppThread),
            // and a later activity start opens a new task.
            if (sCurrent == this) {
                sCurrent = null;
            }
            AppThread.idle();
            // A restricted app's processes end once its windows are gone (the supervisor),
            // overlay windows included.
            droiduin.display.Window.afterOverlays(new Runnable() {
                @Override
                public void run() {
                    Processes.task(false);
                }
            });
            return;
        }
        AppThread.exiting();
        final Runnable quit = new Runnable() {
            @Override
            public void run() {
                mMainLooper.quitSafely();
            }
        };
        // An overlay window still shown keeps the app until it closes.
        droiduin.display.Window.afterOverlays(new Runnable() {
            @Override
            public void run() {
                Processes.task(false);
                mMainLooper.getQueue().addIdleHandler(new MessageQueue.IdleHandler() {
                    @Override
                    public boolean queueIdle() {
                        quit.run();
                        return false;
                    }
                });
                mMain.postDelayed(quit, END_DEADLINE_MS);
            }
        });
    }

    // ---- visibility ----

    /**
     * How long the window stays hidden before its Activities stop, so a hide that ends at
     * once (a window moving between outputs) changes nothing.
     */
    private static final long HIDE_DELAY_MS = 500;
    /** How often a window kept for media checks that the app still plays. */
    private static final long MEDIA_CHECK_MS = 1000;
    /**
     * How long media stays stopped, past {@link droiduin.media.Playback#PLAYING_MS}, before a
     * window kept for it stops its Activities, so a track change or a short stall doesn't.
     */
    private static final long MEDIA_GRACE_MS = 3000;

    /** The window was hidden or shown again (see {@link droiduin.display.Window#isVisible}). */
    private void visibilityChanged() {
        BackgroundStarts.update(mWindow.isVisible());
        mMain.removeCallbacks(mHide);
        mKeptForMedia = false;
        if (!mWindow.isVisible()) {
            mMain.postDelayed(mHide, HIDE_DELAY_MS);
        } else if (mHidden) {
            show();
        }
    }

    /**
     * The window is hidden: as for an app in the background on Android, the resumed Activity
     * pauses, then the visible ones stop ({@code onStop}, state saved). Their timers and
     * threads go on; frames stop with the window's frame callbacks.
     *
     * <p>Not while the app plays media ({@link droiduin.media.Playback}): desktop users keep
     * music and videos playing in hidden windows, so the Activities keep running (paused when
     * the window lost focus) and their SurfaceViews stay, while drawing still waits for frames
     * nobody sees. Once the media has stopped for {@link #MEDIA_GRACE_MS}, they stop.
     */
    private void hide() {
        if (mHidden || mEnded || mRemoving || mWindow.isVisible() || mStack.isEmpty()) {
            return;
        }
        long quiet = droiduin.media.Playback.quietMillis();
        long limit = droiduin.media.Playback.PLAYING_MS + (mKeptForMedia ? MEDIA_GRACE_MS : 0);
        if (quiet < limit) {
            if (!mKeptForMedia) {
                android.util.Log.i("ActivityTask",
                        "Window hidden: media playing, the activities keep running");
                mKeptForMedia = true;
            }
            mMain.postDelayed(mHide, MEDIA_CHECK_MS);
            return;
        }
        mKeptForMedia = false;
        mHidden = true;
        if (droiduin.graphics.FrameStats.ENABLED) {
            droiduin.graphics.FrameStats.mark(); // benchmarks: the hidden window's work
        }
        int[] shown = visibility();
        android.util.Log.i("ActivityTask", "Window hidden: stopping the visible activities");
        for (int i = mStack.size() - 1; i >= 0; i--) {
            if (shown[i] != HIDDEN) {
                mStack.get(i).pause();
            }
        }
        for (int i = mStack.size() - 1; i >= 0; i--) {
            if (shown[i] != HIDDEN) {
                mStack.get(i).stop();
            }
        }
        // The process shows no UI now (dialogs and popups are on the task's window).
        ArrayList<Activity> created = new ArrayList<>();
        for (int i = 0; i < mStack.size(); i++) {
            Activity activity = mStack.get(i).activity();
            if (activity != null) {
                created.add(activity);
            }
        }
        MemoryTrim.uiHidden(created);
    }

    /** Shown again after {@link #hide}: the visible Activities restart, the top resumes. */
    private void show() {
        mHidden = false;
        if (mEnded || mRemoving || mStack.isEmpty()) {
            return;
        }
        if (droiduin.graphics.FrameStats.ENABLED) {
            droiduin.graphics.FrameStats.mark(); // benchmarks: from here to the first frame
        }
        android.util.Log.i("ActivityTask", "Window shown: restarting the visible activities");
        MemoryTrim.shown();
        int[] shown = visibility();
        for (int i = 0; i < mStack.size() - 1; i++) {
            if (shown[i] == FRONT) {
                mStack.get(i).resumeBeside();
            } else if (shown[i] == SHOWN) {
                mStack.get(i).restart();
            }
        }
        resumeTop(top());
    }

    /** A record nothing shows of: covered by the opaque ones above it. */
    private static final int HIDDEN = 0;
    /** A record that shows, but under one above it (a translucent one): paused. */
    private static final int SHOWN = 1;
    /** A record no other one overlaps (the top, or one beside it): resumed. */
    private static final int FRONT = 2;

    /**
     * What each record shows ({@link #HIDDEN}, {@link #SHOWN}, {@link #FRONT}), from the top
     * down: each covers its bounds in the task window ({@link TaskLayout}), and opaque ones
     * hide what they cover. The top is always {@link #FRONT}.
     */
    private int[] visibility() {
        int n = mStack.size();
        int[] shown = new int[n];
        Rect task = taskBounds();
        Rect bounds = new Rect();
        Region opaque = new Region();
        Region above = new Region();
        Region rest = new Region();
        for (int i = n - 1; i >= 0; i--) {
            Launcher r = mStack.get(i);
            bounds.set(r.boundsIn(task));
            rest.set(bounds);
            rest.op(opaque, Region.Op.DIFFERENCE);
            if (i < n - 1 && (rest.isEmpty() || bounds.isEmpty())) {
                shown[i] = HIDDEN;
                continue;
            }
            rest.set(bounds);
            rest.op(above, Region.Op.INTERSECT);
            shown[i] = rest.isEmpty() ? FRONT : SHOWN;
            above.op(bounds, Region.Op.UNION);
            if (!r.isTranslucent()) {
                opaque.op(bounds, Region.Op.UNION);
            }
        }
        return shown;
    }

    /**
     * After the top or the layout changed: records beside the top are resumed (restarted
     * first if stopped); records under a translucent one are restarted if stopped and paused
     * if resumed; covered ones are stopped, or, {@code noHistory}, taken off the stack and
     * added to {@code removed} (null: they are only stopped) for the caller to tear down.
     * Then the window roots are restacked.
     */
    private void updateVisibility(List<Launcher> removed) {
        int[] shown = visibility();
        for (int i = mStack.size() - 2; i >= 0; i--) {
            Launcher r = mStack.get(i);
            if (shown[i] == FRONT && !mHidden) {
                r.resumeBeside();
            } else if (shown[i] != HIDDEN) {
                if (!mHidden) {
                    r.restart();
                }
                r.pause();
            } else if (removed != null && r.isNoHistory() && r.isActive()) {
                remove(r, false);
                removed.add(r);
            } else {
                r.pause();
                r.stop();
            }
        }
        restack();
    }

    /**
     * Draws each visible record's window root, in its bounds, over the ones below it: the
     * lowest visible root on its own, each one above with the previous visible one as its
     * underlay. The top's root is the window's.
     */
    void restack() {
        int[] shown = visibility();
        droiduin.view.ViewRoot under = null;
        for (int i = 0; i < mStack.size(); i++) {
            Launcher r = mStack.get(i);
            droiduin.view.ViewRoot root = r.root();
            if (root == null) {
                continue;
            }
            root.setEmbeddedBounds(r.bounds());
            if (shown[i] == HIDDEN) {
                root.setUnderlay(null);
                continue;
            }
            root.setUnderlay(under);
            under = root;
        }
        Launcher top = top();
        droiduin.view.ViewRoot root = top != null ? top.root() : null;
        if (mWindow != null && root != null && top.isResumed() && !mWindow.isAttached(root)) {
            // The top was resumed already, beside the one that finished above it.
            mWindow.attach(root, closeRequest());
        }
    }

    // ---- layout (TaskLayout) ----

    /** The task window's bounds: at 0, 0, the app's window size. */
    Rect taskBounds() {
        android.util.DisplayMetrics m = mTemplate != null
                ? mTemplate.appMetrics() : null;
        return m != null ? new Rect(0, 0, m.widthPixels, m.heightPixels) : new Rect();
    }

    int foldPosture() {
        return mWindow != null ? mWindow.foldPosture() : TaskLayout.FOLD_NONE;
    }

    /**
     * The window was resized (or the fold changed): the organizer may move activities, then
     * the visible ones hear of their configuration, and visibility follows.
     */
    void taskResized() {
        layoutResized();
        int[] shown = visibility();
        for (int i = mStack.size() - 1; i >= 0; i--) {
            if (shown[i] != HIDDEN) {
                mStack.get(i).onConfigurationChanged(0);
            }
        }
        if (!mStack.isEmpty()) {
            updateVisibility(null);
        }
        TaskLayout.changed();
    }

    /**
     * The user chose another size in the title bar's size menu (or turned the Foldable
     * preview on or off), and the window took it: the app restarts at it, as Android's per-app
     * aspect ratio setting restarts an app (AOSP {@code ActivityRecord.restartProcessIfVisible}
     * for a restart that keeps the task). The organizer may move activities; every Activity is
     * then destroyed with its saved state and created again with it, none hearing of a
     * configuration change: the visible ones now, the others when they come back
     * ({@link Launcher#restartAtNewSize}).
     */
    void restartAtNewSize() {
        mRestarting = true;
        try {
            layoutResized();
        } finally {
            mRestarting = false;
        }
        int[] shown = visibility();
        for (int i = mStack.size() - 1; i >= 0; i--) {
            mStack.get(i).restartAtNewSize(shown[i] != HIDDEN && !mHidden);
        }
        if (!mStack.isEmpty()) {
            updateVisibility(null);
        }
        TaskLayout.changed();
    }

    /** The window's size changed: the organizer may move activities. */
    private void layoutResized() {
        TaskLayout.Organizer organizer = TaskLayout.organizer();
        if (organizer != null && !mStack.isEmpty()) {
            mLayoutBatch++;
            try {
                organizer.onTaskResized();
            } finally {
                mLayoutBatch--;
            }
        }
    }

    /** Where the organizer puts an activity starting from {@code caller}; null fills. */
    private Rect placeNew(Activity caller, Intent intent, ActivityInfo info, IBinder token) {
        TaskLayout.Organizer organizer = TaskLayout.organizer();
        if (organizer == null) {
            return null;
        }
        mLayoutBatch++;
        try {
            Rect bounds = organizer.onStartActivity(caller, intent, info, token);
            return bounds == null || bounds.equals(taskBounds()) ? null : bounds;
        } catch (RuntimeException e) {
            android.util.Log.e("ActivityTask", "Activity embedding failed for " + intent, e);
            return null;
        } finally {
            mLayoutBatch--;
        }
    }

    /** {@link TaskLayout#setBounds}. */
    void setBounds(Activity activity, Rect bounds) {
        int i = indexOf(activity);
        if (i < 0) {
            return;
        }
        if (bounds != null && bounds.equals(taskBounds())) {
            bounds = null;
        }
        if (mStack.get(i).setBounds(bounds, !mRestarting) && mLayoutBatch == 0) {
            updateVisibility(null);
            TaskLayout.changed();
        }
    }

    Rect boundsOf(Activity activity) {
        int i = indexOf(activity);
        Rect task = taskBounds();
        return i >= 0 ? new Rect(mStack.get(i).boundsIn(task)) : task;
    }

    boolean isEmbedded(Activity activity) {
        int i = indexOf(activity);
        return i >= 0 && mStack.get(i).bounds() != null;
    }

    IBinder tokenOf(Activity activity) {
        int i = indexOf(activity);
        return i >= 0 ? mStack.get(i).mToken : null;
    }

    Activity activityOf(IBinder token) {
        for (Launcher r : mStack) {
            if (r.mToken == token) {
                return r.activity();
            }
        }
        return null;
    }

    List<Activity> activities() {
        ArrayList<Activity> out = new ArrayList<>(mStack.size());
        for (Launcher r : mStack) {
            if (r.isActive()) {
                out.add(r.activity());
            }
        }
        return out;
    }

    // ---- lookups ----

    /** Whether {@code record} is the top of the task (or the task is empty). */
    boolean isTop(Launcher record) {
        return mStack.isEmpty() || top() == record;
    }

    private Launcher top() {
        return mStack.isEmpty() ? null : mStack.get(mStack.size() - 1);
    }

    private Launcher resumed() {
        for (int i = mStack.size() - 1; i >= 0; i--) {
            if (mStack.get(i).isResumed()) {
                return mStack.get(i);
            }
        }
        return null;
    }

    /** The topmost live record of the activity (or alias) {@code name}. */
    private Launcher find(String name) {
        for (int i = mStack.size() - 1; i >= 0; i--) {
            Launcher r = mStack.get(i);
            if (r.mInfo.name.equals(name)) {
                return r;
            }
        }
        return null;
    }

    /** The record of {@code activity}, or null. */
    private Launcher recordOf(Activity activity) {
        int i = indexOf(activity);
        return i >= 0 ? mStack.get(i) : null;
    }

    private int indexOf(Activity activity) {
        for (int i = 0; i < mStack.size(); i++) {
            if (mStack.get(i).activity() == activity) {
                return i;
            }
        }
        return -1;
    }

    private static ArrayList<Launcher> reversed(List<Launcher> list) {
        ArrayList<Launcher> out = new ArrayList<>(list);
        java.util.Collections.reverse(out);
        return out;
    }
}
