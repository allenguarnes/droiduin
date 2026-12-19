package com.example.system;

import android.accounts.AccountManager;
import android.app.Activity;
import android.app.AppOpsManager;
import android.app.Application;
import android.app.LoaderManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.appwidget.AppWidgetManager;
import android.content.AsyncTaskLoader;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.Loader;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.content.res.Configuration;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.net.wifi.WifiManager;
import android.os.AsyncTask;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Parcel;
import android.os.Process;
import android.os.StrictMode;
import android.os.UserHandle;
import android.os.UserManager;
import android.provider.Settings;
import android.transition.AutoTransition;
import android.transition.Fade;
import android.transition.Slide;
import android.transition.TransitionSet;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.LruCache;
import android.view.ContextThemeWrapper;
import android.view.Display;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowMetrics;
import android.widget.TextClock;
import android.widget.Toolbar;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;

/**
 * Runtime and system-service plumbing, one log line per area: process, HandlerThread,
 * configuration, window, jobs, inert services (device policy too), task description, editor
 * action, title, shortcuts, users, small util classes, the display (Context, DisplayManager,
 * window metrics) and settings intents (handed to the host, never thrown). Then
 * framework loaders (load, restart, destroy), then AsyncTasks, then finishes. With
 * {@code -Dsystem.crash=1} it crashes a thread through the default handler instead; with
 * {@code -Dsystem.kill=1} it logs the component state the first run left and kills its own
 * process; with {@code -Dsystem.exit=<n>} it ends its process with {@code System.exit(n)}; with
 * {@code -Dsystem.build=1} it logs
 * the device identity (Build, the hidden SystemProperties, the user agents) and finishes
 * ({@code =wait}: stays open); with {@code -Dsystem.network=1} it follows the network
 * ({@link Networks}).
 */
public class MainActivity extends Activity {
    static final String TAG = "System";

    private final Handler mHandler = new Handler(Looper.getMainLooper());

    /** Ends the process with {@code System.exit(status)}: the log names this call. */
    private static void quit(int status) {
        System.exit(status);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        getWindow().requestFeature(Window.FEATURE_ACTIVITY_TRANSITIONS);
        super.onCreate(savedInstanceState);
        if (System.getProperty("system.crash") != null) {
            crash();
            return;
        }
        if (System.getProperty("system.build") != null) {
            logIdentity();
            // "wait": stay open until the hub's change of identity stops the process.
            if (!"wait".equals(System.getProperty("system.build"))) {
                finish();
            }
            return;
        }
        if (System.getProperty("system.network") != null) {
            Networks.run(this);
            return;
        }
        if (System.getProperty("system.exit") != null) {
            quit(Integer.getInteger("system.exit"));
            return;
        }
        if (System.getProperty("system.kill") != null) {
            Log.d(TAG, "killing myself stored=" + getPackageManager().getComponentEnabledSetting(
                    new android.content.ComponentName(this, Bindings.Bound.class)));
            Process.killProcess(Process.myPid());
            Log.d(TAG, "still alive");
            return;
        }
        Log.d(TAG, "process " + Application.getProcessName() + " "
                + Process.myProcessName() + " pid=" + (Process.myPid() > 0)
                + " tid=" + (Process.myTid() > 0) + " isolated=" + Process.isIsolated()
                + " app=" + Process.isApplicationUid(Process.myUid()));
        postponeEnterTransition();
        startPostponedEnterTransition();
        Log.d(TAG, "transition running=" + isActivityTransitionRunning());
        android.widget.TextView shadow = new android.widget.TextView(this);
        shadow.setShadowLayer(2f, 1f, 3f, 0xff112233);
        shadow.setSingleLine(true);
        shadow.setLocalePreferredLineHeightForMinimumUsed(false);
        shadow.setUseBoundsForWidth(true);
        android.telephony.TelephonyManager tm = getSystemService(
                android.telephony.TelephonyManager.class);
        android.media.AudioManager.AudioPlaybackCallback playback =
                new android.media.AudioManager.AudioPlaybackCallback() {};
        android.media.AudioManager am = getSystemService(android.media.AudioManager.class);
        am.registerAudioPlaybackCallback(playback, null);
        am.unregisterAudioPlaybackCallback(playback);
        Log.d(TAG, "small shadow=" + shadow.getShadowRadius() + "," + shadow.getShadowDx() + ","
                + shadow.getShadowDy() + "," + Integer.toHexString(shadow.getShadowColor())
                + " single=" + shadow.isSingleLine() + " hint=" + (shadow.getHintTextColors() != null)
                + " cells=" + tm.getAllCellInfo().size() + " sms=" + tm.isDeviceSmsCapable()
                + " playback=" + am.getActivePlaybackConfigurations().size()
                + " localeMin=" + shadow.isLocalePreferredLineHeightForMinimumUsed()
                + " bounds=" + shadow.getUseBoundsForWidth()
                + " replace=" + android.text.TextUtils.replace("^1 and ^2 ^1",
                        new String[] {"^1", "^2"}, new CharSequence[] {"^2", "y"})
                + " broadcastOptions=" + android.app.BroadcastOptions.fromBundle(
                        android.app.BroadcastOptions.makeBasic()
                                .setDeliveryGroupPolicy(1).setDeliveryGroupMatchingKey("ns", "k")
                                .toBundle()).getDeliveryGroupMatchingKey());
        android.view.Window.OnFrameMetricsAvailableListener metrics = (w, m, d) -> { };
        getWindow().addOnFrameMetricsAvailableListener(metrics, new android.os.Handler());
        getWindow().removeOnFrameMetricsAvailableListener(metrics);
        Log.d(TAG, "ems max=" + shadow.getMaxEms() + " min=" + shadow.getMinEms());
        // A ViewGroup's own addView does not call an app's invalidate() override (Telegram's
        // UndoView overrides it with fields set after its constructor's addView).
        Log.d(TAG, "addView guarded=" + new Guarded(this).ready);
        sendBroadcast(new android.content.Intent("com.example.system.NOBODY"), null,
                android.app.BroadcastOptions.makeBasic().toBundle());
        handlerThread();
        overrideConfiguration();
        transitions();
        jobs();
        wifi();
        bluetooth();
        accounts();
        trust();
        trustAuthTypes();
        deviceInfo();
        shortcuts();
        users();
        audio();
        call();
        pixelCopy();
        telephony();
        services2();
        lruCache();
        atomicFile();
        strictMode();
        clock();
        toolbar();
        display();
        settingsIntents();
        ringtones();
        storage();
        HiddenApis.log(this);
        accessibilityServices();
        keyboardShortcuts();
        inputMethod();
        fileObserver();
        emptyPaths();
        sensors();
        battery();
        appOps();
        nsd();
        usageStats();
        vmRuntime();
        serviceManager();
        activityReports();
        uiMode();
        callbackList();
        uiContexts();
        vibrator();
        camera();
        storageStats();
        vmProperties();
        os();
        osDescriptors();
        debug();
        textToSpeech();
        syncAndWallpaper();
        Widgets.host(this);
        Bindings.wrappers(this);
        attribution();
        contexts();
        intentUris();
        try {
            Keys.log(this);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        try {
            Widgets.mediaScanner(this);
            AndroidPaths.log(this);
            OsServices.log(this);
            AppCore.log(this);
            LongTail.log(this);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        Log.d(TAG, "crashHandler=" + (Thread.getDefaultUncaughtExceptionHandler() != null));
        // Hidden in onCreate (Spotify's pattern): AOSP's performCreate undoes it after
        // onCreate (no windowNoDisplay), so the window is added once resuming completes.
        setVisible(false);
        mShowOnResume = true;
        getLoaderManager().initLoader(1, null, mLoaderCallbacks);
    }

    private boolean mShowOnResume;

    @Override
    protected void onResume() {
        super.onResume();
        if (mShowOnResume) {
            mShowOnResume = false;
            final boolean hidden = getWindow().getDecorView().isAttachedToWindow();
            // The window is added once resuming completes, as on Android, with no
            // setVisible(true).
            getWindow().getDecorView().addOnAttachStateChangeListener(
                    new android.view.View.OnAttachStateChangeListener() {
                        @Override
                        public void onViewAttachedToWindow(android.view.View v) {
                            v.removeOnAttachStateChangeListener(this);
                            Log.d(TAG, "visible atResume=" + hidden + " attachedAfter=true");
                        }

                        @Override
                        public void onViewDetachedFromWindow(android.view.View v) {
                        }
                    });
        }
    }

    /**
     * App ops follow the install-time grant: ops of requested permissions are allowed, a
     * runtime permission not requested is ignored, an app-op permission not requested has its
     * default mode, other packages are ignored; started ops are active until finished.
     */
    private void appOps() {
        AppOpsManager ops = getSystemService(AppOpsManager.class);
        int uid = Process.myUid();
        String pkg = getPackageName();
        StringBuilder active = new StringBuilder();
        AppOpsManager.OnOpActiveChangedListener activeListener =
                (op, u, p, on) -> active.append(on ? '+' : '-');
        ops.startWatchingActive(new String[] {AppOpsManager.OPSTR_CAMERA}, Runnable::run,
                activeListener);
        AppOpsManager.OnOpChangedListener modeListener = (op, p) -> { };
        ops.startWatchingMode(AppOpsManager.OPSTR_GET_USAGE_STATS, pkg, modeListener);
        int started = ops.startOpNoThrow(AppOpsManager.OPSTR_CAMERA, uid, pkg, null, null);
        boolean on = ops.isOpActive(AppOpsManager.OPSTR_CAMERA, uid, pkg);
        ops.finishOp(AppOpsManager.OPSTR_CAMERA, uid, pkg, null);
        String unknown;
        try {
            ops.checkOpNoThrow("android:nonsense", uid, pkg);
            unknown = "none";
        } catch (IllegalArgumentException e) {
            unknown = "IllegalArgument";
        }
        ops.stopWatchingMode(modeListener);
        ops.stopWatchingActive(activeListener);
        Log.d(TAG, "appOps same=" + (ops == getSystemService(Context.APP_OPS_SERVICE))
                + " usage=" + ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, uid, pkg)
                + " camera=" + ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_CAMERA, uid, pkg)
                + " contacts=" + ops.noteOpNoThrow(AppOpsManager.OPSTR_READ_CONTACTS, uid, pkg,
                        null, null)
                + " alert=" + ops.checkOpNoThrow(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, uid,
                        pkg)
                + " pip=" + ops.checkOpNoThrow(AppOpsManager.OPSTR_PICTURE_IN_PICTURE, uid, pkg)
                + " other=" + ops.checkOpNoThrow(AppOpsManager.OPSTR_CAMERA, uid, "com.other")
                + " started=" + started + " active=" + on + "," + ops.isOpActive(
                        AppOpsManager.OPSTR_CAMERA, uid, pkg) + " watch=" + active
                + " op=" + AppOpsManager.permissionToOp("android.permission.CAMERA") + ","
                + AppOpsManager.permissionToOp("android.permission.INTERNET")
                + " unknown=" + unknown + " hidden=" + hiddenOps());
    }

    /**
     * Network service discovery with no mDNS network (KDE Connect's start): discovery starts
     * and stops, a registration stays pending until unregistered, a busy listener and a bad
     * protocol are refused, a listener never registered can't be stopped.
     */
    private void nsd() {
        android.net.nsd.NsdManager nsd = getSystemService(android.net.nsd.NsdManager.class);
        StringBuilder events = new StringBuilder();
        CountDownLatch done = new CountDownLatch(3);
        android.net.nsd.NsdManager.DiscoveryListener discovery =
                new android.net.nsd.NsdManager.DiscoveryListener() {
            @Override public void onDiscoveryStarted(String type) {
                events.append(" started=").append(type);
                done.countDown();
            }
            @Override public void onDiscoveryStopped(String type) {
                events.append(" stopped");
                done.countDown();
            }
            @Override public void onServiceFound(android.net.nsd.NsdServiceInfo info) {
                events.append(" found");
            }
            @Override public void onServiceLost(android.net.nsd.NsdServiceInfo info) {
                events.append(" lost");
            }
            @Override public void onStartDiscoveryFailed(String type, int error) {
                events.append(" startFailed=").append(error);
            }
            @Override public void onStopDiscoveryFailed(String type, int error) {
                events.append(" stopFailed=").append(error);
            }
        };
        android.net.nsd.NsdManager.RegistrationListener registration =
                new android.net.nsd.NsdManager.RegistrationListener() {
            @Override public void onRegistrationFailed(android.net.nsd.NsdServiceInfo i, int e) {
                events.append(" registerFailed=").append(e);
            }
            @Override public void onServiceRegistered(android.net.nsd.NsdServiceInfo info) {
                events.append(" registered");
            }
            @Override public void onServiceUnregistered(android.net.nsd.NsdServiceInfo info) {
                events.append(" unregistered=").append(info.getServiceName());
                done.countDown();
            }
            @Override public void onUnregistrationFailed(android.net.nsd.NsdServiceInfo i, int e) {
                events.append(" unregisterFailed=").append(e);
            }
        };
        String busy = "none", protocol = "none", unknown = "none";
        android.net.nsd.NsdServiceInfo info = new android.net.nsd.NsdServiceInfo();
        info.setServiceName("probe");
        info.setServiceType("_probe._udp");
        info.setPort(1716);
        try {
            nsd.discoverServices("_probe._udp", android.net.nsd.NsdManager.PROTOCOL_DNS_SD,
                    discovery);
            nsd.registerService(info, android.net.nsd.NsdManager.PROTOCOL_DNS_SD, registration);
            try {
                nsd.discoverServices("_other._tcp", android.net.nsd.NsdManager.PROTOCOL_DNS_SD,
                        discovery);
            } catch (IllegalArgumentException e) {
                busy = e.getMessage();
            }
            try {
                nsd.discoverServices("_other._tcp", 2, discovery);
            } catch (IllegalArgumentException e) {
                protocol = e.getMessage();
            }
            try {
                nsd.unregisterService(new android.net.nsd.NsdManager.RegistrationListener() {
                    @Override public void onRegistrationFailed(android.net.nsd.NsdServiceInfo i,
                            int e) { }
                    @Override public void onServiceRegistered(android.net.nsd.NsdServiceInfo i) { }
                    @Override public void onServiceUnregistered(android.net.nsd.NsdServiceInfo i) { }
                    @Override public void onUnregistrationFailed(android.net.nsd.NsdServiceInfo i,
                            int e) { }
                });
            } catch (IllegalArgumentException e) {
                unknown = e.getMessage();
            }
            nsd.stopServiceDiscovery(discovery);
            nsd.unregisterService(registration);
            done.await(5, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            events.append(" interrupted");
        }
        Log.d(TAG, "nsd same=" + (nsd == getSystemService(Context.NSD_SERVICE)) + events
                + " busy=" + busy + " protocol=" + protocol + " unknown=" + unknown);
    }

    /**
     * AppOpsManager's hidden op table, by reflection as system tools (App Manager) reach it:
     * the op count, GPS's switch op (COARSE_LOCATION), CAMERA's code from its
     * permission and its debug name, a uid state, a mode's name.
     */
    private static String hiddenOps() {
        try {
            Class<?> c = AppOpsManager.class;
            int camera = (int) c.getMethod("permissionToOpCode", String.class)
                    .invoke(null, "android.permission.CAMERA");
            return c.getField("_NUM_OP").getInt(null) + ","
                    + c.getMethod("opToSwitch", int.class)
                            .invoke(null, c.getField("OP_GPS").getInt(null))
                    + "," + camera + "," + c.getMethod("opToName", int.class).invoke(null, camera)
                    + "," + c.getField("UID_STATE_CACHED").getInt(null) + ","
                    + c.getMethod("modeToName", int.class).invoke(null, 1);
        } catch (ReflectiveOperationException e) {
            return e.toString();
        }
    }

    /**
     * RemoteCallbackList: registration by binder (re-registering replaces), a broadcast over a
     * snapshot while the list changes, unregister, kill.
     */
    private void callbackList() {
        android.os.RemoteCallbackList<android.os.IInterface> list =
                new android.os.RemoteCallbackList<>();
        Binder a = new Binder(), b = new Binder();
        android.os.IInterface ia = () -> a, ib = () -> b, ia2 = () -> a;
        list.register(ia, "first");
        list.register(ib);
        boolean replaced = list.register(ia2, "again");
        java.util.TreeSet<String> seen = new java.util.TreeSet<>();
        int n = list.beginBroadcast();
        list.unregister(ib);
        for (int i = 0; i < n; i++) {
            Object cookie = list.getBroadcastCookie(i);
            seen.add(cookie != null ? cookie.toString() : "-");
        }
        list.finishBroadcast();
        String twice;
        try {
            list.finishBroadcast();
            twice = "none";
        } catch (IllegalStateException e) {
            twice = "IllegalState";
        }
        int count = list.getRegisteredCallbackCount();
        list.kill();
        Log.d(TAG, "callbacks replaced=" + replaced + " broadcast=" + n + " cookies="
                + seen + " after=" + count + " again=" + twice
                + " killed=" + list.register(ib) + "," + list.getRegisteredCallbackCount());
    }

    /** Usage stats: no history recorded, the app always active. */
    private void usageStats() {
        android.app.usage.UsageStatsManager usage =
                getSystemService(android.app.usage.UsageStatsManager.class);
        long now = System.currentTimeMillis();
        android.app.usage.UsageEvents events = usage.queryEvents(now - 86_400_000L, now);
        android.app.usage.UsageEvents.Event event = new android.app.usage.UsageEvents.Event();
        Log.d(TAG, "usageStats same=" + (usage == getSystemService(Context.USAGE_STATS_SERVICE))
                + " events=" + events.hasNextEvent() + "," + events.getNextEvent(event)
                + " type=" + event.getEventType() + " stats=" + usage.queryUsageStats(
                        android.app.usage.UsageStatsManager.INTERVAL_DAILY, 0, now).size()
                + " bucket=" + usage.getAppStandbyBucket()
                + " inactive=" + usage.isAppInactive(getPackageName()));
    }

    /**
     * ART's hidden VMRuntime, reached by reflection as apps and hidden-API libraries do;
     * the raw-address calls throw.
     */
    private void vmRuntime() {
        StringBuilder sb = new StringBuilder("vmRuntime");
        try {
            Class<?> c = Class.forName("dalvik.system.VMRuntime");
            Object rt = c.getMethod("getRuntime").invoke(null);
            for (String name : new String[] {"is64Bit", "vmInstructionSet", "vmVersion",
                    "getTargetSdkVersion", "isJavaDebuggable"}) {
                sb.append(' ').append(name).append('=').append(c.getMethod(name).invoke(rt));
            }
            c.getMethod("setHiddenApiExemptions", String[].class)
                    .invoke(rt, (Object) new String[] {"L"});
            sb.append(" exempt=ok same=").append(rt == c.getMethod("getRuntime").invoke(null));
            sb.append(" nonMovable=").append(cause(() -> c.getMethod("newNonMovableArray",
                    Class.class, int.class).invoke(rt, byte.class, 8)));
            sb.append(" addressOf=").append(cause(() -> c.getMethod("addressOf", Object.class)
                    .invoke(rt, new byte[8])));
        } catch (ReflectiveOperationException e) {
            sb.append(' ').append(e);
        }
        Log.d(TAG, sb.toString());
    }

    /**
     * The hidden ServiceManager by reflection, as Shizuku's SystemServiceHelper looks it up:
     * core services are placeholder binders answering their descriptor, other names find
     * nothing. Also the hidden Context.getThemeResId.
     */
    private void serviceManager() {
        StringBuilder sb = new StringBuilder("serviceManager");
        try {
            Class<?> c = Class.forName("android.os.ServiceManager");
            sb.append(" get=").append(((android.os.IBinder) c.getMethod("getService",
                    String.class).invoke(null, "window")).getInterfaceDescriptor());
            sb.append(" check=").append(c.getMethod("checkService", String.class)
                    .invoke(null, "media.camera"));
            sb.append(" list=").append(((String[]) c.getMethod("listServices").invoke(null))
                    .length);
            // Context.getThemeResId, hidden too: the Activity's theme, none on the app.
            java.lang.reflect.Method themeResId =
                    Context.class.getDeclaredMethod("getThemeResId");
            sb.append(" themeResId=").append((int) themeResId.invoke(this) != 0).append(',')
                    .append(themeResId.invoke(getApplicationContext()));
        } catch (ReflectiveOperationException | android.os.RemoteException e) {
            sb.append(' ').append(e);
        }
        Log.d(TAG, sb.toString());
    }

    /**
     * The op package (the app's own, through the Activity's wrapper too), memory callbacks
     * (no-ops), reportFullyDrawn (one log line however often it is called) and the referrer
     * (none for a desktop launch, else the intent's EXTRA_REFERRER_NAME).
     */
    private void activityReports() {
        onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN);
        onLowMemory();
        reportFullyDrawn();
        reportFullyDrawn();
        Log.d(TAG, "reports op=" + getOpPackageName() + ","
                + getApplicationContext().getOpPackageName().equals(getPackageName())
                + " referrer=" + getReferrer() + " launchedFrom=" + getLaunchedFromPackage()
                + "," + getLaunchedFromUid());
        getIntent().putExtra(android.content.Intent.EXTRA_REFERRER_NAME, "android-app://x.y");
        Log.d(TAG, "referrer named=" + getReferrer());
        getIntent().removeExtra(android.content.Intent.EXTRA_REFERRER_NAME);
        // System UI visibility listeners hear dispatches down the tree (public flags only).
        final StringBuilder sysUi = new StringBuilder();
        android.widget.FrameLayout parent = new android.widget.FrameLayout(this);
        android.view.View child = new android.view.View(this);
        parent.addView(child);
        child.setOnSystemUiVisibilityChangeListener(v -> sysUi.append(v));
        parent.dispatchSystemUiVisibilityChanged(
                android.view.View.SYSTEM_UI_FLAG_FULLSCREEN | 0x8);
        Log.d(TAG, "sysUi heard=" + sysUi);
        // A launcher's view of itself: labels fall back to the application's, then sort.
        android.content.pm.PackageManager pm = getPackageManager();
        java.util.List<android.content.pm.ResolveInfo> found = pm.queryIntentActivities(
                new android.content.Intent(android.content.Intent.ACTION_MAIN)
                        .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
                        .setPackage(getPackageName()), 0);
        android.content.pm.ResolveInfo own = found.get(0);
        android.content.pm.ResolveInfo named = new android.content.pm.ResolveInfo(own);
        named.nonLocalizedLabel = "Alpha";
        java.util.List<android.content.pm.ResolveInfo> sorted =
                new java.util.ArrayList<>(java.util.Arrays.asList(own, named));
        sorted.sort(new android.content.pm.ResolveInfo.DisplayNameComparator(pm));
        Log.d(TAG, "resolve label=" + own.loadLabel(pm) + " icon=" + (own.loadIcon(pm) != null)
                + " sorted=" + sorted.get(0).loadLabel(pm) + "," + sorted.get(1).loadLabel(pm));
    }

    /** The simple name of what {@code call} throws, unwrapping reflection. */
    private static String cause(java.util.concurrent.Callable<?> call) {
        try {
            return "returned " + call.call();
        } catch (java.lang.reflect.InvocationTargetException e) {
            return e.getCause().getClass().getSimpleName();
        } catch (Exception e) {
            return e.getClass().getSimpleName();
        }
    }

    /** The uimode service: a normal (desktop) mode type, night mode from the settings store. */
    private void uiMode() {
        android.app.UiModeManager ui = getSystemService(android.app.UiModeManager.class);
        ui.setApplicationNightMode(android.app.UiModeManager.MODE_NIGHT_YES);
        ui.setNightMode(android.app.UiModeManager.MODE_NIGHT_YES);
        Log.d(TAG, "uiMode same=" + (ui == getSystemService(Context.UI_MODE_SERVICE))
                + " type=" + ui.getCurrentModeType() + " night=" + ui.getNightMode()
                + " config=" + (getResources().getConfiguration().uiMode
                        & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                + " contrast=" + ui.getContrast());
    }

    /** A device id listener: accepted and removed (the device never changes). */
    private String deviceListener() {
        java.util.function.IntConsumer listener = id -> Log.d(TAG, "device changed " + id);
        registerDeviceIdChangeListener(Runnable::run, listener);
        unregisterDeviceIdChangeListener(listener);
        return " listener=ok";
    }

    /** No vibrator: requests are accepted and dropped. */
    private void vibrator() {
        android.os.Vibrator v = getSystemService(android.os.Vibrator.class);
        android.os.VibratorManager vm = getSystemService(android.os.VibratorManager.class);
        v.vibrate(android.os.VibrationEffect.createOneShot(50,
                android.os.VibrationEffect.DEFAULT_AMPLITUDE));
        v.vibrate(new long[] {0, 10, 20}, -1);
        v.cancel();
        String bad;
        try {
            android.os.VibrationEffect.createOneShot(0, 1);
            bad = "accepted";
        } catch (IllegalArgumentException e) {
            bad = "IllegalArgument";
        }
        Log.d(TAG, "vibrator has=" + v.hasVibrator() + " amplitude=" + v.hasAmplitudeControl()
                + " same=" + (v == getSystemService(Context.VIBRATOR_SERVICE))
                + " default=" + (vm.getDefaultVibrator() == v) + " ids=" + vm.getVibratorIds().length
                + " effects=" + java.util.Arrays.toString(v.areEffectsSupported(
                        android.os.VibrationEffect.EFFECT_CLICK))
                + " bad=" + bad);
    }

    /** The VM as ART reports it; the JDK underneath keeps working (a TLS context). */
    private void vmProperties() {
        String jdk;
        try {
            javax.net.ssl.SSLContext.getInstance("TLS").init(null, null, null);
            jdk = "ok";
        } catch (Exception e) {
            jdk = e.toString();
        }
        android.util.CloseGuard guard = new android.util.CloseGuard();
        guard.open("close");
        guard.close();
        guard.warnIfOpen();
        Log.d(TAG, "vm " + System.getProperty("java.vm.name") + " "
                + System.getProperty("java.vm.version") + " " + System.getProperty("java.vendor")
                + " spec=" + System.getProperty("java.specification.version")
                + " runtime=" + System.getProperty("java.runtime.name")
                + " arch=" + System.getProperty("os.arch")
                + " agent=" + System.getProperty("http.agent") + " jdk=" + jdk
                + " cleartext=" + android.security.NetworkSecurityPolicy.getInstance()
                        .isCleartextTrafficPermitted("example.com"));
    }

    /** The stand-in camera (no webcam): ids 0 and 1, callbacks accepted, other ids unknown. */
    private void camera() {
        android.hardware.camera2.CameraManager cameras =
                getSystemService(android.hardware.camera2.CameraManager.class);
        android.hardware.camera2.CameraManager.TorchCallback torch =
                new android.hardware.camera2.CameraManager.TorchCallback() {
                };
        cameras.registerTorchCallback(torch, null);
        cameras.unregisterTorchCallback(torch);
        String unknown;
        try {
            Log.d(TAG, "camera ids=" + cameras.getCameraIdList().length);
            cameras.getCameraCharacteristics("9");
            unknown = "found";
        } catch (IllegalArgumentException e) {
            unknown = "IllegalArgument";
        } catch (android.hardware.camera2.CameraAccessException e) {
            unknown = e.toString();
        }
        Log.d(TAG, "camera same=" + (cameras == getSystemService(Context.CAMERA_SERVICE))
                + " unknown=" + unknown);
    }

    /** System calls on the prefix (Android paths map to it), the environment, the process. */
    private void os() {
        try {
            String dir = getFilesDir().getPath();
            android.system.Os.setenv("SYSTEM_TEST", "1", true);
            android.system.Os.setenv("SYSTEM_TEST", "2", false);
            String env = android.system.Os.getenv("SYSTEM_TEST");
            boolean listed = java.util.Arrays.asList(android.system.Os.environ())
                    .contains("SYSTEM_TEST=1");
            android.system.Os.unsetenv("SYSTEM_TEST");
            java.io.File file = new java.io.File(dir, "os.txt");
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(file)) {
                out.write(new byte[5]);
            }
            android.system.Os.mkdir(dir + "/osdir", 0700);
            android.system.Os.symlink("os.txt", dir + "/os.link");
            android.system.Os.rename(dir + "/os.link", dir + "/os.link2");
            android.system.StructStat st = android.system.Os.stat(dir + "/os.link2");
            android.system.StructStat lst = android.system.Os.lstat(dir + "/os.link2");
            android.system.StructStat d = android.system.Os.stat(dir + "/osdir");
            String link = android.system.Os.readlink(dir + "/os.link2");
            android.system.Os.remove(dir + "/os.link2");
            android.system.Os.remove(dir + "/osdir");
            String missing;
            try {
                android.system.Os.stat(dir + "/missing");
                missing = "found";
            } catch (android.system.ErrnoException e) {
                missing = e.errno + " " + e.getMessage();
            }
            android.system.StructUtsname uts = android.system.Os.uname();
            Log.d(TAG, "os env=" + env + "," + listed + "," + android.system.Os.getenv("SYSTEM_TEST")
                    + " path=" + (android.system.Os.getenv("PATH") != null)
                    + " stat=" + st.st_size + "," + android.system.OsConstants.S_ISREG(st.st_mode)
                    + "," + (st.st_uid == Process.myUid()) + "," + (st.st_mtime > 0)
                    + " lstat=" + android.system.OsConstants.S_ISLNK(lst.st_mode)
                    + " dir=" + android.system.OsConstants.S_ISDIR(d.st_mode) + ","
                    + Integer.toOctalString(d.st_mode & 0777) + " link=" + link
                    + " access=" + android.system.Os.access(file.getPath(),
                            android.system.OsConstants.R_OK | android.system.OsConstants.W_OK)
                    + " missing=" + missing);
            Log.d(TAG, "os pid=" + (android.system.Os.getpid() == Process.myPid())
                    + " uid=" + (android.system.Os.getuid() == Process.myUid())
                    + " tid=" + (android.system.Os.gettid() == Process.myTid())
                    + " page=" + android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE)
                    + " cpus=" + (android.system.Os.sysconf(
                            android.system.OsConstants._SC_NPROCESSORS_ONLN) > 0)
                    + " uname=" + uts.sysname + "," + uts.machine + "," + !uts.release.isEmpty()
                    + " errno=" + android.system.OsConstants.errnoName(
                            android.system.OsConstants.EAGAIN)
                    + " statfs=" + (new android.os.StatFs("/data").getTotalBytes() > 0) + ","
                    + (new android.os.StatFs("/storage/emulated/0").getAvailableBytes() > 0)
                    + " statvfs=" + (android.system.Os.statvfs("/data").f_bsize > 0));
            // A connected pair: what one end writes, the other reads.
            java.io.FileDescriptor a = new java.io.FileDescriptor();
            java.io.FileDescriptor b = new java.io.FileDescriptor();
            android.system.Os.socketpair(android.system.OsConstants.AF_UNIX,
                    android.system.OsConstants.SOCK_STREAM, 0, a, b);
            new java.io.FileOutputStream(a).write(new byte[] {'h', 'i'});
            byte[] got = new byte[2];
            int n = new java.io.FileInputStream(b).read(got);
            String badDomain;
            try {
                android.system.Os.socketpair(-1, android.system.OsConstants.SOCK_STREAM, 0,
                        new java.io.FileDescriptor(), new java.io.FileDescriptor());
                badDomain = "made";
            } catch (android.system.ErrnoException e) {
                badDomain = android.system.OsConstants.errnoName(e.errno);
            }
            // poll: nothing to read yet, then one end readable; a trailing null is skipped.
            android.system.StructPollfd in = new android.system.StructPollfd();
            in.fd = b;
            in.events = (short) android.system.OsConstants.POLLIN;
            android.system.StructPollfd[] fds = {in, null};
            int idle = android.system.Os.poll(fds, 0);
            short idleEvents = in.revents;
            new java.io.FileOutputStream(a).write('!');
            int ready = android.system.Os.poll(fds, 1000);
            // Socket options: an int one set reads back (through the hidden getsockoptInt); a
            // closed descriptor fails.
            android.system.Os.setsockoptInt(a, android.system.OsConstants.SOL_SOCKET,
                    android.system.OsConstants.SO_PASSCRED, 1);
            int passcred = (Integer) android.system.Os.class.getMethod("getsockoptInt",
                    java.io.FileDescriptor.class, int.class, int.class).invoke(null, a,
                    android.system.OsConstants.SOL_SOCKET, android.system.OsConstants.SO_PASSCRED);
            String closedOpt;
            try {
                android.system.Os.setsockoptInt(new java.io.FileDescriptor(),
                        android.system.OsConstants.SOL_SOCKET,
                        android.system.OsConstants.SO_PASSCRED, 1);
                closedOpt = "set";
            } catch (android.system.ErrnoException e) {
                closedOpt = android.system.OsConstants.errnoName(e.errno);
            }
            Log.d(TAG, "os socketpair valid=" + a.valid() + "," + b.valid() + " read="
                    + new String(got, 0, n, "UTF-8") + " bad=" + badDomain + " poll=" + idle
                    + "," + idleEvents + "," + ready + ","
                    + (in.revents == android.system.OsConstants.POLLIN) + " sockopt=" + passcred
                    + "," + closedOpt);
            // LocalServerSocket in the abstract namespace: a client connects, bytes and a
            // descriptor (the pair's end `a`) cross, the peer is the app, and the name can't be
            // bound twice.
            String name = "system-test-" + android.os.Process.myPid();
            android.net.LocalServerSocket server = new android.net.LocalServerSocket(name);
            android.net.LocalSocket client = new android.net.LocalSocket();
            client.connect(new android.net.LocalSocketAddress(name));
            android.net.LocalSocket peer = server.accept();
            client.setFileDescriptorsForSend(new java.io.FileDescriptor[] {a});
            client.getOutputStream().write(new byte[] {'o', 'k', '.'});
            byte[] two = new byte[2];
            int got2 = peer.getInputStream().read(two);
            java.io.FileDescriptor[] passed = peer.getAncillaryFileDescriptors();
            new java.io.FileOutputStream(passed[0]).write('#');
            byte[] crossed = new byte[2];
            int n2 = new java.io.FileInputStream(b).read(crossed);
            String twice;
            try {
                new android.net.LocalServerSocket(name).close();
                twice = "bound";
            } catch (java.io.IOException e) {
                twice = e.getMessage();
            }
            client.setSoTimeout(1500);
            Log.d(TAG, "os localSocket read=" + new String(two, 0, got2, "UTF-8") + " left="
                    + peer.getInputStream().available() + " passed=" + passed.length + ","
                    + new String(crossed, 0, n2, "UTF-8") + " app="
                    + (peer.getPeerCredentials().getUid() == android.os.Process.myUid())
                    + " connected=" + peer.isConnected() + "," + client.isConnected()
                    + " timeout=" + client.getSoTimeout() + " twice=" + twice
                    + " name=" + server.getLocalSocketAddress().getName().equals(name));
            client.close();
            peer.close();
            server.close();
            android.system.Os.close(passed[0]);
            android.system.Os.close(a);
            android.system.Os.close(b);
            file.delete();
        } catch (Exception e) {
            Log.d(TAG, "os " + e);
        }
    }

    /** Descriptor, memory and process calls, straight on libc (an Android path to the prefix). */
    private void osDescriptors() {
        try {
            String path = "/data/data/" + getPackageName() + "/files/fd.bin";
            java.io.FileDescriptor fd = android.system.Os.open(path,
                    android.system.OsConstants.O_RDWR | android.system.OsConstants.O_CREAT
                            | android.system.OsConstants.O_TRUNC, 0600);
            int wrote = android.system.Os.write(fd, "hello".getBytes("UTF-8"), 0, 5);
            int pwrote = android.system.Os.pwrite(fd, java.nio.ByteBuffer.wrap(
                    "!?".getBytes("UTF-8")), 5);
            long seek = android.system.Os.lseek(fd, 0, android.system.OsConstants.SEEK_SET);
            java.nio.ByteBuffer direct = java.nio.ByteBuffer.allocateDirect(5);
            android.system.Os.read(fd, direct);
            byte[] tail = new byte[2];
            android.system.Os.pread(fd, tail, 0, 2, 3);
            long size = android.system.Os.fstat(fd).st_size;
            android.system.Os.ftruncate(fd, 3);
            android.system.Os.fsync(fd);
            android.system.Os.fdatasync(fd);
            android.system.Os.posix_fallocate(fd, 0, 4096);
            long allocated = android.system.Os.fstat(fd).st_size;
            long mapped = android.system.Os.mmap(0, 4096, android.system.OsConstants.PROT_READ,
                    android.system.OsConstants.MAP_SHARED, fd, 0);
            android.system.Os.msync(mapped, 4096, android.system.OsConstants.MS_SYNC);
            android.system.Os.munmap(mapped, 4096);
            java.io.FileDescriptor copy = android.system.Os.dup(fd);
            boolean dupOk = copy.valid() && android.system.Os.fstat(copy).st_ino
                    == android.system.Os.fstat(fd).st_ino;
            int flags = android.system.Os.fcntlInt(fd, android.system.OsConstants.F_GETFL, 0);
            android.system.Os.close(copy);
            android.system.Os.close(fd);
            java.io.FileDescriptor[] pipe = android.system.Os.pipe();
            android.system.Os.write(pipe[1], new byte[] {'o', 'k'}, 0, 2);
            byte[] piped = new byte[2];
            android.system.Os.read(pipe[0], piped, 0, 2);
            String seekPipe;
            try {
                android.system.Os.lseek(pipe[0], 0, android.system.OsConstants.SEEK_CUR);
                seekPipe = "seeked";
            } catch (android.system.ErrnoException e) {
                seekPipe = android.system.OsConstants.errnoName(e.errno);
            }
            boolean tty = android.system.Os.isatty(pipe[0]);
            android.system.Os.close(pipe[0]);
            android.system.Os.close(pipe[1]);
            String missing;
            try {
                android.system.Os.open(path + ".missing", android.system.OsConstants.O_RDONLY, 0);
                missing = "opened";
            } catch (android.system.ErrnoException e) {
                missing = e.getMessage();
            }
            int oldMask = android.system.Os.umask(022);
            android.system.Os.umask(oldMask);
            int dumpable = android.system.Os.prctl(3 /* PR_GET_DUMPABLE */, 0, 0, 0, 0);
            Log.d(TAG, "os fd wrote=" + wrote + "," + pwrote + " seek=" + seek + " read="
                    + new String(new byte[] {direct.get(0), direct.get(4)}, "UTF-8") + ","
                    + direct.position() + " pread=" + new String(tail, "UTF-8") + " size=" + size
                    + " allocated=" + allocated + " mapped=" + (mapped != 0) + " dup=" + dupOk
                    + " rdwr=" + ((flags & android.system.OsConstants.O_ACCMODE)
                            == android.system.OsConstants.O_RDWR)
                    + " valid=" + fd.valid() + " pipe=" + new String(piped, "UTF-8") + ","
                    + seekPipe + " tty=" + tty + " missing="
                    + missing + " prctl=" + (dumpable >= 0));
            new java.io.File(path).delete();
        } catch (Exception e) {
            Log.d(TAG, "os fd " + e);
        }
    }

    /** Process figures: native heap, memory, CPU time and GC stats under ART's names. */
    private void debug() {
        android.os.Debug.MemoryInfo info = new android.os.Debug.MemoryInfo();
        android.os.Debug.getMemoryInfo(info);
        Log.d(TAG, "debug heap=" + (android.os.Debug.getNativeHeapSize() > 0) + ","
                + (android.os.Debug.getNativeHeapAllocatedSize() > 0)
                + " pss=" + (android.os.Debug.getPss() > 0) + "," + (info.getTotalPss() > 0)
                + " cpu=" + (android.os.Debug.threadCpuTimeNanos() > 0)
                + " gc=" + (android.os.Debug.getRuntimeStat("art.gc.gc-count") != null)
                + " unknown=" + android.os.Debug.getRuntimeStat("nope")
                + " classes=" + (android.os.Debug.getLoadedClassCount() > 0));
    }

    /** No accounts or sync adapters; no wallpaper (the desktop's is not the app's). */
    /**
     * Who the app is to other APIs: its attribution source (Google Play services reads it), a
     * work source (location requests), the notification delegate, drawing over other apps
     * (denied), the window root views (none yet: the decor is added after onResume), and
     * password text as dots.
     */
    private void attribution() {
        android.content.AttributionSource source = getAttributionSource();
        android.os.Parcel p = android.os.Parcel.obtain();
        source.writeToParcel(p, 0);
        p.setDataPosition(0);
        android.content.AttributionSource back =
                android.content.AttributionSource.CREATOR.createFromParcel(p);
        p.recycle();
        android.os.WorkSource work = new android.os.WorkSource();
        android.os.WorkSource other = new android.os.WorkSource(work);
        android.app.NotificationManager nm = getSystemService(android.app.NotificationManager.class);
        nm.setNotificationDelegate("com.example.delegate");
        String delegate = nm.getNotificationDelegate();
        nm.setNotificationDelegate(null);
        android.widget.TextView pin = new android.widget.TextView(this);
        pin.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        pin.setText("abc");
        CharSequence shown = pin.getTransformationMethod().getTransformation(pin.getText(), pin);
        pin.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        android.content.pm.PackageManager.ComponentEnabledSetting setting =
                new android.content.pm.PackageManager.ComponentEnabledSetting(
                        new android.content.ComponentName(this, Bindings.Bound.class),
                        android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        android.content.pm.PackageManager.DONT_KILL_APP);
        getPackageManager().setComponentEnabledSettings(java.util.Collections.singletonList(setting));
        int disabled = getPackageManager().getComponentEnabledSetting(setting.getComponentName());
        // Explicitly enabled (as its manifest has it): the state stays for the next run, which
        // reads it back (-Dsystem.kill).
        getPackageManager().setComponentEnabledSetting(setting.getComponentName(),
                android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED, 0);
        String slashed;
        try {
            // An app class and a framework one (the Games SDK's loadClass helper asks for
            // dalvik/system/PathClassLoader this way).
            slashed = String.valueOf(getClassLoader().loadClass("com/example/system/Keys")
                    == Keys.class) + "," + (getClassLoader().loadClass(
                    "dalvik/system/PathClassLoader") == dalvik.system.PathClassLoader.class);
        } catch (ClassNotFoundException | LinkageError e) {
            slashed = e.toString();
        }
        Activity.ScreenCaptureCallback capture = () -> { };
        registerScreenCaptureCallback(Runnable::run, capture);
        unregisterScreenCaptureCallback(capture);
        Log.d(TAG, "components setting=" + setting.getEnabledState() + "," + disabled
                + " slashedClass=" + slashed + " screenCapture=ok");
        Log.d(TAG, "attribution pkg=" + source.getPackageName() + " uid="
                + (source.getUid() == android.os.Process.myUid()) + " tag="
                + source.getAttributionTag() + " parcel=" + source.equals(back) + " trusted="
                + source.isTrusted(this) + " work=" + work.equals(other) + ","
                + work.diff(other) + " delegate=" + delegate + "," + nm.getNotificationDelegate()
                + " overlays=" + android.provider.Settings.canDrawOverlays(this) + " windows="
                + android.view.inspector.WindowInspector.getGlobalWindowViews().size()
                + " password=" + shown + "," + (pin.getTransformationMethod() == null));
    }

    /**
     * Derived contexts: an attribution context (its tag, through an Activity's wrapper too, and
     * in its attribution source), the default device's context (others refused), binding as
     * another user (refused).
     */
    private void contexts() {
        android.content.Context tagged = createAttributionContext("probe");
        android.content.Context wrapped = new android.content.ContextWrapper(tagged);
        android.content.Context device = createDeviceContext(
                android.content.Context.DEVICE_ID_DEFAULT);
        String virtual;
        try {
            createDeviceContext(5);
            virtual = "created";
        } catch (IllegalArgumentException e) {
            virtual = "IllegalArgument";
        }
        android.content.ServiceConnection none = new android.content.ServiceConnection() {
            @Override
            public void onServiceConnected(android.content.ComponentName n, android.os.IBinder b) {
            }

            @Override
            public void onServiceDisconnected(android.content.ComponentName n) {
            }
        };
        String otherUser;
        try {
            bindServiceAsUser(new android.content.Intent(this, Bindings.Bound.class), none, 0,
                    android.os.UserHandle.getUserHandleForUid(10 * 100000 + 10001));
            otherUser = "bound";
        } catch (SecurityException e) {
            otherUser = "Security";
        }
        Log.d(TAG, "contexts tag=" + tagged.getAttributionTag() + ","
                + wrapped.getAttributionTag() + "," + tagged.getAttributionSource()
                        .getAttributionTag()
                + " own=" + getAttributionTag() + " pkg=" + tagged.getPackageName()
                + " device=" + device.getDeviceId() + "," + virtual + " otherUser=" + otherUser);
    }

    /** Intents to and from URIs (both forms, android-app:), and the small Intent helpers. */
    private void intentUris() {
        android.content.Intent i = new android.content.Intent("com.example.GO",
                android.net.Uri.parse("https://x.org/p?q=1"));
        i.addCategory("com.example.CAT");
        i.setFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                | android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
        i.setComponent(new android.content.ComponentName("com.example.system", "com.example.system.X"));
        i.putExtra("s", "a b;c").putExtra("n", 7).putExtra("t", true);
        String plain = i.toUri(0);
        String scheme = i.toUri(android.content.Intent.URI_INTENT_SCHEME);
        StringBuilder sb = new StringBuilder("intentUris ");
        try {
            android.content.Intent back = android.content.Intent.parseUri(scheme,
                    android.content.Intent.URI_INTENT_SCHEME);
            android.content.Intent unsafe = android.content.Intent.parseUri(scheme,
                    android.content.Intent.URI_INTENT_SCHEME
                            | android.content.Intent.URI_ALLOW_UNSAFE);
            android.content.Intent app = android.content.Intent.parseUri(
                    "android-app://com.example.app/https/x.org/path#Intent;S.k=v;end",
                    android.content.Intent.URI_ANDROID_APP_SCHEME);
            android.content.Intent old = android.content.Intent.getIntentOld(
                    "content://c/1#action(com.example.OLD)categories(a!b)extras(Sk=v!ii=3)");
            android.content.Intent web = android.content.Intent.parseUri("https://x.org/",
                    android.content.Intent.URI_INTENT_SCHEME);
            String bad;
            try {
                android.content.Intent.parseUri("x#Intent;action=a", 0);
                bad = "parsed";
            } catch (java.net.URISyntaxException e) {
                bad = e.getReason();
            }
            sb.append("plain=").append(plain).append(" scheme=").append(scheme)
                    .append(" back=").append(back.getAction()).append(',').append(back.getData())
                    .append(',').append(back.getCategories()).append(',')
                    .append(Integer.toHexString(back.getFlags())).append(',')
                    .append(back.getComponent().getClassName()).append(',')
                    .append(back.getStringExtra("s")).append(',')
                    .append(back.getIntExtra("n", 0)).append(',')
                    .append(back.getBooleanExtra("t", false)).append(',')
                    .append(back.filterEquals(i))
                    .append(" unsafe=").append(Integer.toHexString(unsafe.getFlags()))
                    .append(" app=").append(app.getPackage()).append(',').append(app.getData())
                    .append(',').append(app.getAction()).append(',').append(app.getStringExtra("k"))
                    .append(',').append(app.toUri(android.content.Intent.URI_ANDROID_APP_SCHEME))
                    .append(" old=").append(old.getAction()).append(',').append(old.getData())
                    .append(',').append(old.getCategories().size()).append(',')
                    .append(old.getStringExtra("k")).append(',').append(old.getIntExtra("i", 0))
                    .append(" web=").append(web.getAction()).append(',').append(web.getData())
                    .append(" bad=").append(bad);
        } catch (java.net.URISyntaxException e) {
            sb.append(e);
        }
        android.content.Intent selector = android.content.Intent.makeMainSelectorActivity(
                android.content.Intent.ACTION_MAIN, android.content.Intent.CATEGORY_APP_MUSIC);
        android.content.Intent send = new android.content.Intent(android.content.Intent.ACTION_SEND)
                .setDataAndType(android.net.Uri.parse("content://c/2"), "image/png")
                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
        android.content.Intent chooser = android.content.Intent.createChooser(send, "Share");
        android.content.Intent.ShortcutIconResource icon =
                android.content.Intent.ShortcutIconResource.fromContext(this,
                        android.R.drawable.ic_menu_add);
        sb.append(" selector=").append(selector.getSelector().getCategories())
                .append(" mime=").append(android.content.Intent.normalizeMimeType(" Text/HTML; charset=utf-8"))
                .append(',').append(new android.content.Intent()
                        .setDataAndTypeAndNormalize(android.net.Uri.parse("HTTP://x.org"), "IMAGE/PNG")
                        .getData())
                .append(" chooser=").append(chooser.getClipData().getItemAt(0).getUri()).append(',')
                .append(Integer.toHexString(chooser.getFlags()))
                .append(" filter=").append(new android.content.Intent.FilterComparison(i)
                        .equals(new android.content.Intent.FilterComparison(
                                new android.content.Intent(i).putExtra("z", 1))))
                .append(" icon=").append(icon.packageName).append(',').append(icon)
                .append(" fds=").append(i.hasFileDescriptors());
        Log.d(TAG, sb.toString());
    }

    private void syncAndWallpaper() {
        Object sync = android.content.ContentResolver.addStatusChangeListener(
                android.content.ContentResolver.SYNC_OBSERVER_TYPE_ACTIVE,
                new android.content.SyncStatusObserver() {
                    @Override
                    public void onStatusChanged(int which) {
                        Log.d(TAG, "sync status " + which);
                    }
                });
        android.content.ContentResolver.removeStatusChangeListener(sync);
        android.accounts.Account account = null; // no accounts exist
        android.content.ContentResolver.requestSync(account, "com.example.system",
                new Bundle());
        String badExtra;
        try {
            Bundle extras = new Bundle();
            extras.putIntArray("x", new int[1]);
            android.content.ContentResolver.requestSync(account, "com.example.system", extras);
            badExtra = "accepted";
        } catch (IllegalArgumentException e) {
            badExtra = "IllegalArgument";
        }
        android.app.WallpaperManager wallpaper = android.app.WallpaperManager.getInstance(this);
        Log.d(TAG, "sync master=" + android.content.ContentResolver.getMasterSyncAutomatically()
                + " auto=" + android.content.ContentResolver.getSyncAutomatically(account,
                        "com.example.system")
                + " active=" + android.content.ContentResolver.isSyncActive(account,
                        "com.example.system")
                + " current=" + android.content.ContentResolver.getCurrentSyncs().size()
                + " badExtra=" + badExtra + " wallpaper same="
                + (wallpaper == getSystemService(Context.WALLPAPER_SERVICE)) + " colors="
                + wallpaper.getWallpaperColors(android.app.WallpaperManager.FLAG_SYSTEM)
                + " supported=" + wallpaper.isWallpaperSupported());
    }

    /** No speech engine: init reports ERROR before the constructor returns; speaking fails. */
    private void textToSpeech() {
        final int[] status = {1};
        android.speech.tts.TextToSpeech tts = new android.speech.tts.TextToSpeech(this,
                new android.speech.tts.TextToSpeech.OnInitListener() {
                    @Override
                    public void onInit(int s) {
                        status[0] = s;
                    }
                });
        Log.d(TAG, "tts init=" + status[0] + " lang=" + tts.isLanguageAvailable(
                java.util.Locale.US) + " set=" + tts.setLanguage(java.util.Locale.US)
                + " speak=" + tts.speak("hi", android.speech.tts.TextToSpeech.QUEUE_FLUSH, null,
                        "u") + " voices=" + tts.getVoices() + " rate=" + tts.setSpeechRate(1.5f)
                + " engines=" + tts.getEngines().size() + " speaking=" + tts.isSpeaking()
                + " recognition=" + android.speech.SpeechRecognizer.isRecognitionAvailable(this));
        Log.d(TAG, "packages label=" + getPackageManager().getApplicationLabel(
                getApplicationInfo()) + " instant=" + getPackageManager().isInstantApp());
        // Package visibility: an app sees itself; sideloaded, it has no installer; the
        // framework package's context has the system resources; others don't exist.
        android.content.pm.PackageManager pm = getPackageManager();
        String installer;
        try {
            installer = String.valueOf(pm.getInstallerPackageName(getPackageName()));
        } catch (IllegalArgumentException e) {
            installer = "IllegalArgument";
        }
        String frameworkOk = "?";
        String other;
        try {
            android.content.Context system = createPackageContext("android", 0);
            frameworkOk = system.getPackageName() + ","
                    + system.getResources().getString(android.R.string.ok);
            createPackageContext("com.google.android.webview", 0);
            other = "found";
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            other = "NameNotFound";
        }
        Log.d(TAG, "packages installed=" + pm.getInstalledPackages(0).size() + ","
                + pm.getInstalledPackages(0).get(0).packageName + " apps="
                + pm.getInstalledApplications(0).size() + " installer=" + installer
                + " android=" + frameworkOk + " webview=" + other + " installs="
                + pm.canRequestPackageInstalls() + " signature="
                + checkSelfPermission("android.permission.INSTALL_PACKAGES") + ","
                + checkSelfPermission("android.permission.REQUEST_INSTALL_PACKAGES")
                + " installOp=" + getSystemService(android.app.AppOpsManager.class)
                        .checkOpNoThrow("android:request_install_packages",
                                android.os.Process.myUid(), getPackageName()));
        // A ParcelFileDescriptor's number, a dup of it, and detaching.
        try {
            java.io.File f = new java.io.File(getCacheDir(), "pfd");
            f.createNewFile();
            android.os.ParcelFileDescriptor p = android.os.ParcelFileDescriptor.open(f,
                    android.os.ParcelFileDescriptor.MODE_READ_ONLY);
            android.os.ParcelFileDescriptor copy = android.os.ParcelFileDescriptor.fromFd(
                    p.getFd());
            boolean distinct = p.getFd() >= 0 && copy.getFd() >= 0 && copy.getFd() != p.getFd();
            int detached = copy.detachFd();
            copy.close(); // detached: leaves the descriptor open
            boolean stillOpen = android.os.ParcelFileDescriptor.adoptFd(detached)
                    .getFileDescriptor().valid();
            p.close();
            Log.d(TAG, "pfd distinct=" + distinct + " detachedOpen=" + stillOpen);
            Log.d(TAG, "pfd owners " + DescriptorOwners.check(f));
        } catch (java.io.IOException | InterruptedException e) {
            Log.d(TAG, "pfd " + e);
        }
        tts.shutdown();
    }

    /** Storage stats: the prefix's volume, this app's APK and data directories. */
    private void storageStats() {
        android.app.usage.StorageStatsManager stats =
                getSystemService(android.app.usage.StorageStatsManager.class);
        java.util.UUID uuid = android.os.storage.StorageManager.UUID_DEFAULT;
        try {
            java.io.File file = new java.io.File(getCacheDir(), "stats.bin");
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(file)) {
                out.write(new byte[1000]);
            }
            android.app.usage.StorageStats own = stats.queryStatsForPackage(uuid,
                    getPackageName(), Process.myUserHandle());
            String other;
            try {
                stats.queryStatsForPackage(uuid, "com.example.missing", Process.myUserHandle());
                other = "found";
            } catch (android.content.pm.PackageManager.NameNotFoundException e) {
                other = "NameNotFound";
            }
            String badUuid;
            try {
                stats.getTotalBytes(java.util.UUID.randomUUID());
                badUuid = "found";
            } catch (java.io.IOException e) {
                badUuid = "IOException";
            }
            long total = stats.getTotalBytes(uuid);
            long free = stats.getFreeBytes(uuid);
            Log.d(TAG, "storageStats total=" + (total > 0) + " free=" + (free > 0 && free <= total)
                    + " app=" + (own.getAppBytes() == new java.io.File(
                            getApplicationInfo().sourceDir).length())
                    + " cache=" + (own.getCacheBytes() >= 1000)
                    + " data=" + (own.getDataBytes() >= own.getCacheBytes())
                    + " uid=" + (stats.queryStatsForUid(uuid, Process.myUid()).getAppBytes()
                            == own.getAppBytes())
                    + " other=" + other + " uuid=" + badUuid);
            file.delete();
        } catch (Exception e) {
            Log.d(TAG, "storageStats " + e);
        }
    }

    /** UI contexts: the Activity, its wrappers and window contexts; not the Application. */
    private void uiContexts() {
        Context app = getApplicationContext();
        Log.d(TAG, "uiContext activity=" + isUiContext()
                + " wrapper=" + new ContextWrapper(this).isUiContext()
                + " config=" + createConfigurationContext(new Configuration()).isUiContext()
                + " app=" + app.isUiContext()
                + " window=" + app.createWindowContext(2038, null).isUiContext()
                + " display=" + app.createDisplayContext(getDisplay()).isUiContext()
                + " device=" + getDeviceId() + "," + app.getDeviceId() + deviceListener());
    }

    /**
     * The input method service, whose one input method is the desktop's: soft input never
     * shows, the focused editor is not served; cursor anchor and editor info values
     * round-trip.
     */
    private void inputMethod() {
        android.view.inputmethod.InputMethodManager imm =
                getSystemService(android.view.inputmethod.InputMethodManager.class);
        android.widget.EditText edit = new android.widget.EditText(this);
        android.view.inputmethod.CursorAnchorInfo info =
                new android.view.inputmethod.CursorAnchorInfo.Builder()
                        .setSelectionRange(1, 3)
                        .setInsertionMarkerLocation(10, 2, 12, 14,
                                android.view.inputmethod.CursorAnchorInfo.FLAG_HAS_VISIBLE_REGION)
                        .addCharacterBounds(0, 1, 2, 3, 4, 1)
                        .build();
        android.view.inputmethod.EditorInfo ei = new android.view.inputmethod.EditorInfo();
        ei.setInitialSurroundingText("hello world");
        ei.initialSelStart = 6;
        ei.initialSelEnd = 11;
        Log.d(TAG, "ime same=" + (imm == getSystemService(INPUT_METHOD_SERVICE))
                + " show=" + imm.showSoftInput(edit, 0) + " hide="
                + imm.hideSoftInputFromWindow(null, 0) + " active=" + imm.isActive() + ","
                + imm.isActive(edit) + " methods=" + imm.getInputMethodList().size()
                + " anchor=" + info.getSelectionStart() + "-" + info.getSelectionEnd() + ","
                + info.getInsertionMarkerBaseline() + "," + info.getCharacterBounds(0) + ","
                + info.getCharacterBounds(1) + " editor=[" + ei.getInitialTextBeforeCursor(3, 0)
                + "|" + ei.getInitialSelectedText(0) + "|" + ei.getInitialTextAfterCursor(3, 0)
                + "]");
        android.view.InputDevice seat = android.view.InputDevice.getDevice(0);
        android.view.KeyEvent key = new android.view.KeyEvent(0, 0,
                android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_A, 0);
        Log.d(TAG, "input devices=" + java.util.Arrays.toString(
                android.view.InputDevice.getDeviceIds()) + " seat keyboard="
                + seat.supportsSource(android.view.InputDevice.SOURCE_KEYBOARD) + " mouse="
                + seat.supportsSource(android.view.InputDevice.SOURCE_MOUSE) + " virtual="
                + seat.isVirtual() + " x=" + seat.getMotionRange(android.view.MotionEvent.AXIS_X,
                        android.view.InputDevice.SOURCE_MOUSE).getMin() + " synthesized="
                + key.getDevice().isVirtual() + " none=" + android.view.InputDevice.getDevice(7));
        // Per-device fling limits: the usual ones for a reported axis, else no fling.
        android.view.ViewConfiguration vc = android.view.ViewConfiguration.get(this);
        int mouse = android.view.InputDevice.SOURCE_MOUSE;
        Log.d(TAG, "fling x=" + (vc.getScaledMinimumFlingVelocity(0,
                android.view.MotionEvent.AXIS_X, mouse) == vc.getScaledMinimumFlingVelocity())
                + "," + (vc.getScaledMaximumFlingVelocity(0, android.view.MotionEvent.AXIS_X,
                        mouse) == vc.getScaledMaximumFlingVelocity())
                + " rotary=" + vc.getScaledMinimumFlingVelocity(0,
                        android.view.MotionEvent.AXIS_SCROLL,
                        android.view.InputDevice.SOURCE_ROTARY_ENCODER) + ","
                + vc.getScaledMaximumFlingVelocity(7, android.view.MotionEvent.AXIS_X, mouse));
        android.hardware.input.InputManager im = (android.hardware.input.InputManager)
                getSystemService(INPUT_SERVICE);
        android.hardware.input.InputManager.InputDeviceListener listener =
                new android.hardware.input.InputManager.InputDeviceListener() {
                    @Override
                    public void onInputDeviceAdded(int id) {}

                    @Override
                    public void onInputDeviceChanged(int id) {}

                    @Override
                    public void onInputDeviceRemoved(int id) {}
                };
        im.registerInputDeviceListener(listener, null);
        im.unregisterInputDeviceListener(listener);
        Log.d(TAG, "input manager same=" + (im == getSystemService(
                android.hardware.input.InputManager.class)) + " ids="
                + java.util.Arrays.toString(im.getInputDeviceIds()) + " seat="
                + (im.getInputDevice(0) == seat) + " none=" + im.getInputDevice(7));
    }

    /** A HandlerThread runs posted work on its own looper and ends on quitSafely(). */
    private void handlerThread() {
        final boolean[] prepared = new boolean[1];
        final String[] ran = new String[1];
        HandlerThread thread = new HandlerThread("Worker") {
            @Override
            protected void onLooperPrepared() {
                prepared[0] = true;
            }
        };
        boolean before = thread.getLooper() == null;
        thread.start();
        Looper looper = thread.getLooper();
        new Handler(looper).post(() -> ran[0] = Thread.currentThread().getName()
                + " tid=" + (Process.myTid() == thread.getThreadId()));
        boolean quit = thread.quitSafely();
        try {
            thread.join(5000);
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }
        Log.d(TAG, "handlerThread before=" + before + " prepared=" + prepared[0]
                + " own=" + (looper != Looper.getMainLooper()) + " ran=" + ran[0]
                + " quit=" + quit + " alive=" + thread.isAlive()
                + " after=" + (thread.getLooper() == null));
    }

    // ---- configuration and window ----

    private void overrideConfiguration() {
        Configuration night = new Configuration();
        night.uiMode = Configuration.UI_MODE_NIGHT_YES | Configuration.UI_MODE_TYPE_NORMAL;
        ContextThemeWrapper wrapper = new ContextThemeWrapper(this, 0);
        wrapper.applyOverrideConfiguration(night);
        String again;
        try {
            wrapper.applyOverrideConfiguration(night);
            again = "accepted";
        } catch (IllegalStateException e) {
            again = "IllegalState";
        }
        Log.d(TAG, "override wrapper=" + isNight(wrapper) + " base=" + isNight(this)
                + " created=" + isNight(createConfigurationContext(night)) + " again=" + again);
    }

    private static boolean isNight(Context c) {
        return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    private void transitions() {
        Window w = getWindow();
        w.setEnterTransition(new Fade());
        w.setExitTransition(new Slide(Gravity.START));
        AutoTransition auto = new AutoTransition();
        w.setSharedElementEnterTransition(auto);
        Log.d(TAG, "transitions feature=" + w.hasFeature(Window.FEATURE_ACTIVITY_TRANSITIONS)
                + " return=" + w.getReturnTransition().getClass().getSimpleName()
                + " reenter=" + w.getReenterTransition().getClass().getSimpleName()
                + " auto=" + auto.getTransitionCount()
                + (auto.getOrdering() == TransitionSet.ORDERING_SEQUENTIAL ? " sequential" : ""));
        transitionXml();
    }

    /** A transition set inflated from res/transition/sweep.xml, and a Scene entered from a layout. */
    private void transitionXml() {
        android.content.res.Resources res = getResources();
        TransitionSet set = (TransitionSet) android.transition.TransitionInflater.from(this)
                .inflateTransition(res.getIdentifier("sweep", "transition", getPackageName()));
        Fade fade = (Fade) set.getTransitionAt(0);
        android.transition.ChangeBounds bounds =
                (android.transition.ChangeBounds) set.getTransitionAt(1);
        Slide slide = (Slide) set.getTransitionAt(2);
        android.transition.ChangeTransform transform =
                (android.transition.ChangeTransform) set.getTransitionAt(3);
        android.transition.ArcMotion arc =
                (android.transition.ArcMotion) set.getTransitionAt(4).getPathMotion();
        int textId = res.getIdentifier("scene_text", "id", getPackageName());

        android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        android.transition.Scene scene = android.transition.Scene.getSceneForLayout(root,
                res.getIdentifier("scene_text", "layout", getPackageName()), this);
        boolean[] entered = {false};
        scene.setEnterAction(() -> entered[0] = true);
        android.transition.TransitionManager.go(scene, set);
        Log.d(TAG, "transitionXml count=" + set.getTransitionCount() + " ordering="
                + set.getOrdering() + " duration=" + set.getDuration() + " fade=" + fade.getMode()
                + " delay=" + fade.getStartDelay() + " clip=" + bounds.getResizeClip()
                + " target=" + bounds.getTargetIds().equals(java.util.Arrays.asList(textId))
                + " edge=" + slide.getSlideEdge() + " reparent=" + transform.getReparent()
                + " arc=" + arc.getMaximumAngle() + " scene="
                + (android.transition.Scene.getCurrentScene(root) == scene) + "," + entered[0]
                + "," + (root.getChildAt(0).getId() == textId) + " same="
                + (android.transition.Scene.getSceneForLayout(root, res.getIdentifier(
                        "scene_text", "layout", getPackageName()), this) == scene));
    }

    /**
     * A Toolbar and the decor action bar. Read during onCreate, the bar has no title yet: as on
     * AOSP, the window gets the activity's title in onPostCreate.
     */
    private void toolbar() {
        Toolbar toolbar = new Toolbar(this);
        toolbar.setTitle("T");
        toolbar.setSubtitle("S");
        toolbar.getMenu().add("one").setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS);
        toolbar.getMenu().add("two");
        String setBar;
        try {
            setActionBar(toolbar);
            setBar = "ok";
        } catch (IllegalStateException e) {
            setBar = "IllegalState";
        }
        Log.d(TAG, "toolbar " + toolbar.getTitle() + "/" + toolbar.getSubtitle()
                + " menu=" + toolbar.getMenu().size() + " setActionBar=" + setBar
                + " bar=" + getActionBar().getTitle() + "," + getActionBar().isShowing());
    }

    // ---- system services ----

    /** JobScheduler bookkeeping (a job far in the future, so it never runs here). */
    private void jobs() {
        JobScheduler js = (JobScheduler) getSystemService(JOB_SCHEDULER_SERVICE);
        JobInfo job = new JobInfo.Builder(7, new ComponentName(this, "com.example.system.Jobs"))
                .setMinimumLatency(3_600_000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .build();
        int result = js.schedule(job);
        JobScheduler sync = js.forNamespace("sync");
        sync.schedule(new JobInfo.Builder(7, job.getService()).setPeriodic(1).build());
        String line = "jobs schedule=" + (result == JobScheduler.RESULT_SUCCESS)
                + " pending=" + js.getPendingJob(7) + " all=" + js.getAllPendingJobs().size()
                + " reason=" + js.getPendingJobReason(7)
                + " period=" + sync.getPendingJob(7).getIntervalMillis()
                + " same=" + (getSystemService(JobScheduler.class) == js);
        js.cancel(7);
        line += " cancelled=" + js.getPendingJob(7) + " sync=" + sync.getAllPendingJobs().size();
        js.cancelInAllNamespaces();
        Log.d(TAG, line + " all=" + sync.getAllPendingJobs().size());
    }

    private void wifi() {
        WifiManager wifi = (WifiManager) getSystemService(WIFI_SERVICE);
        // The radio and connection are the host's (see Networks); without a location
        // permission the network's name stays hidden either way.
        Log.d(TAG, "wifi scans=" + wifi.getScanResults().size() + " scan=" + wifi.startScan()
                + " ssid=" + wifi.getConnectionInfo().getSSID()
                + " mac=" + wifi.getConnectionInfo().getMacAddress()
                + " 5ghz=" + wifi.is5GHzBandSupported() + " locks=" + wifiLocks(wifi)
                + " dhcpIp=" + (wifi.getDhcpInfo().ipAddress
                        == wifi.getConnectionInfo().getIpAddress()));
        wifiFeatures(wifi);
    }

    /**
     * The Wi-Fi service's other answers for a station without optional features: chip features
     * off, TDLS sessions none, network suggestions and hotspots need CHANGE_WIFI_STATE (this app
     * holds only ACCESS_WIFI_STATE), settings-only calls refused, a state listener kept.
     */
    private void wifiFeatures(WifiManager wifi) {
        StringBuilder sb = new StringBuilder("wifi features");
        sb.append(" wpa3=").append(wifi.isWpa3SaeSupported())
                .append(" tdls=").append(wifi.isTdlsSupported())
                .append(" staAp=").append(wifi.isStaApConcurrencySupported())
                .append(" passpoint=").append(wifi.isWifiPasspointEnabled())
                .append(" pno=").append(wifi.isPreferredNetworkOffloadSupported())
                .append(" multiInternet=").append(wifi.getStaConcurrencyForMultiInternetMode())
                .append(" maxSuggestions=").append(wifi.getMaxNumberOfNetworkSuggestionsPerApp())
                .append(" addNull=").append(wifi.addNetwork(null));
        final int[] sessions = {-2};
        wifi.getNumberOfEnabledTdlsSessions(Runnable::run, n -> sessions[0] = n);
        sb.append(" tdlsSessions=").append(sessions[0]);
        try {
            wifi.addNetworkSuggestions(new java.util.ArrayList<>());
            sb.append(" suggest=ok");
        } catch (SecurityException e) {
            sb.append(" suggest=Security");
        }
        try {
            wifi.startLocalOnlyHotspot(new WifiManager.LocalOnlyHotspotCallback(), null);
            sb.append(" hotspot=ok");
        } catch (SecurityException e) {
            sb.append(" hotspot=Security");
        }
        try {
            wifi.allowAutojoinGlobal(false);
            sb.append(" autojoin=ok");
        } catch (SecurityException e) {
            sb.append(" autojoin=Security");
        }
        WifiManager.WifiStateChangedListener listener = () -> { };
        wifi.addWifiStateChangedListener(Runnable::run, listener);
        wifi.removeWifiStateChangedListener(listener);
        android.os.Parcel parcel = android.os.Parcel.obtain();
        new WifiManager.AddNetworkResult(
                WifiManager.AddNetworkResult.STATUS_NO_PERMISSION, -1).writeToParcel(parcel, 0);
        parcel.setDataPosition(0);
        WifiManager.AddNetworkResult back =
                WifiManager.AddNetworkResult.CREATOR.createFromParcel(parcel);
        parcel.recycle();
        sb.append(" result=").append(back.statusCode).append(',').append(back.networkId);
        Log.d(TAG, sb.toString());
    }

    /**
     * The Bluetooth service: one always-off adapter (getDefaultAdapter and the manager's), the
     * feature reported, remote devices by address only (never reachable), the enable request
     * declined (onActivityResult) and the nearby-devices permissions requestable.
     */
    private void bluetooth() {
        android.bluetooth.BluetoothManager bm =
                getSystemService(android.bluetooth.BluetoothManager.class);
        android.bluetooth.BluetoothAdapter a = bm.getAdapter();
        String socket;
        android.bluetooth.BluetoothDevice d = a.getRemoteDevice("00:11:22:AA:BB:CC");
        try {
            d.createRfcommSocketToServiceRecord(java.util.UUID.randomUUID());
            socket = "opened";
        } catch (java.io.IOException e) {
            socket = "IOException";
        }
        Parcel p = Parcel.obtain();
        d.writeToParcel(p, 0);
        p.setDataPosition(0);
        boolean parcel = android.bluetooth.BluetoothDevice.CREATOR.createFromParcel(p).equals(d);
        p.recycle();
        Log.d(TAG, "bluetooth same=" + (a == android.bluetooth.BluetoothAdapter.getDefaultAdapter()
                && bm == getSystemService(BLUETOOTH_SERVICE))
                + " feature=" + getPackageManager().hasSystemFeature("android.hardware.bluetooth")
                + " le=" + getPackageManager().hasSystemFeature("android.hardware.bluetooth_le")
                + " enabled=" + a.isEnabled() + " state=" + a.getState()
                + " enable=" + a.enable() + " discovery=" + a.startDiscovery() + ","
                + a.isDiscovering() + " bonded=" + a.getBondedDevices().size()
                + " address=" + a.getAddress() + " scanner=" + a.getBluetoothLeScanner()
                + " valid=" + android.bluetooth.BluetoothAdapter.checkBluetoothAddress(
                        "00:11:22:AA:BB:CC")
                + "," + android.bluetooth.BluetoothAdapter.checkBluetoothAddress("00:11:22:aa:bb:cc")
                + " device=" + d + "," + d.getName() + "," + d.getBondState()
                + " socket=" + socket + " parcel=" + parcel
                + " gatt=" + bm.getConnectedDevices(android.bluetooth.BluetoothProfile.GATT).size());
        startActivityForResult(
                new Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE), 7);
        requestPermissions(new String[] {"android.permission.BLUETOOTH_CONNECT",
                "android.permission.BLUETOOTH_SCAN"}, 8);
    }

    /** The Bluetooth enable request's answer: declined. */
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        Log.d("Bluetooth", "result " + requestCode + " " + resultCode + " " + data);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
            int[] grantResults) {
        Log.d("Bluetooth", "permissions " + requestCode + " " + Arrays.toString(grantResults)
                + " normal=" + checkSelfPermission("android.permission.BLUETOOTH") + ","
                + checkSelfPermission("android.permission.BLUETOOTH_ADMIN"));
    }

    private void accounts() {
        AccountManager accounts = AccountManager.get(this);
        int[] updates = {0};
        accounts.addOnAccountsUpdatedListener(a -> updates[0] += 1 + a.length, null, false);
        Log.d(TAG, "accounts all=" + accounts.getAccounts().length
                + " byType=" + accounts.getAccountsByType("com.example").length
                + " authenticators=" + accounts.getAuthenticatorTypes().length
                + " same=" + (accounts == AccountManager.get(getApplicationContext()))
                + " updates=" + updates[0]);
    }

    /**
     * The default trust manager takes any key exchange name, as Android's: TLS 1.3 as an app's
     * own conscrypt names it ("GENERIC") and "RSA" for an ECDSA leaf; an empty one is refused.
     */
    private void trustAuthTypes() {
        String line = "trustAuthTypes";
        try {
            java.security.cert.CertificateFactory cf =
                    java.security.cert.CertificateFactory.getInstance("X.509");
            java.security.cert.X509Certificate ca = (java.security.cert.X509Certificate)
                    cf.generateCertificate(new java.io.ByteArrayInputStream(
                            android.util.Base64.decode(TEST_CA, 0)));
            java.security.cert.X509Certificate leaf = (java.security.cert.X509Certificate)
                    cf.generateCertificate(new java.io.ByteArrayInputStream(
                            android.util.Base64.decode(TEST_LEAF, 0)));
            java.security.KeyStore ks = java.security.KeyStore.getInstance(
                    java.security.KeyStore.getDefaultType());
            ks.load(null, null);
            ks.setCertificateEntry("ca", ca);
            javax.net.ssl.TrustManagerFactory factory = javax.net.ssl.TrustManagerFactory
                    .getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm());
            factory.init(ks);
            javax.net.ssl.X509TrustManager tm =
                    (javax.net.ssl.X509TrustManager) factory.getTrustManagers()[0];
            java.security.cert.X509Certificate[] chain = {leaf, ca};
            for (String authType : new String[] {"GENERIC", "RSA", "ECDHE_ECDSA", ""}) {
                try {
                    tm.checkServerTrusted(chain, authType);
                    line += " " + authType + "=ok";
                } catch (Exception e) {
                    line += " " + authType + "=" + e.getClass().getSimpleName();
                }
            }
        } catch (Exception e) {
            line += " " + e;
        }
        Log.d(TAG, line);
    }

    /** A test CA and an ECDSA leaf it issued (digitalSignature, serverAuth), valid to 2126. */
    private static final String TEST_CA = "MIIBfDCCASKgAwIBAgIUc6kR74F87mHFFc/gaOQ2gAsOv1UwCgYIKoZIzj0EAwIwGzEZMBcGA1UEAwwQRHJvaWR1aW4gVGVzdCBDQTAgFw0yNjExMjYxNzQzMjZaGA8yMTI2MTEwMjE3NDMyNlowGzEZMBcGA1UEAwwQRHJvaWR1aW4gVGVzdCBDQTBZMBMGByqGSM49AgEGCCqGSM49AwEHA0IABHT197GHUJtgODtbxJl0QzA4b4iP+Pj3QM2Q+p9nAxlSnHL3BFkB6UXNZGavG7s1OBiT8zqA79q1JMiwgaAma8ejQjBAMB0GA1UdDgQWBBS8ag0SHA9KEa91Xx3AtnaJPqEViDAPBgNVHRMBAf8EBTADAQH/MA4GA1UdDwEB/wQEAwIBBjAKBggqhkjOPQQDAgNIADBFAiBFY/3Or5Q+3Iy23Ip4/iwOzqQxfKJmSDmClt9tdAeISwIhAPsvK0Ox0DerbbEbvB253Tp4D1RgH1xuK6z4k37VxZzy";
    private static final String TEST_LEAF = "MIIBfzCCASWgAwIBAgIUQpuZLDvSIKC78Hmnv0UUve2J2gIwCgYIKoZIzj0EAwIwGzEZMBcGA1UEAwwQRHJvaWR1aW4gVGVzdCBDQTAgFw0yNjExMjYxNzQzMjZaGA8yMTI2MTEwMjE3NDMyNlowFjEUMBIGA1UEAwwLZXhhbXBsZS5jb20wWTATBgcqhkjOPQIBBggqhkjOPQMBBwNCAASoR4GBTAyj85C34skeFkgfWjHGpRNEiyypX0FdxzoRfdkJPlQVlMTi0e/SDodVueuQRLOsLTfOon0s80jgB8cpo0owSDAJBgNVHRMEAjAAMA4GA1UdDwEB/wQEAwIHgDATBgNVHSUEDDAKBggrBgEFBQcDATAWBgNVHREEDzANggtleGFtcGxlLmNvbTAKBggqhkjOPQQDAgNIADBFAiEAnsrX315OGfVcZlV/KXw9/0x+sIJK2102Lr0WKO+9JjICIGd4qvFeZT2UEBszzHiTR8zPuTrcK4WKNq17QfjqkVlh";

    /** X509TrustManagerExtensions over a host trust manager: trusted chain, rejection. */
    private void trust() {
        try {
            javax.net.ssl.TrustManagerFactory factory = javax.net.ssl.TrustManagerFactory
                    .getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm());
            factory.init((java.security.KeyStore) null);
            final java.security.cert.X509Certificate root =
                    ((javax.net.ssl.X509TrustManager) factory.getTrustManagers()[0]).getAcceptedIssuers()[0];
            final boolean[] accept = {true};
            final String[] authType = {null};
            javax.net.ssl.X509TrustManager tm = new javax.net.ssl.X509TrustManager() {
                public void checkClientTrusted(java.security.cert.X509Certificate[] c, String a) {}
                public void checkServerTrusted(java.security.cert.X509Certificate[] c, String a)
                        throws java.security.cert.CertificateException {
                    authType[0] = a;
                    if (!accept[0]) throw new java.security.cert.CertificateException("rejected");
                }
                public java.security.cert.X509Certificate[] getAcceptedIssuers() {
                    return new java.security.cert.X509Certificate[] {root};
                }
            };
            android.net.http.X509TrustManagerExtensions ext = new android.net.http.X509TrustManagerExtensions(tm);
            java.util.List<java.security.cert.X509Certificate> chain =
                    ext.checkServerTrusted(new java.security.cert.X509Certificate[] {root}, "RSA", "example.com");
            String line = "trust chain=" + chain.size() + "," + (chain.get(0) == root)
                    + " same=" + ext.isSameTrustConfiguration("a.example", "b.example")
                    + " user=" + ext.isUserAddedCertificate(root) + " auth=" + authType[0];
            accept[0] = false;
            try {
                ext.checkServerTrusted(new java.security.cert.X509Certificate[] {root}, "RSA", "example.com");
            } catch (java.security.cert.CertificateException e) {
                line += " " + e.getMessage();
            }
            Log.d(TAG, line);
        } catch (Exception e) {
            Log.d(TAG, "trust " + e);
        }
    }

    /**
     * What a Play client reports about the device: resource locales, shared libraries, input
     * and GL configuration; the app's web-link domains (none verified); archived packages.
     */
    private void deviceInfo() {
        android.content.pm.PackageManager pm = getPackageManager();
        java.util.List<String> locales = java.util.Arrays.asList(getAssets().getLocales());
        java.util.List<String> sorted = new java.util.ArrayList<>(locales);
        java.util.Collections.sort(sorted);
        android.content.pm.ConfigurationInfo config =
                getSystemService(android.app.ActivityManager.class).getDeviceConfigurationInfo();
        android.content.pm.verify.domain.DomainVerificationManager domains = getSystemService(
                android.content.pm.verify.domain.DomainVerificationManager.class);
        String line = "deviceInfo locales=" + (locales.size() > 50) + "," + locales.contains("en-US")
                + "," + locales.contains("sr-Latn") + "," + locales.contains("fil") + ","
                + locales.contains("") + "," + sorted.equals(locales)
                + " libs=" + pm.getSystemSharedLibraryNames().length
                + " config=" + config.reqTouchScreen + "," + config.reqKeyboardType + ","
                + config.reqInputFeatures + "," + config.getGlEsVersion()
                + " archived=" + pm.getArchivedPackage(getPackageName());
        java.util.List<String> holding = new java.util.ArrayList<>();
        for (android.content.pm.PackageInfo p : pm.getPackagesHoldingPermissions(
                new String[] {"android.permission.READ_SMS", "android.permission.BLUETOOTH"}, 0)) {
            holding.add(p.packageName);
        }
        line += " holding=" + holding + "," + pm.getPackagesHoldingPermissions(
                new String[] {"android.permission.READ_SMS"}, 0).size();
        try {
            android.content.pm.verify.domain.DomainVerificationUserState state =
                    domains.getDomainVerificationUserState(getPackageName());
            line += " domains=" + state.getHostToStateMap() + "," + state.isLinkHandlingAllowed()
                    + "," + state.getPackageName();
            domains.getDomainVerificationUserState("com.example.other");
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            line += " other=NameNotFound";
        }
        Log.d(TAG, line);
    }

    private static String wifiLocks(WifiManager wifi) {
        WifiManager.WifiLock lock = wifi.createWifiLock("w");
        lock.acquire();
        lock.acquire();
        lock.release();
        String line = lock.isHeld() + ",";
        lock.release();
        line += lock.isHeld();
        try {
            lock.release();
        } catch (RuntimeException e) {
            line += ",under";
        }
        WifiManager.MulticastLock multicast = wifi.createMulticastLock("m");
        multicast.setReferenceCounted(false);
        multicast.acquire();
        multicast.acquire();
        multicast.release();
        multicast.release();
        return line + "," + multicast.isHeld();
    }

    private ShortcutInfo shortcut(String id, int rank) {
        return new ShortcutInfo.Builder(this, id).setShortLabel("Label " + id)
                .setIntent(new Intent(Intent.ACTION_VIEW).setClass(this, MainActivity.class))
                .setRank(rank).build();
    }

    private void shortcuts() {
        ShortcutManager sm = getSystemService(ShortcutManager.class);
        sm.setDynamicShortcuts(Arrays.asList(shortcut("a", 0), shortcut("b", 1)));
        sm.addDynamicShortcuts(Collections.singletonList(shortcut("c", 2)));
        sm.addDynamicShortcuts(Collections.singletonList(shortcut("a", 3)));
        sm.reportShortcutUsed("a");
        List<String> ids = new ArrayList<>();
        for (ShortcutInfo s : sm.getDynamicShortcuts()) {
            ids.add(s.getId() + ":" + s.getRank() + (s.isDynamic() ? "d" : ""));
        }
        String noAction;
        try {
            sm.addDynamicShortcuts(Collections.singletonList(new ShortcutInfo.Builder(this, "x")
                    .setShortLabel("X").setIntent(new Intent()).build()));
            noAction = "accepted";
        } catch (IllegalArgumentException e) {
            noAction = "IllegalArgument";
        }
        ShortcutInfo first = sm.getDynamicShortcuts().get(0);
        sm.removeDynamicShortcuts(Collections.singletonList("b"));
        int afterRemove = sm.getDynamicShortcuts().size();
        sm.removeAllDynamicShortcuts();
        Log.d(TAG, "shortcuts " + ids + " pkg=" + first.getPackage().equals(getPackageName())
                + " label=" + first.getShortLabel() + " action=" + first.getIntent().getAction()
                + " noAction=" + noAction + " afterRemove=" + afterRemove + " cleared="
                + sm.getDynamicShortcuts().size() + " max=" + sm.getMaxShortcutCountPerActivity()
                + " pin=" + sm.isRequestPinShortcutSupported() + " same="
                + (sm == getApplicationContext().getSystemService(Context.SHORTCUT_SERVICE)));
    }

    private void users() {
        UserHandle me = Process.myUserHandle();
        String hidden;
        try {
            hidden = UserHandle.class.getMethod("myUserId").invoke(null) + ","
                    + UserHandle.class.getMethod("getIdentifier").invoke(me);
        } catch (ReflectiveOperationException e) {
            hidden = e.toString();
        }
        Parcel parcel = Parcel.obtain();
        me.writeToParcel(parcel, 0);
        parcel.setDataPosition(0);
        boolean parceled = me.equals(UserHandle.CREATOR.createFromParcel(parcel));
        parcel.recycle();
        PendingIntent pi = PendingIntent.getBroadcast(this, 0, new Intent("users"),
                PendingIntent.FLAG_IMMUTABLE);
        UserManager um = (UserManager) getSystemService(USER_SERVICE);
        Log.d(TAG, "users me=" + me + " hidden=" + hidden + " parcel=" + parceled
                + " forUid=" + me.equals(UserHandle.getUserHandleForUid(Process.myUid()))
                + " binder=" + me.equals(Binder.getCallingUserHandle())
                + " creator=" + me.equals(pi.getCreatorUserHandle())
                + " service=" + (um == getSystemService(UserManager.class))
                + " unlocked=" + um.isUserUnlocked() + " profiles=" + um.getUserProfiles()
                + " managed=" + um.isManagedProfile() + " name=" + um.getUserName());
        pi.cancel();
    }

    /** The inert audio and widget services. */
    private void audio() {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        int before = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        am.setStreamVolume(AudioManager.STREAM_MUSIC, 9, 0);
        int set = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        am.setStreamVolume(AudioManager.STREAM_MUSIC, 99, 0);
        AudioFocusRequest request = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAcceptsDelayedFocusGain(true).build();
        int stream = getVolumeControlStream();
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        AppWidgetManager widgets = AppWidgetManager.getInstance(this);
        widgets.updateAppWidget(new int[] {1}, null);
        Log.d(TAG, "audio music=" + before + "/" + am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                + " set=" + set + " clamped=" + am.getStreamVolume(AudioManager.STREAM_MUSIC)
                + " focus=" + am.requestAudioFocus(request) + "," + request.getFocusGain() + ","
                + request.acceptsDelayedFocusGain() + "," + am.abandonAudioFocusRequest(request)
                + " music=" + am.isMusicActive() + " ringer=" + am.getRingerMode()
                + " devices=" + am.getDevices(AudioManager.GET_DEVICES_ALL).length
                + " same=" + (getSystemService(AudioManager.class) == am)
                + " stream=" + stream + "," + getVolumeControlStream()
                + " widgets ids=" + widgets.getAppWidgetIds(new ComponentName(this,
                        MainActivity.class)).length
                + " pin=" + widgets.isRequestPinAppWidgetSupported()
                + " providers=" + widgets.getInstalledProviders().size()
                + " same=" + (getSystemService(APPWIDGET_SERVICE) == widgets));
    }

    /**
     * What a VoIP call (WebRTC, Telegram) asks of the platform: the communication audio mode
     * and its listener, speakerphone and Bluetooth SCO (off), the communication device (the
     * speaker), output properties, platform effects (none), focus for a voice call, the
     * microphone mute flag, device callbacks, no proximity wake lock or sensor, an idle call
     * state, no Telecom feature, and a CallStyle notification's extras.
     */
    private void call() {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        StringBuilder sb = new StringBuilder("call mode=").append(am.getMode());
        final int[] heard = {-1};
        AudioManager.OnModeChangedListener modes = mode -> heard[0] = mode;
        am.addOnModeChangedListener(Runnable::run, modes);
        am.setMode(AudioManager.MODE_IN_COMMUNICATION);
        sb.append(',').append(am.getMode()).append(" heard=").append(heard[0]);
        am.removeOnModeChangedListener(modes);
        sb.append(" speaker=").append(am.isSpeakerphoneOn());
        am.setSpeakerphoneOn(true);
        sb.append(',').append(am.isSpeakerphoneOn());
        am.setSpeakerphoneOn(false);
        am.startBluetoothSco();
        sb.append(" sco=").append(am.isBluetoothScoOn()).append(',')
                .append(am.isBluetoothScoAvailableOffCall());
        am.stopBluetoothSco();
        java.util.List<android.media.AudioDeviceInfo> comms = am.getAvailableCommunicationDevices();
        sb.append(" comm=").append(am.getCommunicationDevice().getType()).append(",[");
        for (android.media.AudioDeviceInfo d : comms) {
            sb.append(d.getType());
        }
        sb.append("],").append(am.setCommunicationDevice(comms.get(0)));
        am.clearCommunicationDevice();
        sb.append(" props=").append(am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE))
                .append(',').append(am.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER));
        sb.append(" effects=").append(android.media.audiofx.AcousticEchoCanceler.isAvailable())
                .append(',').append(android.media.audiofx.NoiseSuppressor.isAvailable())
                .append(',').append(android.media.audiofx.AutomaticGainControl.isAvailable())
                .append(',').append(android.media.audiofx.AudioEffect.queryEffects().length)
                .append(',').append(android.media.audiofx.AcousticEchoCanceler.create(1) == null)
                .append(',').append(android.media.audiofx.AudioEffect.EFFECT_TYPE_AEC);
        AudioFocusRequest focus = new AudioFocusRequest.Builder(
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(new android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build())
                .build();
        sb.append(" focus=").append(am.requestAudioFocus(focus));
        am.abandonAudioFocusRequest(focus);
        am.setMicrophoneMute(true);
        sb.append(" mute=").append(am.isMicrophoneMute());
        am.setMicrophoneMute(false);
        sb.append(',').append(am.isMicrophoneMute());
        HandlerThread devices = new HandlerThread("devices");
        devices.start();
        java.util.concurrent.CountDownLatch added = new java.util.concurrent.CountDownLatch(1);
        final int[] count = {-1};
        android.media.AudioDeviceCallback cb = new android.media.AudioDeviceCallback() {
            @Override
            public void onAudioDevicesAdded(android.media.AudioDeviceInfo[] all) {
                count[0] = all.length;
                added.countDown();
            }
        };
        am.registerAudioDeviceCallback(cb, new Handler(devices.getLooper()));
        try {
            added.await(5, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        am.unregisterAudioDeviceCallback(cb);
        devices.quitSafely();
        sb.append(" devices=").append(count[0]).append(',')
                .append(am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)[0].getType());
        am.setMode(AudioManager.MODE_NORMAL);
        android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
        android.hardware.SensorManager sensors =
                (android.hardware.SensorManager) getSystemService(SENSOR_SERVICE);
        android.telephony.TelephonyManager tm =
                (android.telephony.TelephonyManager) getSystemService(TELEPHONY_SERVICE);
        sb.append(" proximity=").append(pm.isWakeLockLevelSupported(
                        android.os.PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK))
                .append(',').append(sensors.getDefaultSensor(
                        android.hardware.Sensor.TYPE_PROXIMITY))
                .append(" callState=").append(tm.getCallState())
                .append(" telecom=").append(getPackageManager().hasSystemFeature(
                        android.content.pm.PackageManager.FEATURE_TELECOM));
        android.app.Person caller = new android.app.Person.Builder().setName("Ada").build();
        PendingIntent pi = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        android.app.Notification n = new android.app.Notification.Builder(this, "calls")
                .setSmallIcon(android.R.drawable.sym_call_incoming)
                .setStyle(android.app.Notification.CallStyle.forIncomingCall(caller, pi, pi)
                        .setIsVideo(true))
                .build();
        sb.append(" style=").append(n.extras.getInt(android.app.Notification.EXTRA_CALL_TYPE))
                .append(',').append(n.extras.getBoolean(android.app.Notification.EXTRA_CALL_IS_VIDEO))
                .append(',').append(((android.app.Person) n.extras.getParcelable(
                        android.app.Notification.EXTRA_CALL_PERSON)).getName())
                .append(',').append(n.extras.getParcelable(
                        android.app.Notification.EXTRA_HANG_UP_INTENT) == null);
        android.os.VibrationAttributes ring = new android.os.VibrationAttributes.Builder()
                .setUsage(android.os.VibrationAttributes.USAGE_RINGTONE).build();
        sb.append(" vibration=").append(ring.getUsage()).append(',').append(ring.getUsageClass())
                .append(',').append(new android.os.VibrationAttributes.Builder(
                        new android.media.AudioAttributes.Builder().setUsage(
                                android.media.AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build())
                        .build().equals(ring));
        Log.d(TAG, sb.toString());
    }

    /**
     * PixelCopy of this window before its first layout: an immutable destination is refused,
     * and the copy reports no data through the listener's Handler.
     */
    private void pixelCopy() {
        StringBuilder sb = new StringBuilder("pixelcopy immutable=");
        android.graphics.Bitmap fixed = android.graphics.Bitmap.createBitmap(
                new int[] {0}, 1, 1, android.graphics.Bitmap.Config.ARGB_8888);
        try {
            android.view.PixelCopy.request(getWindow(), fixed, status -> { }, null);
            sb.append("accepted");
        } catch (IllegalArgumentException e) {
            sb.append("IllegalArgumentException");
        }
        getWindow().getDecorView(); // PixelCopy refuses a window without one
        HandlerThread thread = new HandlerThread("pixelcopy");
        thread.start();
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        final int[] result = {-1};
        final boolean[] onHandler = {false};
        android.view.PixelCopy.request(getWindow(), android.graphics.Bitmap.createBitmap(4, 4,
                android.graphics.Bitmap.Config.ARGB_8888), status -> {
                    result[0] = status;
                    onHandler[0] = Looper.myLooper() == thread.getLooper();
                    done.countDown();
                }, new Handler(thread.getLooper()));
        try {
            done.await(5, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        thread.quitSafely();
        Log.d(TAG, sb.append(" unlaid=").append(result[0]).append(',').append(onHandler[0])
                .toString());
    }

    /** The inert phone, subscription and telecom services. */
    private void telephony() {
        android.telephony.TelephonyManager tm =
                (android.telephony.TelephonyManager) getSystemService(TELEPHONY_SERVICE);
        tm.listen(new android.telephony.PhoneStateListener() {
            @Override
            public void onCallStateChanged(int state, String number) {
                Log.d(TAG, "telephony unexpected call state");
            }
        }, android.telephony.PhoneStateListener.LISTEN_CALL_STATE);
        android.telephony.SubscriptionManager sm =
                getSystemService(android.telephony.SubscriptionManager.class);
        sm.addOnSubscriptionsChangedListener(
                new android.telephony.SubscriptionManager.OnSubscriptionsChangedListener());
        android.telecom.TelecomManager tc =
                (android.telecom.TelecomManager) getSystemService(TELECOM_SERVICE);
        Log.d(TAG, "telephony type=" + tm.getPhoneType() + " sim=" + tm.getSimState()
                + " operator=[" + tm.getNetworkOperatorName() + "] line1=" + tm.getLine1Number()
                + " voice=" + tm.isVoiceCapable() + " sms=" + tm.isSmsCapable() + " country="
                + tm.getNetworkCountryIso().equals(java.util.Locale.getDefault().getCountry()
                        .toLowerCase(java.util.Locale.ROOT))
                + " sub=" + (tm.createForSubscriptionId(3) == tm)
                + " same=" + (getSystemService(android.telephony.TelephonyManager.class) == tm)
                + " subs=" + sm.getActiveSubscriptionInfoList().size() + ","
                + sm.getActiveSubscriptionInfoCount() + " defaults="
                + android.telephony.SubscriptionManager.getDefaultSubscriptionId() + ","
                + android.telephony.SubscriptionManager.getDefaultSmsSubscriptionId() + ","
                + android.telephony.SubscriptionManager.getDefaultVoiceSubscriptionId() + ","
                + android.telephony.SubscriptionManager.getDefaultDataSubscriptionId()
                + " from=" + (android.telephony.SubscriptionManager.from(this) == sm)
                + " dialer=" + tc.getDefaultDialerPackage() + " inCall=" + tc.isInCall());
        // No modem: identifiers are refused (target 35, no privileged permission), carrier
        // answers are empty, cell info arrives empty, SMS sending is unsupported.
        final StringBuilder cells = new StringBuilder();
        tm.requestCellInfoUpdate(Runnable::run,
                new android.telephony.TelephonyManager.CellInfoCallback() {
                    @Override
                    public void onCellInfo(java.util.List<android.telephony.CellInfo> list) {
                        cells.append(list.size());
                    }
                });
        String sms;
        try {
            android.telephony.SmsManager.getDefault().sendTextMessage("5551234", null, "hi",
                    null, null);
            sms = "sent";
        } catch (UnsupportedOperationException e) {
            sms = e.getMessage();
        }
        String number;
        try {
            number = "[" + sm.getPhoneNumber(1) + "]";
        } catch (SecurityException e) {
            number = "SecurityException";
        }
        Log.d(TAG, "telephony2 deviceId=" + refused(tm::getDeviceId) + " imei="
                + refused(tm::getImei) + " subscriber=" + refused(tm::getSubscriberId)
                + " carrier=" + tm.getSimCarrierId() + "," + tm.getSimCarrierIdName()
                + " signal=" + tm.getSignalStrength() + " service=" + tm.getServiceState()
                + " cells=" + cells + " activity=" + tm.getDataActivity() + " emergency="
                + tm.isEmergencyNumber("911") + " privileges=" + tm.hasCarrierPrivileges()
                + " sms=" + sms + " smsSub=" + android.telephony.SmsManager.getDefault()
                        .getSubscriptionId()
                + " number=" + number);
        android.text.SpannableStringBuilder typed = new android.text.SpannableStringBuilder();
        android.telephony.PhoneNumberFormattingTextWatcher watcher =
                new android.telephony.PhoneNumberFormattingTextWatcher("US");
        typed.setSpan(watcher, 0, 0, android.text.Spanned.SPAN_INCLUSIVE_INCLUSIVE);
        typed.append("6502530000");
        Log.d(TAG, "phoneNumbers watcher=" + typed + " strip=" + android.telephony.PhoneNumberUtils.stripSeparators(
                "(650) 253-0000 x1") + " normalize="
                + android.telephony.PhoneNumberUtils.normalizeNumber("+1 (650) 25-FLOWER")
                + " us=" + android.telephony.PhoneNumberUtils.formatNumber("6502530000", "US")
                + " jp=" + android.telephony.PhoneNumberUtils.formatNumber("0312345678", "JP")
                + " de=" + android.telephony.PhoneNumberUtils.formatNumber("030 1234567", "DE")
                + " e164=" + android.telephony.PhoneNumberUtils.formatNumberToE164(
                        "650 253 0000", "US") + ","
                + android.telephony.PhoneNumberUtils.formatNumberToE164("030 1234567", "DE")
                + " compare=" + android.telephony.PhoneNumberUtils.compare("650-253-0000",
                        "+1 650 253 0000") + ","
                + android.telephony.PhoneNumberUtils.compare("650-253-0000", "650-253-0001")
                + " nonSeparator=" + android.telephony.PhoneNumberUtils.isNonSeparator('-')
                + "," + android.telephony.PhoneNumberUtils.isNonSeparator('#')
                + " network=" + android.telephony.PhoneNumberUtils.extractNetworkPortion(
                        "+1 650,123;4") + " emergency="
                + android.telephony.PhoneNumberUtils.isEmergencyNumber("911"));
        android.graphics.Path pattern = new android.graphics.Path();
        pattern.moveTo(0, 0);
        pattern.lineTo(0, 1);
        pattern.lineTo(1, 1);
        android.graphics.PathMeasure measure = new android.graphics.PathMeasure(
                new android.transition.PatternPathMotion(pattern).getPath(10, 10, 110, 10),
                false);
        float[] mid = new float[2];
        measure.getPosTan(measure.getLength() / 2, mid, null);
        float[] end = new float[2];
        measure.getPosTan(measure.getLength(), end, null);
        mediaStore();
        Log.d(TAG, "pathMotion length=" + Math.round(measure.getLength()) + " mid="
                + Math.round(mid[0]) + "," + Math.round(mid[1]) + " end=" + Math.round(end[0])
                + "," + Math.round(end[1]));
    }

    /** MediaStore's helpers over the system media provider (the app sees no media). */
    @SuppressWarnings("deprecation")
    private void mediaStore() {
        android.content.ContentResolver cr = getContentResolver();
        android.net.Uri image = android.content.ContentUris.withAppendedId(
                android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, 1);
        android.database.Cursor mini = android.provider.MediaStore.Images.Thumbnails
                .queryMiniThumbnail(cr, 1, android.provider.MediaStore.Images.Thumbnails.MINI_KIND,
                        null);
        String bitmap;
        try {
            bitmap = String.valueOf(android.provider.MediaStore.Images.Media.getBitmap(cr, image));
        } catch (java.io.IOException e) {
            bitmap = e.getClass().getSimpleName();
        }
        String open;
        try {
            open = String.valueOf(android.provider.MediaStore.openAssetFileDescriptor(cr, image,
                    "r", null));
        } catch (java.io.IOException e) {
            open = e.getClass().getSimpleName();
        }
        String other;
        try {
            other = String.valueOf(android.provider.MediaStore.openFileDescriptor(cr,
                    android.net.Uri.parse("content://other/x"), "r", null));
        } catch (IllegalArgumentException | java.io.IOException e) {
            other = e.getClass().getSimpleName();
        }
        Log.d(TAG, "mediaStore thumbs=" + android.provider.MediaStore.Images.Thumbnails
                .getThumbnail(cr, 1, android.provider.MediaStore.Images.Thumbnails.MICRO_KIND, null)
                + "," + android.provider.MediaStore.Video.Thumbnails.getThumbnail(cr, 1,
                        android.provider.MediaStore.Video.Thumbnails.MINI_KIND, null)
                + " mini=" + (mini != null ? mini.getCount() : -1) + " micro="
                + android.provider.MediaStore.Images.Thumbnails.getKindSize(
                        android.provider.MediaStore.Images.Thumbnails.MICRO_KIND)
                + " bitmap=" + bitmap + " open=" + open + " other=" + other);
        if (mini != null) {
            mini.close();
        }
    }

    private static String refused(java.util.concurrent.Callable<String> c) {
        try {
            return String.valueOf(c.call());
        } catch (SecurityException e) {
            return "SecurityException";
        } catch (Exception e) {
            return e.toString();
        }
    }

    // ---- device policy, task description, editor action, title ----

    private void services2() {
        StringBuilder sb = new StringBuilder("services2");
        android.app.admin.DevicePolicyManager dpm = (android.app.admin.DevicePolicyManager)
                getSystemService(DEVICE_POLICY_SERVICE);
        ComponentName admin = new ComponentName(this, MainActivity.class);
        sb.append(" admin same=")
                .append(dpm == getSystemService(android.app.admin.DevicePolicyManager.class))
                .append(" active=").append(dpm.isAdminActive(admin))
                .append(" admins=").append(dpm.getActiveAdmins())
                .append(" camera=").append(dpm.getCameraDisabled(null))
                .append(" encryption=").append(dpm.getStorageEncryptionStatus())
                .append(" owner=").append(dpm.isDeviceOwnerApp(getPackageName())).append(',')
                .append(dpm.isProfileOwnerApp(getPackageName()))
                .append(" quality=").append(dpm.getPasswordQuality(admin));
        android.app.ActivityManager.TaskDescription td =
                new android.app.ActivityManager.TaskDescription.Builder().setLabel("L")
                        .setPrimaryColor(0xff112233).setBackgroundColor(0xff445566)
                        .setStatusBarColor(0x80000001).setNavigationBarColor(2).setIcon(7)
                        .build();
        setTaskDescription(td);
        android.app.ActivityManager.TaskDescription copy =
                new android.app.ActivityManager.TaskDescription(td);
        sb.append(" task ").append(copy.getLabel()).append(' ')
                .append(Integer.toHexString(copy.getPrimaryColor())).append(' ')
                .append(Integer.toHexString(copy.getBackgroundColor())).append(' ')
                .append(Integer.toHexString(copy.getStatusBarColor())).append(' ')
                .append(copy.getNavigationBarColor()).append(" icon=").append(copy.getIcon())
                .append(" old=").append(new android.app.ActivityManager.TaskDescription("O",
                        null, 0xff000000).getLabel());
        try {
            new android.app.ActivityManager.TaskDescription("T", 0, 0x10ffffff);
            sb.append(" translucent=ok");
        } catch (RuntimeException e) {
            sb.append(" translucent=").append(e.getMessage().replace('\'', '`'));
        }
        final StringBuilder actions = new StringBuilder();
        android.widget.EditText edit = new android.widget.EditText(this);
        edit.setOnEditorActionListener(new android.widget.TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(android.widget.TextView v, int actionId,
                    android.view.KeyEvent event) {
                actions.append(actionId).append(event == null ? "" : "key");
                return true;
            }
        });
        edit.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        sb.append(" editorAction=").append(actions);
        sb.append(" title=").append(getTitle());
        Log.d(TAG, sb.toString());
    }

    /**
     * Default sounds resolve through RingtoneManager; a Ringtone plays through MediaPlayer (the
     * null sink in tests), or silently when the host has no sound theme or the file is missing.
     */
    private void ringtones() {
        StringBuilder sb = new StringBuilder("ringtones");
        android.net.Uri def = android.media.RingtoneManager.getDefaultUri(
                android.media.RingtoneManager.TYPE_ALARM);
        sb.append(" default=").append(def)
                .append(" type=").append(android.media.RingtoneManager.getDefaultType(
                        android.provider.Settings.System.DEFAULT_NOTIFICATION_URI))
                .append(" isDefault=").append(android.media.RingtoneManager.isDefault(def))
                .append(',').append(android.media.RingtoneManager.isDefault(
                        android.net.Uri.parse("file:///x.ogg")));
        android.net.Uri actual = android.media.RingtoneManager.getActualDefaultRingtoneUri(this,
                android.media.RingtoneManager.TYPE_ALARM);
        sb.append(" actual=").append(actual == null || "file".equals(actual.getScheme()));
        android.media.Ringtone ring = android.media.RingtoneManager.getRingtone(this, def);
        ring.setLooping(true);
        ring.play();
        sb.append(" playing=").append(ring.isPlaying() == (actual != null));
        ring.stop();
        sb.append(" stopped=").append(!ring.isPlaying());
        android.media.Ringtone missing = android.media.RingtoneManager.getRingtone(this,
                android.net.Uri.parse("file:///nonexistent/sound.ogg"));
        missing.play();
        sb.append(" missing=").append(missing.isPlaying()).append(" title=")
                .append(missing.getTitle(this));
        android.media.RingtoneManager.setActualDefaultRingtoneUri(this,
                android.media.RingtoneManager.TYPE_RINGTONE, null);
        sb.append(" silent=").append(android.media.RingtoneManager.getActualDefaultRingtoneUri(
                this, android.media.RingtoneManager.TYPE_RINGTONE));
        Log.d(TAG, sb.toString());
    }

    /**
     * No assistive technology listens: no enabled services. An info built by the app keeps
     * its fields through a Parcel; the AOSP string helpers.
     */
    private void accessibilityServices() {
        android.view.accessibility.AccessibilityManager am =
                getSystemService(android.view.accessibility.AccessibilityManager.class);
        android.accessibilityservice.AccessibilityServiceInfo info =
                new android.accessibilityservice.AccessibilityServiceInfo();
        info.feedbackType = android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_SPOKEN
                | android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_HAPTIC;
        info.notificationTimeout = 100;
        info.packageNames = new String[] {getPackageName()};
        info.setInteractiveUiTimeoutMillis(7);
        android.os.Parcel parcel = android.os.Parcel.obtain();
        info.writeToParcel(parcel, 0);
        parcel.setDataPosition(0);
        android.accessibilityservice.AccessibilityServiceInfo copy =
                android.accessibilityservice.AccessibilityServiceInfo.CREATOR.createFromParcel(parcel);
        parcel.recycle();
        Log.d(TAG, "a11yServices enabled=" + am.getEnabledAccessibilityServiceList(
                android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK).size()
                + " feedback=" + android.accessibilityservice.AccessibilityServiceInfo
                        .feedbackTypeToString(copy.feedbackType)
                + " timeout=" + copy.notificationTimeout + "," + copy.getInteractiveUiTimeoutMillis()
                + " packages=" + java.util.Arrays.toString(copy.packageNames)
                + " flag=" + android.accessibilityservice.AccessibilityServiceInfo.flagToString(
                        android.accessibilityservice.AccessibilityServiceInfo
                                .FLAG_REQUEST_TOUCH_EXPLORATION_MODE)
                + " id=" + copy.getId());
    }

    /** One primary volume: the emulated external storage, always mounted. */
    private void storage() {
        StringBuilder sb = new StringBuilder("storage");
        android.os.storage.StorageManager sm = (android.os.storage.StorageManager)
                getSystemService(STORAGE_SERVICE);
        java.util.List<android.os.storage.StorageVolume> volumes = sm.getStorageVolumes();
        android.os.storage.StorageVolume v = sm.getPrimaryStorageVolume();
        java.io.File ext = android.os.Environment.getExternalStorageDirectory();
        sb.append(" same=").append(sm == getSystemService(android.os.storage.StorageManager.class))
                .append(" volumes=").append(volumes.size())
                .append(" primary=").append(volumes.get(0).equals(v))
                .append(" dir=").append(v.getDirectory().equals(ext))
                .append(" desc=").append(v.getDescription(this))
                .append(" uuid=").append(v.getUuid())
                .append(" flags=").append(v.isPrimary()).append(',').append(v.isEmulated())
                .append(',').append(v.isRemovable())
                .append(" state=").append(v.getState())
                .append(" ofFile=").append(v.equals(sm.getStorageVolume(new java.io.File(ext, "a/b"))))
                .append(',').append(sm.getStorageVolume(getFilesDir()));
        android.content.Intent tree = v.createOpenDocumentTreeIntent();
        sb.append(" tree=").append(tree.getAction()).append(' ')
                .append((Object) tree.getParcelableExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI));
        try {
            java.util.UUID uuid = sm.getUuidForPath(getFilesDir());
            long free = sm.getAllocatableBytes(uuid);
            sb.append(" pathUuid=").append(uuid.equals(android.os.storage.StorageManager.UUID_DEFAULT))
                    .append(" free=").append(free > 0)
                    .append(" quota=").append(sm.getCacheQuotaBytes(uuid) > 0)
                    .append(" alloc=").append(sm.isAllocationSupported(new java.io.FileDescriptor()));
        } catch (java.io.IOException e) {
            sb.append(" io=").append(e);
        }
        sb.append(" env=").append(android.os.Environment.getStorageState(ext)).append(',')
                .append(android.os.Environment.isExternalStorageManager()).append(',')
                .append(android.os.Environment.isExternalStorageEmulated());
        Log.d(TAG, sb.toString());
    }

    /**
     * KeyboardShortcutGroup/Info data and parceling; Window.Callback defaults on a callback
     * that is not an Activity (a Dialog).
     */
    private void keyboardShortcuts() {
        StringBuilder sb = new StringBuilder("keyboardShortcuts");
        android.view.KeyboardShortcutGroup group = new android.view.KeyboardShortcutGroup("Edit");
        group.addItem(new android.view.KeyboardShortcutInfo("Copy", android.view.KeyEvent.KEYCODE_C,
                android.view.KeyEvent.META_CTRL_ON));
        group.addItem(new android.view.KeyboardShortcutInfo("Find", 'f',
                android.view.KeyEvent.META_CTRL_ON));
        Parcel p = Parcel.obtain();
        group.writeToParcel(p, 0);
        p.setDataPosition(0);
        android.view.KeyboardShortcutGroup copy =
                android.view.KeyboardShortcutGroup.CREATOR.createFromParcel(p);
        p.recycle();
        sb.append(' ').append(copy.getLabel());
        for (android.view.KeyboardShortcutInfo info : copy.getItems()) {
            sb.append(' ').append(info.getLabel()).append(':').append(info.getKeycode())
                    .append(':').append(info.getBaseCharacter() == 0 ? "-" : String.valueOf(
                            info.getBaseCharacter())).append(':').append(info.getModifiers());
        }
        try {
            new android.view.KeyboardShortcutInfo("Bad", Character.MIN_VALUE, 0);
            sb.append(" bad=ok");
        } catch (IllegalArgumentException e) {
            sb.append(" bad=IllegalArgument");
        }
        android.app.Dialog dialog = new android.app.Dialog(this);
        List<android.view.KeyboardShortcutGroup> data = new ArrayList<>();
        dialog.onProvideKeyboardShortcuts(data, null, 0);
        dialog.onPointerCaptureChanged(true);
        sb.append(" dialogDefaults=").append(data.size());
        Log.d(TAG, sb.toString());
    }

    /**
     * Empty and null paths as libcore and the framework treat them: StatFs fails on the empty
     * path (statvfs ENOENT) and a missing one, a null path is a NullPointerException; a
     * FileObserver of the empty path watches the working directory ({@code /}).
     */
    private void emptyPaths() {
        StringBuilder sb = new StringBuilder("emptyPaths");
        for (String path : new String[] {"", null, "/no/such/dir"}) {
            try {
                new android.os.StatFs(path);
                sb.append(" statFs=ok");
            } catch (IllegalArgumentException e) {
                sb.append(" statFs=IllegalArgument:").append(e.getMessage()).append(',')
                        .append(android.system.OsConstants.errnoName(
                                ((android.system.ErrnoException) e.getCause()).errno));
            } catch (NullPointerException e) {
                sb.append(" statFs=NullPointer");
            }
        }
        android.os.FileObserver root = new android.os.FileObserver("") {
            @Override
            public void onEvent(int event, String path) {
            }
        };
        root.startWatching();
        root.stopWatching();
        sb.append(" observer=ok");
        try {
            new android.os.FileObserver((String) null) {
                @Override
                public void onEvent(int event, String path) {
                }
            };
            sb.append(" observerNull=ok");
        } catch (NullPointerException e) {
            sb.append(" observerNull=NullPointer");
        }
        Log.d(TAG, sb.toString());
    }

    /**
     * FileObserver over inotify in the data dir: a directory observer sees create, close-write
     * and delete; a second observer of the same directory (delete only) shares the watch and
     * sees only its events, and stopping it leaves the first watching; a file's own events come
     * with a null path; one watcher thread serves them all.
     */
    private void fileObserver() {
        StringBuilder sb = new StringBuilder("fileObserver");
        File dir = new File(getFilesDir(), "observed");
        dir.mkdirs();
        final StringBuilder events = new StringBuilder();
        final StringBuilder deletes = new StringBuilder();
        android.os.FileObserver all = new android.os.FileObserver(dir,
                android.os.FileObserver.CREATE | android.os.FileObserver.CLOSE_WRITE
                        | android.os.FileObserver.DELETE) {
            @Override
            public void onEvent(int event, String path) {
                record(events, event, path);
            }
        };
        android.os.FileObserver deleteOnly = new android.os.FileObserver(dir.getPath(),
                android.os.FileObserver.DELETE) {
            @Override
            public void onEvent(int event, String path) {
                record(deletes, event, path);
            }
        };
        try {
            all.startWatching();
            deleteOnly.startWatching();
            touchAndDelete(new File(dir, "a.txt"));
            sb.append(" dir=").append(await(events, "D:a.txt"))
                    .append(" deleteOnly=").append(await(deletes, "D:a.txt"));
            deleteOnly.stopWatching();
            synchronized (events) {
                events.setLength(0);
            }
            touchAndDelete(new File(dir, "b.txt"));
            sb.append(" after=").append(await(events, "D:b.txt"));

            File file = new File(dir, "self.txt");
            write(file);
            final StringBuilder self = new StringBuilder();
            android.os.FileObserver own = new android.os.FileObserver(
                    java.util.Arrays.asList(new File(dir, "missing"), file),
                    android.os.FileObserver.MODIFY) {
                @Override
                public void onEvent(int event, String path) {
                    record(self, event, path);
                }
            };
            own.startWatching();
            write(file);
            sb.append(" self=").append(await(self, "M:null"));
            own.stopWatching();
            all.stopWatching();
            synchronized (events) {
                events.setLength(0);
            }
            touchAndDelete(new File(dir, "c.txt"));
            Thread.sleep(100);
            synchronized (events) {
                sb.append(" stopped=").append(events);
            }
        } catch (Exception e) {
            sb.append(' ').append(e);
        }
        int threads = 0;
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            if (t.getName().equals("FileObserver")) {
                threads++;
            }
        }
        sb.append(" threads=").append(threads);
        Log.d(TAG, sb.toString());
    }

    private static void record(StringBuilder into, int event, String path) {
        String name;
        switch (event & android.os.FileObserver.ALL_EVENTS) {
            case android.os.FileObserver.CREATE: name = "C"; break;
            case android.os.FileObserver.CLOSE_WRITE: name = "W"; break;
            case android.os.FileObserver.DELETE: name = "D"; break;
            case android.os.FileObserver.MODIFY: name = "M"; break;
            default: name = Integer.toHexString(event); break;
        }
        synchronized (into) {
            if (into.length() > 0) {
                into.append(',');
            }
            into.append(name).append(':').append(path);
            into.notifyAll();
        }
    }

    /** Waits up to 2 s for {@code events} to end with {@code last}; returns them. */
    private static String await(StringBuilder events, String last) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 2000;
        synchronized (events) {
            while (!events.toString().endsWith(last) && System.currentTimeMillis() < deadline) {
                events.wait(50);
            }
            return events.toString();
        }
    }

    private static void write(File file) throws java.io.IOException {
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(file, true)) {
            out.write('x');
        }
    }

    private static void touchAndDelete(File file) throws java.io.IOException {
        write(file);
        file.delete();
    }

    /**
     * The sensor service without sensors: empty lists, null defaults, listeners refused; the
     * coordinate math still works (gravity down Z, field toward north: identity rotation).
     */
    private void sensors() {
        android.hardware.SensorManager sm = (android.hardware.SensorManager)
                getSystemService(SENSOR_SERVICE);
        android.hardware.SensorEventListener listener =
                new android.hardware.SensorEventListener() {
                    @Override
                    public void onSensorChanged(android.hardware.SensorEvent event) {
                    }

                    @Override
                    public void onAccuracyChanged(android.hardware.Sensor sensor, int accuracy) {
                    }
                };
        StringBuilder sb = new StringBuilder("sensors");
        sb.append(" same=").append(sm == getSystemService(android.hardware.SensorManager.class))
                .append(" all=").append(sm.getSensorList(android.hardware.Sensor.TYPE_ALL).size())
                .append(" accel=").append(sm.getDefaultSensor(
                        android.hardware.Sensor.TYPE_ACCELEROMETER))
                .append(',').append(sm.getDefaultSensor(
                        android.hardware.Sensor.TYPE_GRAVITY, true))
                .append(" register=").append(sm.registerListener(listener, null,
                        android.hardware.SensorManager.SENSOR_DELAY_UI))
                .append(" flush=").append(sm.flush(listener))
                .append(" dynamic=").append(sm.isDynamicSensorDiscoverySupported()).append(',')
                .append(sm.getDynamicSensorList(android.hardware.Sensor.TYPE_ALL).size());
        sm.unregisterListener(listener);
        sm.registerDynamicSensorCallback(new android.hardware.SensorManager.DynamicSensorCallback() {
        });
        try {
            sm.requestTriggerSensor(null, null);
        } catch (IllegalArgumentException e) {
            sb.append(" trigger=IllegalArgument");
        }
        float[] r = new float[9];
        boolean ok = android.hardware.SensorManager.getRotationMatrix(r, null,
                new float[] {0, 0, 9.81f}, new float[] {0, 30, -30});
        float[] orientation = android.hardware.SensorManager.getOrientation(r, new float[3]);
        float[] remapped = new float[9];
        android.hardware.SensorManager.remapCoordinateSystem(r,
                android.hardware.SensorManager.AXIS_X, android.hardware.SensorManager.AXIS_Z,
                remapped);
        sb.append(" rotation=").append(ok).append(' ').append(java.util.Arrays.toString(r))
                .append(" azimuth=").append(orientation[0])
                .append(" remapped=").append(java.util.Arrays.toString(remapped));
        Log.d(TAG, sb.toString());
    }

    /** The battery service: values in range whatever the host has (or a full battery). */
    private void battery() {
        android.os.BatteryManager bm = (android.os.BatteryManager)
                getSystemService(BATTERY_SERVICE);
        int capacity = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY);
        int status = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_STATUS);
        Log.d(TAG, "battery same=" + (bm == getSystemService(android.os.BatteryManager.class))
                + " capacity=" + (capacity >= 0 && capacity <= 100)
                + " status=" + (status >= 1 && status <= 5)
                + " charging=" + (bm.isCharging()
                        == (status == android.os.BatteryManager.BATTERY_STATUS_CHARGING))
                + " unsupported=" + bm.getIntProperty(
                        android.os.BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
                + "," + bm.getStringProperty(0) + " remaining="
                + bm.computeChargeTimeRemaining());
    }

    // ---- small util classes ----

    private void atomicFile() {
        StringBuilder sb = new StringBuilder("atomicFile");
        File base = new File(getFilesDir(), "atomic/state.json");
        android.util.AtomicFile af = new android.util.AtomicFile(base);
        try {
            af.delete();
            java.io.FileOutputStream out = af.startWrite();
            out.write("one".getBytes());
            sb.append(" pending=").append(new File(base.getPath() + ".new").exists())
                    .append(',').append(base.exists());
            af.finishWrite(out);
            sb.append(" committed=").append(new String(af.readFully())).append(',')
                    .append(new File(base.getPath() + ".new").exists());
            out = af.startWrite();
            out.write("two".getBytes());
            af.failWrite(out);
            sb.append(" failed=").append(new String(af.readFully())).append(',')
                    .append(new File(base.getPath() + ".new").exists());
            // A legacy backup wins over the base file: it was written before a crash.
            java.nio.file.Files.write(new File(base.getPath() + ".bak").toPath(), "bak".getBytes());
            try (java.io.FileInputStream in = af.openRead()) {
                byte[] buf = new byte[16];
                sb.append(" backup=").append(new String(buf, 0, in.read(buf)));
            }
            sb.append(" base=").append(af.getBaseFile().getName())
                    .append(" modified=").append(af.getLastModifiedTime() > 0)
                    .append(' ').append(af.toString().endsWith("state.json]"));
            af.delete();
            sb.append(" deleted=").append(base.exists());
            af.openRead();
        } catch (java.io.FileNotFoundException e) {
            sb.append(" missing=FileNotFound");
        } catch (java.io.IOException e) {
            sb.append(" error=").append(e);
        }
        Log.d(TAG, sb.toString());
    }

    private void lruCache() {
        StringBuilder sb = new StringBuilder("lru");
        StringBuilder events = new StringBuilder();
        LruCache<String, String> lru = new LruCache<String, String>(5) {
            @Override
            protected int sizeOf(String key, String value) {
                return value.length();
            }

            @Override
            protected String create(String key) {
                return key.startsWith("c") ? key.toUpperCase() : null;
            }

            @Override
            protected void entryRemoved(boolean evicted, String key, String oldValue,
                    String newValue) {
                events.append(evicted ? " evict:" : " drop:").append(key);
            }
        };
        lru.put("a", "11");
        lru.put("b", "22");
        lru.get("a");
        lru.put("d", "33");
        sb.append(" keys=").append(lru.snapshot().keySet()).append(" size=").append(lru.size());
        String created = lru.get("cx");
        String miss = lru.get("zz");
        String removed = lru.remove("d");
        lru.resize(1);
        sb.append(" created=").append(created).append(" miss=").append(miss).append(" removed=")
                .append(removed).append(" keys=").append(lru.snapshot().keySet()).append(events)
                .append(' ').append(lru);
        Log.d(TAG, sb.toString());
    }

    /** StrictMode policies are stored only. */
    private void strictMode() {
        StrictMode.ThreadPolicy before = StrictMode.getThreadPolicy();
        StrictMode.ThreadPolicy policy = new StrictMode.ThreadPolicy.Builder().detectAll()
                .permitDiskReads().penaltyLog().penaltyDeath().build();
        StrictMode.setThreadPolicy(policy);
        StrictMode.ThreadPolicy old = StrictMode.allowThreadDiskWrites();
        StrictMode.ThreadPolicy relaxed = StrictMode.getThreadPolicy();
        StrictMode.setThreadPolicy(old);
        StrictMode.setVmPolicy(new StrictMode.VmPolicy.Builder().detectLeakedClosableObjects()
                .detectAll().penaltyLog().setClassInstanceLimit(MainActivity.class, 1).build());
        StrictMode.noteSlowCall("system");
        Log.d(TAG, "strict lax=" + (before == StrictMode.ThreadPolicy.LAX)
                + " old=" + (old == policy) + " relaxed=" + (relaxed != policy)
                + " back=" + (StrictMode.getThreadPolicy() == policy)
                + " vm=" + (StrictMode.getVmPolicy() != StrictMode.VmPolicy.LAX));
        StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.LAX);
        StrictMode.setVmPolicy(StrictMode.VmPolicy.LAX);
    }

    /** TextClock formats and time zone. */
    private void clock() {
        TextClock clock = new TextClock(this);
        StringBuilder sb = new StringBuilder("clock defaults=");
        // The locale's best hm and Hm patterns (ICU's, its narrow no-break space shown as _).
        sb.append(clock.getFormat12Hour().toString().replace('\u202f', '_')).append(',')
                .append(clock.getFormat24Hour())
                .append(" default=").append(clock.getText().length() == 0);
        clock.setTimeZone("UTC");
        clock.setFormat12Hour("'k:'k A");
        clock.setFormat24Hour("'k:'k A");
        String expect = "k:" + new java.text.SimpleDateFormat("H a", java.util.Locale.US) {
            {
                setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            }
        }.format(new java.util.Date());
        sb.append(" zone=").append(clock.getTimeZone()).append(" text=")
                .append(clock.getText().toString().equals(expect));
        Log.d(TAG, sb.toString());
    }

    /** The window's display through the Context and DisplayManager, and window metrics. */
    private void display() {
        Display d = getDisplay();
        DisplayManager dm = (DisplayManager) getSystemService(DISPLAY_SERVICE);
        Display def = dm.getDisplay(Display.DEFAULT_DISPLAY);
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        DisplayMetrics real = new DisplayMetrics();
        d.getRealMetrics(real);
        Point size = new Point();
        d.getRealSize(size);
        Display.Mode mode = d.getMode();
        WindowMetrics current = getWindowManager().getCurrentWindowMetrics();
        WindowMetrics max = getWindowManager().getMaximumWindowMetrics();
        DisplayManager.DisplayListener listener = new DisplayManager.DisplayListener() {
            @Override
            public void onDisplayAdded(int id) {
            }

            @Override
            public void onDisplayChanged(int id) {
            }

            @Override
            public void onDisplayRemoved(int id) {
            }
        };
        dm.registerDisplayListener(listener, null);
        dm.unregisterDisplayListener(listener);
        StringBuilder sb = new StringBuilder("display id=").append(d.getDisplayId())
                .append(" default=").append(def.getDisplayId() == d.getDisplayId())
                .append(" displays=").append(dm.getDisplays().length)
                .append(" presentation=")
                .append(dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).length)
                .append(" rotation=").append(d.getRotation())
                .append(" rate=").append(d.getRefreshRate())
                .append(" modes=").append(d.getSupportedModes().length)
                .append(" mode=").append(mode.getModeId()).append(',')
                .append(mode.getPhysicalWidth() == size.x).append(',')
                .append(mode.getPhysicalHeight() == size.y)
                .append(" real=").append(real.widthPixels == metrics.widthPixels
                        && real.heightPixels == metrics.heightPixels && size.x == real.widthPixels)
                .append(" cutout=").append(d.getCutout())
                .append(" hdr=").append(d.isHdr()).append(',')
                .append(d.getHdrCapabilities().getSupportedHdrTypes().length)
                .append(" current=").append(current.getBounds().width() == metrics.widthPixels
                        && current.getBounds().height() == metrics.heightPixels
                        && current.getDensity() == metrics.density)
                .append(" max=").append(max.getBounds().width() >= current.getBounds().width()
                        && max.getBounds().height() >= current.getBounds().height());
        Log.d(TAG, sb.toString());
    }

    /** Settings intents go to the hub or the desktop, or nowhere, but never throw. */
    private void settingsIntents() {
        Intent[] intents = {
            new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:" + getPackageName())),
            new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()),
            new Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS),
            new Intent(Settings.ACTION_SETTINGS),
            new Intent(Settings.ACTION_WIFI_SETTINGS),
            new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS),
            new Intent("android.settings.SOMETHING_NEW"),
        };
        int started = 0;
        boolean resolve = true;
        for (Intent intent : intents) {
            resolve &= intent.resolveActivity(getPackageManager()) != null;
            try {
                startActivity(intent);
                started++;
            } catch (RuntimeException e) {
                Log.d(TAG, "settings " + intent.getAction() + ": " + e);
            }
        }
        Log.d(TAG, "settings started=" + started + "/" + intents.length + " resolve=" + resolve);
    }

    // ---- framework loaders ----

    /** Loads "<args>@<thread>" off the main thread. */
    static final class TextLoader extends AsyncTaskLoader<String> {
        private final String mText;
        private String mResult;

        TextLoader(Context context, String text) {
            super(context);
            mText = text;
        }

        @Override
        protected void onStartLoading() {
            if (mResult != null) {
                deliverResult(mResult);
            } else {
                forceLoad();
            }
        }

        @Override
        public String loadInBackground() {
            boolean main = Looper.myLooper() == Looper.getMainLooper();
            return mText + (main ? "@main" : "@background");
        }

        @Override
        public void deliverResult(String data) {
            mResult = data;
            super.deliverResult(data);
        }
    }

    private final LoaderManager.LoaderCallbacks<String> mLoaderCallbacks =
            new LoaderManager.LoaderCallbacks<String>() {
                private int mFinished;

                @Override
                public Loader<String> onCreateLoader(int id, Bundle args) {
                    return new TextLoader(MainActivity.this,
                            args == null ? "first" : args.getString("text"));
                }

                @Override
                public void onLoadFinished(final Loader<String> loader, String data) {
                    boolean main = Looper.myLooper() == Looper.getMainLooper();
                    Log.d(TAG, "loader " + loader.getId() + " finished " + data + " onMain=" + main
                            + " started=" + loader.isStarted());
                    if (++mFinished == 1) {
                        Bundle args = new Bundle();
                        args.putString("text", "second");
                        // Not from inside onLoadFinished (AOSP warns about that).
                        mHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                getLoaderManager().restartLoader(1, args, mLoaderCallbacks);
                            }
                        });
                    } else {
                        mHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                getLoaderManager().destroyLoader(1);
                                Log.d(TAG, "loader destroyed get=" + getLoaderManager()
                                        .getLoader(1) + " reset=" + loader.isReset());
                                asyncTasks();
                            }
                        });
                    }
                }

                @Override
                public void onLoaderReset(Loader<String> loader) {
                    Log.d(TAG, "loader " + loader.getId() + " reset");
                }
            };

    // ---- AsyncTask ----

    private static boolean onMain() {
        return Looper.myLooper() == Looper.getMainLooper();
    }

    /**
     * A serial task: pre-execute, two progress updates and the result arrive on the main thread
     * in order. Then a parallel task cancelled while it runs gets onCancelled, not the result.
     * Then finishes.
     */
    private void asyncTasks() {
        final AsyncTask<String, Integer, String> task = new AsyncTask<String, Integer, String>() {
            @Override
            protected void onPreExecute() {
                Log.d(TAG, "async pre main=" + onMain());
            }

            @Override
            protected String doInBackground(String... params) {
                publishProgress(1);
                publishProgress(2);
                return params[0] + "@" + (onMain() ? "main" : "background");
            }

            @Override
            protected void onProgressUpdate(Integer... values) {
                Log.d(TAG, "async progress " + values[0] + " main=" + onMain());
            }

            @Override
            protected void onPostExecute(String result) {
                String got;
                try {
                    got = get();
                } catch (Exception e) {
                    got = e.toString();
                }
                Log.d(TAG, "async post " + result + " main=" + onMain() + " status="
                        + getStatus() + " get=" + got);
                mHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        cancelledTask();
                    }
                });
            }
        };
        task.execute("work");
    }

    private void cancelledTask() {
        final CountDownLatch release = new CountDownLatch(1);
        final AsyncTask<Void, Void, String> task = new AsyncTask<Void, Void, String>() {
            @Override
            protected String doInBackground(Void... params) {
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return "late";
            }

            @Override
            protected void onPostExecute(String result) {
                Log.d(TAG, "async cancelled task delivered " + result);
            }

            @Override
            protected void onCancelled(String result) {
                Log.d(TAG, "async cancelled main=" + onMain() + " isCancelled=" + isCancelled());
                finish();
            }
        };
        task.executeOnExecutor(AsyncTask.THREAD_POOL_EXECUTOR);
        boolean cancelled = task.cancel(false);
        release.countDown();
        Log.d(TAG, "async cancel=" + cancelled + " again=" + task.cancel(false));
    }

    // ---- crash handler ----

    /** Chains to the framework's default handler (as crash reporters do), then crashes. */
    private void crash() {
        Thread.UncaughtExceptionHandler fallback = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            Log.d(TAG, "crash chained " + t.getName() + " " + e.getMessage());
            fallback.uncaughtException(t, e);
        });
        Thread crasher = new Thread(() -> {
            throw new IllegalStateException("system crash");
        }, "crasher");
        crasher.start();
    }

    /** What an app reads as the device: Build, system properties, the user agents. */
    private void logIdentity() {
        Log.d(TAG, "build model=" + android.os.Build.MODEL
                + " maker=" + android.os.Build.MANUFACTURER + " brand=" + android.os.Build.BRAND
                + " device=" + android.os.Build.DEVICE + " product=" + android.os.Build.PRODUCT
                + " board=" + android.os.Build.BOARD + " hardware=" + android.os.Build.HARDWARE
                + " bootloader=" + android.os.Build.BOOTLOADER
                + " display=" + android.os.Build.DISPLAY + " id=" + android.os.Build.ID
                + " tags=" + android.os.Build.TAGS + " type=" + android.os.Build.TYPE
                + " soc=" + android.os.Build.SOC_MANUFACTURER + "," + android.os.Build.SOC_MODEL
                + " abi=" + android.os.Build.SUPPORTED_ABIS[0]);
        Log.d(TAG, "build fingerprint=" + android.os.Build.FINGERPRINT
                + " release=" + android.os.Build.VERSION.RELEASE
                + " sdk=" + android.os.Build.VERSION.SDK_INT
                + " incremental=" + android.os.Build.VERSION.INCREMENTAL
                + " patch=" + android.os.Build.VERSION.SECURITY_PATCH);
        String props;
        try {
            Class<?> c = Class.forName("android.os.SystemProperties");
            java.lang.reflect.Method get = c.getMethod("get", String.class);
            java.lang.reflect.Method getInt = c.getMethod("getInt", String.class, int.class);
            props = "model=" + get.invoke(null, "ro.product.model")
                    + " vendor=" + get.invoke(null, "ro.product.vendor.model")
                    + " fingerprint=" + android.os.Build.FINGERPRINT.equals(
                            get.invoke(null, "ro.build.fingerprint"))
                    + " sdk=" + getInt.invoke(null, "ro.build.version.sdk", 0)
                    + " unset=" + get.invoke(null, "ro.nope").toString().isEmpty();
            try {
                c.getMethod("set", String.class, String.class)
                        .invoke(null, "ro.product.model", "x");
                props += " set=ok";
            } catch (java.lang.reflect.InvocationTargetException e) {
                props += " set=" + e.getCause().getClass().getSimpleName();
            }
        } catch (ReflectiveOperationException e) {
            props = e.toString();
        }
        Log.d(TAG, "build props " + props);
        String web = android.webkit.WebSettings.getDefaultUserAgent(this);
        Log.d(TAG, "build agent=" + System.getProperty("http.agent")
                + " web=" + web.substring(web.indexOf('(') + 1, web.indexOf(')')));
    }

    /** invalidate() needs a field assigned after addView in the constructor. */
    static final class Guarded extends android.widget.FrameLayout {
        final Object field;
        boolean ready;

        Guarded(android.content.Context c) {
            super(c);
            addView(new android.view.View(c));
            field = new Object();
            ready = true;
        }

        @Override
        public void invalidate() {
            field.hashCode();
            super.invalidate();
        }
    }
}
