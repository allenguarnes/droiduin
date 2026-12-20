package droiduin.app;

import android.app.Application;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.os.Handler;
import android.os.IBinder;
import android.util.Log;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.Executor;

/**
 * The app's services of this process, on its main thread, with no activity manager.
 * {@code startService}, {@code stopService}, {@code bindService} and {@code unbindService}
 * resolve the intent now (explicit, else the app's own {@code <service>} intent filters) and
 * update the service's state; its callbacks run from the main loop afterwards, in Android's
 * order: {@code onCreate} once, {@code onStartCommand} per start with increasing start ids,
 * {@code onBind} once per distinct intent ({@link Intent#filterEquals}) with the binder
 * cached for later bindings, {@code onUnbind} when the last connection of an intent goes
 * ({@code onRebind} next time if it returned true), and {@code onDestroy} once the service is
 * neither started nor bound with {@code BIND_AUTO_CREATE}. Binders are the service's own
 * objects: {@code onServiceConnected} hands over exactly what {@code onBind} returned.
 * Services live as long as the process (started ones of a process in the background are
 * stopped by background limits, see {@link AppThread}); nothing restarts them. A service of
 * another of the app's processes ({@link Processes}) is started, stopped and bound there
 * through droiduin-system, as another app's is ({@link RemoteServices}): its binder is a
 * proxy, and its process starts in the background if it does not run. A service declared
 * {@code android:isolatedProcess} is bound the same way, in an isolated process of its own per
 * instance name ({@code bindIsolatedService}; one for plain {@code bindService}), which hosts it
 * alone and ends once it is unbound ({@link Processes}); it is never started (start returns
 * null), and an isolated process binds nothing itself, as on Android. Services an app binds
 * into another app's process ({@code BIND_EXTERNAL_SERVICE}) are refused. An intent none of the
 * app's services takes goes to another app's service through droiduin-system
 * ({@link RemoteServices}).
 */
public final class Services {
    private static final String TAG = "Services";

    private static Application sApp;
    private static ContextImpl sAppContext;
    private static ApplicationPackageManager sPackageManager;
    private static Handler sMain;
    /** Guards every record and binding below. */
    private static final Object sLock = new Object();
    private static final HashMap<String, Record> sRecords = new HashMap<>();
    /**
     * Connections whose bind returned false. AOSP registers a connection's dispatcher before
     * asking the system and keeps it when the bind fails, so one {@code unbindService} of it
     * is quiet (Chrome's RegionalCapabilities client unbinds after a failed bind).
     */
    private static final java.util.Set<ServiceConnection> sFailed =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    private Services() {}

    /** The running app's Application; null before the bootstrap attached it. */
    public static Application application() {
        return sApp;
    }

    /** Called once by the bootstrap, after the Application is attached. */
    static void init(Application app, ContextImpl appContext, ApplicationPackageManager pm) {
        sApp = app;
        sAppContext = appContext;
        sPackageManager = pm;
        sMain = new Handler(appContext.getMainLooper());
    }

    /** Adds the created services to {@code out} ({@link MemoryTrim}). */
    static void collectCallbacks(java.util.List<android.content.ComponentCallbacks2> out) {
        synchronized (sLock) {
            for (Record r : sRecords.values()) {
                if (r.service != null) {
                    out.add(r.service);
                }
            }
        }
    }

    /** One service: its instance once created, start state and bindings. */
    private static final class Record {
        final ServiceInfo info;
        final ComponentName name;
        Service service;
        boolean started;
        /** It called {@code startForeground} (and not {@code stopForeground} since). */
        boolean foreground;
        /** Background limits leave it running until it stops ({@link #allowlisted}). */
        boolean allowlisted;
        int lastStartId;
        final ArrayList<Binding> bindings = new ArrayList<>();

        Record(ServiceInfo info) {
            this.info = info;
            name = new ComponentName(info.packageName, info.name);
        }

        boolean autoCreateBound() {
            for (Binding b : bindings) {
                for (Connection c : b.connections) {
                    if ((c.flags & Context.BIND_AUTO_CREATE) != 0) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    /** The bindings of one intent: {@code onBind} runs once for all of them. */
    private static final class Binding {
        final Intent intent;
        final ArrayList<Connection> connections = new ArrayList<>();
        boolean requested;
        IBinder binder;
        /** {@code onUnbind} returned true: call {@code onRebind} on the next binding. */
        boolean rebind;

        Binding(Intent intent) {
            this.intent = intent;
        }
    }

    private record Connection(ServiceConnection connection, int flags, Executor executor) {
        void post(Runnable r) {
            if (executor != null) {
                executor.execute(r);
            } else {
                sMain.post(r);
            }
        }
    }

    /** The service {@code intent} resolves to among the app's own, or null. */
    private static ServiceInfo resolve(Intent intent) {
        if (sPackageManager == null) {
            throw new IllegalStateException("No app in this process");
        }
        List<ResolveInfo> found = sPackageManager.queryComponents(sPackageManager.services(),
                intent);
        return found.isEmpty() ? null : found.get(0).serviceInfo;
    }

    private static boolean isolated(ServiceInfo info) {
        return (info.flags & ServiceInfo.FLAG_ISOLATED_PROCESS) != 0;
    }

    private static Record record(ServiceInfo info) {
        Record r = sRecords.get(info.name);
        if (r == null) {
            r = new Record(info);
            sRecords.put(info.name, r);
        }
        return r;
    }

    // ---- entry points: Context and Service ----

    /**
     * The app's {@code startService}/{@code startForegroundService}: as {@link #start}, but a
     * start of its own service is refused while background starts are
     * ({@link AppThread#serviceStartsRefused}): null, logged, no exception. AOSP returns null
     * so for a foreground-service start and a pre-O app's; an O+ app's plain start throws
     * there, but only while no foreground app holds its process, which is not refused here.
     */
    public static ComponentName startFromApp(Intent intent) {
        if (resolve(intent) != null && AppThread.serviceStartsRefused()) {
            Log.w(TAG, "Background start not allowed: service " + intent
                    + ": background activity restricted");
            return null;
        }
        return start(intent);
    }

    /** {@code startService}/{@code startForegroundService}: the component, or null. */
    public static ComponentName start(Intent intent) {
        ServiceInfo info = resolve(intent);
        if (info == null && RemoteServices.mayBeRemote(intent, sApp.getPackageName())) {
            return AmClient.startService(intent);
        }
        if (info == null) {
            Log.w(TAG, "Unable to start service " + intent + ": not found");
            return null;
        }
        if (isolated(info)) {
            Log.w(TAG, "Unable to start service " + intent
                    + ": an isolated service is only bound here");
            return null;
        }
        final Intent copy = new Intent(intent).setComponent(
                new ComponentName(info.packageName, info.name));
        if (!Processes.isLocal(info)) {
            return AmClient.startService(copy);
        }
        final Record r;
        final int startId;
        synchronized (sLock) {
            r = record(info);
            r.started = true;
            r.allowlisted |= allowlisted(info, intent);
            startId = ++r.lastStartId;
        }
        // Busy now (an idle process tells the broker: AppThread).
        AppThread.idle();
        sMain.post(new Runnable() {
            @Override
            public void run() {
                Service s = create(r, copy);
                if (s != null) {
                    s.onStartCommand(copy, 0, startId);
                }
            }
        });
        return r.name;
    }

    /** {@code stopService}: whether a started service was stopped. */
    public static boolean stop(Intent intent) {
        ServiceInfo info = resolve(intent);
        if (info == null) {
            return RemoteServices.mayBeRemote(intent, sApp.getPackageName())
                    && AmClient.stopService(intent);
        }
        if (!Processes.isLocal(info)) {
            return AmClient.stopService(new Intent(intent).setComponent(
                    new ComponentName(info.packageName, info.name)));
        }
        synchronized (sLock) {
            Record r = sRecords.get(info.name);
            if (r == null || !r.started) {
                return false;
            }
            r.started = false;
            postDestroyIfUnused(r);
        }
        return true;
    }

    /**
     * {@code stopSelf}/{@code stopSelfResult}: stops the service unless {@code startId}
     * ({@code < 0}: any) is not its latest start, as on Android.
     */
    public static boolean stopSelf(Service service, int startId) {
        synchronized (sLock) {
            for (Record r : sRecords.values()) {
                if (r.service != service) {
                    continue;
                }
                if (startId >= 0 && startId != r.lastStartId) {
                    return false;
                }
                r.started = false;
                postDestroyIfUnused(r);
                return true;
            }
        }
        return false;
    }

    /** {@code bindService}: whether the intent names one of the app's services. */
    public static boolean bind(Intent intent, ServiceConnection connection, int flags,
            Executor executor) {
        return bind(intent, connection, flags, executor, null);
    }

    /**
     * {@code bindService}, or {@code bindIsolatedService} with {@code instanceName}: whether
     * the intent names a service.
     */
    public static boolean bind(Intent intent, ServiceConnection connection, int flags,
            Executor executor, String instanceName) {
        if (Processes.isIsolated()) {
            throw new SecurityException("Isolated process not allowed to call bindService");
        }
        boolean bound = bindAny(intent, connection, flags, executor, instanceName);
        if (!bound) {
            synchronized (sLock) {
                sFailed.add(connection);
            }
        }
        return bound;
    }

    private static boolean bindAny(Intent intent, ServiceConnection connection, int flags,
            Executor executor, String instanceName) {
        if (connection == null) {
            throw new IllegalArgumentException("connection is null");
        }
        if ((flags & Context.BIND_EXTERNAL_SERVICE) != 0) {
            Log.w(TAG, "Unable to bind service " + intent
                    + ": external services are not supported");
            return false;
        }
        ServiceInfo info = resolve(intent);
        if (info == null && HostInputMethod.PACKAGE.equals(intent.getComponent() != null
                ? intent.getComponent().getPackageName() : intent.getPackage())) {
            // The desktop's input method has no real service: only the system binds one.
            Log.w(TAG, "Unable to bind service " + intent + ": requires "
                    + android.Manifest.permission.BIND_INPUT_METHOD);
            return false;
        }
        if (info == null && RemoteServices.mayBeRemote(intent, sApp.getPackageName())) {
            return RemoteServices.bind(intent, connection, flags, executor, sMain,
                    instanceName);
        }
        if (info == null) {
            Log.w(TAG, "Unable to bind service " + intent + ": not found");
            return false;
        }
        if (instanceName != null && !isolated(info)) {
            // AOSP ActiveServices.retrieveServiceLocked.
            throw new IllegalArgumentException("Can't use instance name '" + instanceName
                    + "' with non-isolated service '" + info.name + "'");
        }
        if (!Processes.isLocal(info)) {
            return RemoteServices.bind(new Intent(intent).setComponent(
                    new ComponentName(info.packageName, info.name)), connection, flags,
                    executor, sMain, instanceName);
        }
        final Record r;
        final Binding b;
        final Connection c = new Connection(connection, flags, executor);
        synchronized (sLock) {
            r = record(info);
            Binding found = null;
            for (Binding binding : r.bindings) {
                if (binding.intent.filterEquals(intent)) {
                    found = binding;
                }
            }
            if (found == null) {
                found = new Binding(new Intent(intent).setComponent(r.name));
                r.bindings.add(found);
            }
            b = found;
            b.connections.add(c);
        }
        sMain.post(new Runnable() {
            @Override
            public void run() {
                connect(r, b, c);
            }
        });
        return true;
    }

    /** The broker binds a service of this process for another process ({@link RemoteServices}). */
    static boolean hostBind(Intent intent, ServiceConnection connection) {
        return bindAny(intent, connection, Context.BIND_AUTO_CREATE, null, null);
    }

    /** Whether {@code connection} is bound to a service, of this process or another. */
    public static boolean isBound(ServiceConnection connection) {
        synchronized (sLock) {
            for (Record r : sRecords.values()) {
                for (Binding b : r.bindings) {
                    for (Connection c : b.connections) {
                        if (c.connection == connection) {
                            return true;
                        }
                    }
                }
            }
        }
        return RemoteServices.isBound(connection);
    }

    /** {@code unbindService}: drops every binding of {@code connection}. */
    public static void unbind(ServiceConnection connection) {
        boolean found = false;
        synchronized (sLock) {
            found = sFailed.remove(connection);
            for (Record r : sRecords.values()) {
                boolean bound = false;
                for (final Binding b : r.bindings) {
                    if (!b.connections.removeIf(c -> c.connection == connection)) {
                        continue;
                    }
                    found = bound = true;
                    if (b.connections.isEmpty() && b.requested) {
                        final Record record = r;
                        sMain.post(new Runnable() {
                            @Override
                            public void run() {
                                unbound(record, b);
                            }
                        });
                    }
                }
                if (bound) {
                    postDestroyIfUnused(r);
                }
            }
        }
        if (!found && !RemoteServices.unbind(connection)) {
            throw new IllegalArgumentException("Service not registered: " + connection);
        }
    }

    /**
     * The task was removed (its window closed, or {@code finishAndRemoveTask}), on the main
     * thread: as Android's activity manager does then, every started service gets
     * {@code onTaskRemoved(rootIntent)}, and those declared {@code android:stopWithTask} are
     * stopped (destroyed now, unless still bound). The process ends with the task right after.
     */
    static void taskRemoved(Intent rootIntent) {
        ArrayList<Record> started = new ArrayList<>();
        synchronized (sLock) {
            for (Record r : sRecords.values()) {
                if (r.started && r.service != null) {
                    started.add(r);
                }
            }
        }
        for (Record r : started) {
            try {
                r.service.onTaskRemoved(rootIntent);
            } catch (RuntimeException e) {
                Log.w(TAG, "onTaskRemoved of " + r.name.flattenToShortString() + " threw", e);
            }
            if ((r.info.flags & ServiceInfo.FLAG_STOP_WITH_TASK) == 0) {
                continue;
            }
            Service s;
            synchronized (sLock) {
                r.started = false;
                if (r.autoCreateBound() || r.service == null) {
                    continue;
                }
                s = r.service;
                r.service = null;
                sRecords.remove(r.info.name);
            }
            destroy(r, s);
        }
    }

    // ---- main thread ----

    /**
     * The service of {@code r}, created ({@code onCreate}) if needed for {@code intent}; null
     * on failure.
     */
    private static Service create(Record r, Intent intent) {
        synchronized (sLock) {
            if (r.service != null) {
                return r.service;
            }
        }
        Service s;
        try {
            s = AppFactory.service(sApp.getClassLoader(), r.info.name, intent);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException("Unable to instantiate service " + r.info.name + ": " + e,
                    e);
        }
        final ContextImpl base = sAppContext.newComponentContext();
        s.attach(base, sApp);
        base.setOuterContext(s);
        synchronized (sLock) {
            r.service = s;
        }
        s.onCreate();
        return s;
    }

    /** Delivers {@code b}'s binder to {@code c}, calling {@code onBind} first if needed. */
    private static void connect(Record r, Binding b, Connection c) {
        boolean wait;
        synchronized (sLock) {
            if (!b.connections.contains(c)) {
                return; // unbound before it connected
            }
            wait = r.service == null && !r.started
                    && (c.flags & Context.BIND_AUTO_CREATE) == 0;
        }
        if (wait) {
            // ponytail: without BIND_AUTO_CREATE only an existing service binds; a later
            // start does not connect the waiting connection (Android does).
            return;
        }
        Service s = create(r, b.intent);
        boolean call;
        boolean rebind;
        synchronized (sLock) {
            call = !b.requested;
            rebind = b.rebind;
            b.requested = true;
            b.rebind = false;
        }
        if (call) {
            if (rebind) {
                s.onRebind(b.intent);
            } else {
                IBinder binder = s.onBind(b.intent);
                synchronized (sLock) {
                    b.binder = binder;
                }
            }
        }
        final IBinder binder;
        synchronized (sLock) {
            binder = b.binder;
        }
        c.post(new Runnable() {
            @Override
            public void run() {
                synchronized (sLock) {
                    if (!b.connections.contains(c)) {
                        return;
                    }
                }
                if (binder != null) {
                    c.connection.onServiceConnected(r.name, binder);
                } else {
                    c.connection.onNullBinding(r.name);
                }
            }
        });
    }

    /** The last connection of {@code b} went: {@code onUnbind}. */
    private static void unbound(Record r, Binding b) {
        Service s;
        synchronized (sLock) {
            s = r.service;
            if (s == null || !b.connections.isEmpty() || !b.requested) {
                return;
            }
            b.requested = false;
        }
        boolean rebind = s.onUnbind(b.intent);
        synchronized (sLock) {
            // A rebind reuses the binder; a fresh bind asks onBind again.
            b.rebind = rebind;
            if (!rebind) {
                b.binder = null;
            }
        }
    }

    /** Posts {@code onDestroy} for a service neither started nor auto-create bound. */
    private static void postDestroyIfUnused(final Record r) {
        sMain.post(new Runnable() {
            @Override
            public void run() {
                Service s;
                synchronized (sLock) {
                    if (r.started || r.autoCreateBound() || r.service == null) {
                        return;
                    }
                    s = r.service;
                    r.service = null;
                    sRecords.remove(r.info.name);
                }
                destroy(r, s);
                AppThread.idle();
            }
        });
    }

    /**
     * Destroys service {@code s} of {@code r} (already detached from it), on the main thread:
     * as AOSP's {@code ActiveServices.bringDownServiceLocked}, each intent still bound gets its
     * {@code onUnbind} first (an unbind posted for it but not yet run then finds no service
     * and does nothing), then {@code onDestroy}.
     */
    private static void destroy(Record r, Service s) {
        ArrayList<Binding> bound = new ArrayList<>();
        synchronized (sLock) {
            for (Binding b : r.bindings) {
                if (b.requested) {
                    b.requested = false;
                    bound.add(b);
                }
            }
        }
        for (Binding b : bound) {
            s.onUnbind(b.intent);
        }
        s.onDestroy();
    }

    /**
     * The component {@code service} runs as: its manifest name, which an
     * {@code AppComponentFactory} may have instantiated as another class (Bitwarden's
     * {@code .Autofill.AutofillService} is a {@code BitwardenAutofillService}), as AOSP's
     * {@code Service.getClassName()} keeps it. Its own class when it is not one of this
     * process's services (a job service).
     */
    public static ComponentName component(Service service) {
        synchronized (sLock) {
            for (Record r : sRecords.values()) {
                if (r.service == service) {
                    return r.name;
                }
            }
        }
        return new ComponentName(service, service.getClass());
    }

    /** {@code startForeground}/{@code stopForeground} of {@code service}. */
    public static void foreground(Service service, boolean on) {
        synchronized (sLock) {
            for (Record r : sRecords.values()) {
                if (r.service == service) {
                    r.foreground = on;
                }
            }
        }
        AppThread.idle();
    }

    /** Whether a service runs in the foreground (any thread). */
    static boolean hasForeground() {
        synchronized (sLock) {
            for (Record r : sRecords.values()) {
                if (r.foreground && r.service != null) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Whether background limits leave service {@code info}, started with {@code intent}, alone:
     * microG's connection to Google's push servers, as Google Play services is on the
     * battery-optimization allowlist of every phone that has it. Only its connecting counts,
     * which microG asks for only while push notifications are turned on (off by default): a
     * start for anything else (an app's upstream message) holds no process.
     */
    private static boolean allowlisted(ServiceInfo info, Intent intent) {
        return "org.microg.gms.gcm.mcs.CONNECT".equals(intent.getAction())
                && "org.microg.gms.gcm.McsService".equals(info.name)
                && "com.google.android.gms".equals(info.packageName);
    }

    /** Whether background limits stop {@code r}; the user's own restriction spares nothing. */
    private static boolean limited(Record r) {
        return r.started && !r.foreground
                && (!r.allowlisted || Processes.backgroundRestricted());
    }

    /** Whether a service runs that background limits stop ({@link #stopInBackground}). */
    static boolean anyLimited() {
        synchronized (sLock) {
            return sRecords.values().stream().anyMatch(Services::limited);
        }
    }

    /** Whether a service is started (not stopped since). */
    static boolean anyStarted() {
        synchronized (sLock) {
            for (Record r : sRecords.values()) {
                if (r.started) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * The app went idle in the background (see {@link AppThread}): as AOSP's
     * {@code ActiveServices.stopInBackgroundLocked}, every started service not in the
     * foreground nor allowlisted is stopped ({@code onDestroy} unless still bound); those too
     * if {@code all}.
     */
    static void stopInBackground(boolean all) {
        synchronized (sLock) {
            for (Record r : sRecords.values()) {
                if (limited(r) || all && r.started && !r.foreground) {
                    Log.w(TAG, "Stopping service due to app idle: "
                            + r.name.flattenToShortString());
                    r.started = false;
                    postDestroyIfUnused(r);
                }
            }
        }
    }
}
