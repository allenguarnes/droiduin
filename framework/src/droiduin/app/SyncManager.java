package droiduin.app;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.content.AbstractThreadedSyncAdapter;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.PeriodicSync;
import android.content.ServiceConnection;
import android.content.SyncAdapterType;
import android.content.SyncContext;
import android.content.SyncInfo;
import android.content.SyncResult;
import android.content.SyncStatusObserver;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.content.res.TypedArray;
import android.content.res.XmlResourceParser;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;

import org.xmlpull.v1.XmlPullParser;

import java.io.File;
import java.io.FileOutputStream;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;

/**
 * Android's sync manager (AOSP {@code SyncManager} and {@code SyncStorageEngine}) for the app's
 * own sync adapters, in its process: there is no system server, and an app syncs its own
 * authorities. What apps observe through {@link ContentResolver} behaves as on Android:
 *
 * <ul>
 * <li>Adapters are the app's services with an {@code android.content.SyncAdapter} intent
 * filter and {@code <sync-adapter>} meta-data (authority, account type, {@code userVisible},
 * {@code supportsUploading}, {@code allowParallelSyncs}, {@code isAlwaysSyncable},
 * {@code settingsActivity}).
 * <li>Settings are kept in {@code <data dir>/.droiduin_sync}: the master switch (on by
 * default), and per account and authority whether it is syncable (unknown, -1, by default; 1
 * for an always-syncable adapter), synced automatically (off by default) and its periodic
 * syncs. They are the app's own, so the master switch is per app.
 * <li>A sync runs when requested ({@code requestSync}; one that isn't manual or
 * {@code SYNC_EXTRAS_IGNORE_SETTINGS} only with master and automatic sync on and the account
 * syncable), when automatic sync, syncability or the master switch is turned on, at its
 * period, 30 s after a change notified with {@code syncToNetwork} (an upload sync, for
 * adapters that support uploading), and for an account added while the app runs. An account
 * of unknown syncability gets an initialization sync ({@code SYNC_EXTRAS_INITIALIZE}) once
 * the adapter's {@code onUnsyncableAccount} agrees, also when the app starts.
 * <li>Running a sync binds the adapter's service in this process and starts it on the adapter
 * behind the binder ({@link AbstractThreadedSyncAdapter#of}); its {@link SyncResult} decides
 * what comes next as in AOSP: a soft error retries after a back-off (30 s, doubling up to an
 * hour) unless {@code SYNC_EXTRAS_DO_NOT_RETRY}, a hard error doesn't, a sync already in
 * progress retries in 10 s, {@code moreRecordsToGet} and {@code fullSyncRequested} sync
 * again, and {@code delayUntil} holds back the next one. One sync per adapter at a time unless
 * it allows parallel syncs, and one per account and authority.
 * <li>{@code isSyncActive}, {@code isSyncPending}, {@code getCurrentSyncs} and the status
 * listeners ({@code SYNC_OBSERVER_TYPE_SETTINGS}, {@code _PENDING}, {@code _ACTIVE}, called on
 * the sync manager's thread as on a binder thread) follow the operations.
 * </ul>
 *
 * <p>Scheduling runs on a thread of its own ("SyncManager"), started at the first sync. Like
 * {@code JobScheduler} here, nothing runs while the app doesn't: a periodic sync due while it
 * was closed runs when it starts. An adapter whose service runs in another of the app's
 * processes is not run (its syncs are dropped, logged once).
 */
public final class SyncManager {
    private static final String TAG = "SyncManager";
    private static final String FILE = ".droiduin_sync";
    /** AOSP {@code SyncManager.LOCAL_SYNC_DELAY}. */
    private static final long LOCAL_SYNC_DELAY_MS = 30_000;
    /** AOSP {@code DELAY_RETRY_SYNC_IN_PROGRESS_IN_SECONDS}. */
    private static final long IN_PROGRESS_RETRY_MS = 10_000;
    /** AOSP's initial and maximum sync back-off. */
    private static final long INITIAL_BACKOFF_MS = 30_000;
    private static final long MAX_BACKOFF_MS = 3_600_000;
    /** AOSP {@code JobInfo.getMinPeriodMillis}: periodic syncs run at most every 15 minutes. */
    private static final long MIN_PERIOD_S = 15 * 60;
    /** Wait after the app starts before its syncs are looked at, so they don't slow it. */
    private static final long START_DELAY_MS = 1000;

    /** Guards everything below. */
    private static final Object sLock = new Object();
    private static boolean sLoaded;
    private static boolean sMaster = true;
    private static final HashMap<Key, Status> sStatus = new HashMap<>();
    /** The app's adapters; null until discovered. */
    private static ArrayList<Adapter> sAdapters;
    private static final ArrayList<Op> sPending = new ArrayList<>();
    private static final ArrayList<Op> sActive = new ArrayList<>();
    private static final ArrayList<Listener> sListeners = new ArrayList<>();
    /** The accounts of the adapters' types, as last seen (to sync added ones). */
    private static HashSet<Account> sKnownAccounts;
    private static final HashSet<String> sWarnedRemote = new HashSet<>();
    private static Handler sHandler;

    private SyncManager() {}

    /** An account and authority's settings and state (AOSP {@code AuthorityInfo}). */
    private static final class Status {
        int syncable = -1;
        boolean enabled;
        final ArrayList<Periodic> periodic = new ArrayList<>();
        /** Elapsed-realtime back-off end and the back-off's length; 0: none. */
        long backoffUntil;
        long backoffDelay;
        /** Wall-clock time before which no sync runs ({@code SyncResult.delayUntil}). */
        long delayUntil;
    }

    private record Key(Account account, String authority) {}

    private static final class Periodic {
        final Bundle extras;
        final long period;
        final long flex;
        /** Wall-clock time of its last run (or of when it was added). */
        long lastRun;

        Periodic(Bundle extras, long period, long flex, long lastRun) {
            this.extras = extras;
            this.period = period;
            this.flex = flex;
            this.lastRun = lastRun;
        }
    }

    private static final class Adapter {
        final SyncAdapterType type;
        final ComponentName service;
        final boolean local;

        Adapter(SyncAdapterType type, ComponentName service, boolean local) {
            this.type = type;
            this.service = service;
            this.local = local;
        }
    }

    private static final class Listener {
        final int mask;
        final SyncStatusObserver observer;

        Listener(int mask, SyncStatusObserver observer) {
            this.mask = mask;
            this.observer = observer;
        }
    }

    /** A sync operation, pending or running (AOSP {@code SyncOperation}). */
    private static final class Op {
        final Account account;
        final Adapter adapter;
        final Bundle extras;
        /** Elapsed-realtime time it may run from. */
        long runAt;
        long startTime;
        SyncContext context;
        AbstractThreadedSyncAdapter bound;
        ServiceConnection connection;
        boolean done;

        Op(Account account, Adapter adapter, Bundle extras, long runAt) {
            this.account = account;
            this.adapter = adapter;
            this.extras = extras;
            this.runAt = runAt;
        }

        String authority() {
            return adapter.type.authority;
        }

        boolean flag(String key) {
            return extras.getBoolean(key, false);
        }

        boolean ignoresSettings() {
            return flag(ContentResolver.SYNC_EXTRAS_IGNORE_SETTINGS)
                    || flag(ContentResolver.SYNC_EXTRAS_INITIALIZE);
        }

        @Override
        public String toString() {
            return authority() + " (" + account.type + " account)";
        }
    }

    // ---------------------------------------------------------------------------------------
    // Settings (ContentResolver's static sync methods)

    public static boolean getMasterSyncAutomatically() {
        synchronized (sLock) {
            load();
            return sMaster;
        }
    }

    public static void setMasterSyncAutomatically(boolean sync) {
        synchronized (sLock) {
            load();
            if (sMaster == sync) {
                return;
            }
            sMaster = sync;
            save();
        }
        notifyListeners(ContentResolver.SYNC_OBSERVER_TYPE_SETTINGS);
        if (sync) {
            request(null, null, new Bundle(), 0); // AOSP REASON_MASTER_SYNC_AUTO
        }
    }

    public static boolean getSyncAutomatically(Account account, String authority) {
        synchronized (sLock) {
            load();
            for (java.util.Map.Entry<Key, Status> e : sStatus.entrySet()) {
                if ((account == null || account.equals(e.getKey().account))
                        && e.getKey().authority.equals(authority) && e.getValue().enabled) {
                    return true;
                }
            }
            return false;
        }
    }

    public static void setSyncAutomatically(Account account, String authority, boolean sync) {
        synchronized (sLock) {
            load();
            Status s = status(account, authority);
            if (s.enabled == sync) {
                return;
            }
            s.enabled = sync;
            save();
        }
        notifyListeners(ContentResolver.SYNC_OBSERVER_TYPE_SETTINGS);
        if (sync) {
            request(account, authority, new Bundle(), 0); // AOSP REASON_SYNC_AUTO
        }
    }

    /** AOSP {@code computeSyncable}: 0 without an adapter for the account's type. */
    public static int getIsSyncable(Account account, String authority) {
        Adapter adapter = account != null ? adapter(authority, account.type) : null;
        if (account == null) {
            for (Adapter a : adapters()) {
                if (a.type.authority.equals(authority)) {
                    adapter = a;
                }
            }
        }
        if (adapter == null) {
            return 0;
        }
        synchronized (sLock) {
            load();
            Status s = account != null ? sStatus.get(new Key(account, authority)) : null;
            int syncable = s != null ? s.syncable : -1;
            return syncable < 0 && adapter.type.isAlwaysSyncable() ? 1 : syncable;
        }
    }

    public static void setIsSyncable(Account account, String authority, int syncable) {
        final int value = syncable > 1 ? 1 : syncable < -1 ? -1 : syncable;
        synchronized (sLock) {
            load();
            Status s = status(account, authority);
            if (s.syncable == value) {
                return;
            }
            s.syncable = value;
            save();
        }
        notifyListeners(ContentResolver.SYNC_OBSERVER_TYPE_SETTINGS);
        if (value > 0) {
            request(account, authority, new Bundle(), 0); // AOSP REASON_IS_SYNCABLE
        }
    }

    public static void addPeriodicSync(Account account, String authority, Bundle extras,
            long period) {
        final long seconds = Math.max(period, MIN_PERIOD_S);
        // AOSP SyncStorageEngine.calculateDefaultFlexTime: 4 % of the period.
        final long flex = seconds * 4 / 100;
        synchronized (sLock) {
            load();
            Status s = status(account, authority);
            for (Periodic p : s.periodic) {
                if (PeriodicSync.syncExtrasEquals(p.extras, extras)) {
                    s.periodic.remove(p);
                    break;
                }
            }
            s.periodic.add(new Periodic(new Bundle(extras), seconds, flex,
                    System.currentTimeMillis()));
            save();
        }
        notifyListeners(ContentResolver.SYNC_OBSERVER_TYPE_SETTINGS);
        if (!adapters().isEmpty()) {
            post(SyncManager::schedule);
        }
    }

    public static void removePeriodicSync(Account account, String authority, Bundle extras) {
        synchronized (sLock) {
            load();
            Status s = sStatus.get(new Key(account, authority));
            if (s == null || !s.periodic.removeIf(
                    p -> PeriodicSync.syncExtrasEquals(p.extras, extras))) {
                return;
            }
            save();
        }
        notifyListeners(ContentResolver.SYNC_OBSERVER_TYPE_SETTINGS);
    }

    public static List<PeriodicSync> getPeriodicSyncs(Account account, String authority) {
        ArrayList<PeriodicSync> out = new ArrayList<>();
        synchronized (sLock) {
            load();
            Status s = sStatus.get(new Key(account, authority));
            if (s != null) {
                for (Periodic p : s.periodic) {
                    out.add(new PeriodicSync(account, authority, p.extras, p.period, p.flex));
                }
            }
        }
        return out;
    }

    public static SyncAdapterType[] getSyncAdapterTypes() {
        ArrayList<Adapter> adapters = adapters();
        SyncAdapterType[] out = new SyncAdapterType[adapters.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = adapters.get(i).type;
        }
        return out;
    }

    // ---------------------------------------------------------------------------------------
    // Operations

    /**
     * {@code requestSync}: schedules a sync of {@code authority} (null: every adapter's) for
     * {@code account} (null: every account of the adapter's type) after {@code delay} ms.
     */
    public static void request(Account account, String authority, Bundle extras, long delay) {
        if (adapters().isEmpty()) {
            return;
        }
        final Bundle copy = new Bundle(extras);
        post(() -> schedule(account, authority, copy, delay, false));
    }

    /** {@code notifyChange} with {@code syncToNetwork}: an upload sync of the authority. */
    public static void contentChanged(String authority) {
        if (authority == null || Services.application() == null) {
            return;
        }
        boolean uploads = false;
        for (Adapter a : adapters()) {
            uploads |= a.type.authority.equals(authority) && a.type.supportsUploading();
        }
        if (uploads) {
            Bundle extras = new Bundle();
            extras.putBoolean(ContentResolver.SYNC_EXTRAS_UPLOAD, true);
            request(null, authority, extras, LOCAL_SYNC_DELAY_MS);
        }
    }

    /** The app started: initialization syncs, periodic syncs due, and added accounts. */
    static void appStarted(Looper main) {
        new Handler(main).postDelayed(() -> {
            boolean local = false;
            for (Adapter a : adapters()) {
                local |= a.local;
            }
            if (local) {
                post(() -> {
                    watchAccounts();
                    schedule(null, null, new Bundle(), 0, true);
                });
            }
        }, START_DELAY_MS);
    }

    public static void cancel(Account account, String authority) {
        post(() -> cancelOps(account, authority, null));
    }

    /** {@code cancelSync(SyncRequest)}: its periodic sync, or its one-time syncs. */
    public static void cancel(android.content.SyncRequest request) {
        if (request.isPeriodic()) {
            removePeriodicSync(request.getAccount(), request.getProvider(), request.getBundle());
        } else {
            Bundle extras = request.getBundle();
            post(() -> cancelOps(request.getAccount(), request.getProvider(), extras));
        }
    }

    public static boolean isSyncActive(Account account, String authority) {
        synchronized (sLock) {
            for (Op op : sActive) {
                if (matches(op, account, authority)) {
                    return true;
                }
            }
            return false;
        }
    }

    public static boolean isSyncPending(Account account, String authority) {
        synchronized (sLock) {
            for (Op op : sPending) {
                if (matches(op, account, authority)) {
                    return true;
                }
            }
            return false;
        }
    }

    public static List<SyncInfo> getCurrentSyncs() {
        ArrayList<SyncInfo> out = new ArrayList<>();
        synchronized (sLock) {
            for (Op op : sActive) {
                out.add(new SyncInfo(0, op.account, op.authority(), op.startTime));
            }
        }
        return out;
    }

    public static Object addStatusChangeListener(int mask, SyncStatusObserver observer) {
        if (observer == null) {
            throw new IllegalArgumentException("you passed in a null callback");
        }
        Listener l = new Listener(mask, observer);
        synchronized (sLock) {
            sListeners.add(l);
        }
        return l;
    }

    public static void removeStatusChangeListener(Object handle) {
        if (handle == null) {
            throw new IllegalArgumentException("you passed in a null handle");
        }
        synchronized (sLock) {
            sListeners.remove(handle);
        }
    }

    // ---------------------------------------------------------------------------------------
    // The scheduler (its own thread)

    private static void post(Runnable r) {
        synchronized (sLock) {
            if (sHandler == null) {
                HandlerThread thread = new HandlerThread(TAG);
                thread.setDaemon(true);
                thread.start();
                sHandler = new Handler(thread.getLooper());
            }
            sHandler.post(r);
        }
    }

    /**
     * AOSP {@code scheduleSync}: one operation per adapter and account that may sync, or an
     * initialization sync for an account whose syncability is unknown ({@code initOnly}: only
     * those).
     */
    private static void schedule(Account account, String authority, Bundle extras, long delay,
            boolean initOnly) {
        if (extras.getBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, false)) {
            extras.putBoolean(ContentResolver.SYNC_EXTRAS_IGNORE_SETTINGS, true);
            extras.putBoolean(ContentResolver.SYNC_EXTRAS_IGNORE_BACKOFF, true);
        }
        final boolean ignoreSettings =
                extras.getBoolean(ContentResolver.SYNC_EXTRAS_IGNORE_SETTINGS, false);
        final boolean upload = extras.getBoolean(ContentResolver.SYNC_EXTRAS_UPLOAD, false);
        final long runAt = SystemClock.elapsedRealtime() + delay;
        boolean added = false;
        for (Adapter adapter : adapters()) {
            if (authority != null && !authority.equals(adapter.type.authority)) {
                continue;
            }
            if (account != null && !account.type.equals(adapter.type.accountType)) {
                continue;
            }
            for (Account a : account != null ? new Account[] {account}
                    : accounts(adapter.type.accountType)) {
                int syncable = getIsSyncable(a, adapter.type.authority);
                if (syncable == 0) {
                    continue;
                }
                if (syncable < 0) {
                    Bundle init = new Bundle();
                    init.putBoolean(ContentResolver.SYNC_EXTRAS_INITIALIZE, true);
                    added |= enqueue(new Op(a, adapter, init, runAt));
                    continue;
                }
                if (initOnly || (upload && !adapter.type.supportsUploading())) {
                    continue;
                }
                if (!ignoreSettings && !autoSync(a, adapter.type.authority)) {
                    continue;
                }
                added |= enqueue(new Op(a, adapter, new Bundle(extras), runAt));
            }
        }
        if (added) {
            notifyListeners(ContentResolver.SYNC_OBSERVER_TYPE_PENDING);
        }
        schedule();
    }

    private static boolean autoSync(Account account, String authority) {
        synchronized (sLock) {
            load();
            Status s = sStatus.get(new Key(account, authority));
            return sMaster && s != null && s.enabled;
        }
    }

    /** Adds an operation unless an equal one is pending (which keeps the earlier time). */
    private static boolean enqueue(Op op) {
        if (!op.adapter.local) {
            synchronized (sLock) {
                if (sWarnedRemote.add(op.adapter.service.getClassName())) {
                    Log.w(TAG, "Not syncing " + op.authority() + ": its adapter "
                            + op.adapter.service.getClassName() + " runs in another process");
                }
            }
            return false;
        }
        synchronized (sLock) {
            for (Op p : sPending) {
                if (p.adapter == op.adapter && p.account.equals(op.account)
                        && PeriodicSync.syncExtrasEquals(p.extras, op.extras)) {
                    p.runAt = Math.min(p.runAt, op.runAt);
                    return false;
                }
            }
            sPending.add(op);
            return true;
        }
    }

    /**
     * Starts the pending operations that may run now, queues the periodic syncs that are due,
     * and wakes up again for the next one.
     */
    private static void schedule() {
        final long now = SystemClock.elapsedRealtime();
        final long wall = System.currentTimeMillis();
        long next = Long.MAX_VALUE;
        // Periodic syncs that are due.
        ArrayList<Op> periodic = new ArrayList<>();
        synchronized (sLock) {
            load();
            for (java.util.Map.Entry<Key, Status> e : sStatus.entrySet()) {
                for (Periodic p : e.getValue().periodic) {
                    long due = p.lastRun + p.period * 1000;
                    if (due > wall) {
                        next = Math.min(next, now + (due - wall));
                        continue;
                    }
                    Adapter adapter = adapter(e.getKey().authority, e.getKey().account.type);
                    p.lastRun = wall;
                    if (adapter != null) {
                        periodic.add(new Op(e.getKey().account, adapter, new Bundle(p.extras),
                                now));
                    }
                    next = Math.min(next, now + p.period * 1000);
                }
            }
            if (!periodic.isEmpty()) {
                save();
            }
        }
        boolean added = false;
        for (Op op : periodic) {
            if (getIsSyncable(op.account, op.authority()) > 0
                    && autoSync(op.account, op.authority())) {
                added |= enqueue(op);
            }
        }
        if (added) {
            notifyListeners(ContentResolver.SYNC_OBSERVER_TYPE_PENDING);
        }

        ArrayList<Op> start = new ArrayList<>();
        ArrayList<Op> dropped = new ArrayList<>();
        synchronized (sLock) {
            for (Op op : new ArrayList<>(sPending)) {
                if (!op.ignoresSettings() && (getIsSyncable(op.account, op.authority()) <= 0
                        || !autoSync(op.account, op.authority()))) {
                    sPending.remove(op); // AOSP: no longer allowed to run
                    dropped.add(op);
                    continue;
                }
                long wait = op.runAt;
                Status s = sStatus.get(new Key(op.account, op.authority()));
                if (s != null && !op.flag(ContentResolver.SYNC_EXTRAS_IGNORE_BACKOFF)) {
                    wait = Math.max(wait, s.backoffUntil);
                    if (s.delayUntil > wall) {
                        wait = Math.max(wait, now + (s.delayUntil - wall));
                    }
                }
                if (wait > now) {
                    next = Math.min(next, wait);
                    continue;
                }
                if (busy(op, start)) {
                    continue; // it runs when the one in the way finishes
                }
                sPending.remove(op);
                op.startTime = now;
                sActive.add(op);
                start.add(op);
            }
        }
        if (!start.isEmpty() || !dropped.isEmpty()) {
            notifyListeners(ContentResolver.SYNC_OBSERVER_TYPE_PENDING
                    | (start.isEmpty() ? 0 : ContentResolver.SYNC_OBSERVER_TYPE_ACTIVE));
        }
        for (Op op : start) {
            run(op);
        }
        synchronized (sLock) {
            sHandler.removeCallbacks(RESCHEDULE);
            if (next != Long.MAX_VALUE) {
                sHandler.postDelayed(RESCHEDULE, next - now);
            }
        }
    }

    private static final Runnable RESCHEDULE = SyncManager::schedule;
    /** The result of a sync the adapter deferred ({@code onUnsyncableAccount} false). */
    private static final SyncResult DEFERRED = new SyncResult();

    /** Whether a running (or starting) sync keeps {@code op} from starting. */
    private static boolean busy(Op op, ArrayList<Op> starting) {
        ArrayList<Op> running = new ArrayList<>(sActive);
        running.addAll(starting);
        for (Op a : running) {
            if (a.adapter == op.adapter
                    && (!op.adapter.type.allowParallelSyncs() || a.account.equals(op.account))) {
                return true;
            }
        }
        return false;
    }

    /** Binds the adapter's service and starts the sync on it. */
    private static void run(Op op) {
        Log.i(TAG, "Syncing " + op + (op.flag(ContentResolver.SYNC_EXTRAS_INITIALIZE)
                ? " (initialization)" : op.flag(ContentResolver.SYNC_EXTRAS_UPLOAD)
                ? " (upload)" : ""));
        Context app = Services.application();
        op.connection = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder service) {
                AbstractThreadedSyncAdapter adapter = AbstractThreadedSyncAdapter.of(service);
                if (adapter == null) {
                    Log.w(TAG, op.adapter.service.getClassName()
                            + " didn't return a sync adapter's binder");
                    post(() -> finish(op, null));
                    return;
                }
                synchronized (sLock) {
                    if (op.done || op.bound != null) {
                        return;
                    }
                    op.bound = adapter;
                }
                // AOSP: an account of unknown syncability syncs only if the adapter agrees
                // (on the main thread, which this is).
                if (getIsSyncable(op.account, op.authority()) < 0
                        && !unsyncableAccountAgreed(adapter)) {
                    post(() -> finish(op, DEFERRED));
                    return;
                }
                op.context = new SyncContext(result -> post(() -> finish(op, result)));
                adapter.startSync(op.context, op.authority(), op.account, op.extras);
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                post(() -> finish(op, null));
            }
        };
        Intent intent = new Intent("android.content.SyncAdapter").setComponent(op.adapter.service);
        boolean bound;
        try {
            bound = app.bindService(intent, op.connection, Context.BIND_AUTO_CREATE);
        } catch (RuntimeException e) {
            Log.w(TAG, "Couldn't bind " + op.adapter.service.getClassName(), e);
            bound = false;
        }
        if (!bound) {
            finish(op, null);
        }
    }

    private static boolean unsyncableAccountAgreed(AbstractThreadedSyncAdapter adapter) {
        try {
            return adapter.onUnsyncableAccount();
        } catch (RuntimeException e) {
            Log.e(TAG, "Exception while calling onUnsyncableAccount, assuming 'true'", e);
            return true;
        }
    }

    /**
     * A sync ended with {@code result} (null: its adapter couldn't be reached, a soft error):
     * AOSP {@code runSyncFinishedOrCanceledH} and {@code maybeRescheduleSync}.
     */
    private static void finish(Op op, SyncResult result) {
        synchronized (sLock) {
            if (op.done) {
                return;
            }
            op.done = true;
            sActive.remove(op);
        }
        unbind(op);
        final long now = SystemClock.elapsedRealtime();
        final boolean noRetry = op.flag(ContentResolver.SYNC_EXTRAS_DO_NOT_RETRY);
        Op again = null;
        String outcome;
        synchronized (sLock) {
            Status s = status(op.account, op.authority());
            if (result == DEFERRED) {
                outcome = "deferred by the adapter";
            } else if (result != null && result.syncAlreadyInProgress) {
                outcome = "already in progress";
                again = new Op(op.account, op.adapter, op.extras, now + IN_PROGRESS_RETRY_MS);
            } else if (result != null && !result.hasError()) {
                outcome = "done";
                s.backoffUntil = 0;
                s.backoffDelay = 0;
                if (result.moreRecordsToGet) {
                    again = new Op(op.account, op.adapter, op.extras, now);
                }
            } else {
                outcome = result == null ? "adapter not reached" : result.toString();
                if (result == null || result.hasSoftError()) {
                    s.backoffDelay = s.backoffDelay == 0 ? INITIAL_BACKOFF_MS
                            : Math.min(s.backoffDelay * 2, MAX_BACKOFF_MS);
                    s.backoffUntil = now + s.backoffDelay;
                    if (!noRetry) {
                        // AOSP maybeRescheduleSync: the retry waits out the back-off.
                        Bundle extras = new Bundle(op.extras);
                        extras.remove(ContentResolver.SYNC_EXTRAS_IGNORE_BACKOFF);
                        again = new Op(op.account, op.adapter, extras, now);
                    }
                }
            }
            if (result != null && result.delayUntil > 0) {
                s.delayUntil = result.delayUntil * 1000;
            }
        }
        Log.i(TAG, "Synced " + op + ": " + outcome + " in " + (now - op.startTime) + " ms");
        if (again != null) {
            enqueue(again);
        }
        if (result != null && result.fullSyncRequested) {
            enqueue(new Op(op.account, op.adapter, new Bundle(), now));
        }
        notifyListeners(ContentResolver.SYNC_OBSERVER_TYPE_ACTIVE
                | ContentResolver.SYNC_OBSERVER_TYPE_PENDING);
        schedule();
    }

    private static void unbind(Op op) {
        if (op.connection != null) {
            try {
                Services.application().unbindService(op.connection);
            } catch (RuntimeException e) {
                // not bound
            }
        }
    }

    /**
     * Cancels pending and running syncs (null: any account, authority or extras); without
     * extras it also ends their back-off (AOSP {@code clearScheduledSyncOperations}).
     */
    private static void cancelOps(Account account, String authority, Bundle extras) {
        ArrayList<Op> canceled = new ArrayList<>();
        boolean pending;
        synchronized (sLock) {
            if (extras == null) {
                for (java.util.Map.Entry<Key, Status> e : sStatus.entrySet()) {
                    if ((account == null || account.equals(e.getKey().account))
                            && (authority == null || authority.equals(e.getKey().authority))) {
                        e.getValue().backoffUntil = 0;
                        e.getValue().backoffDelay = 0;
                    }
                }
            }
            pending = sPending.removeIf(op -> matches(op, account, authority)
                    && (extras == null || PeriodicSync.syncExtrasEquals(op.extras, extras)));
            for (Op op : new ArrayList<>(sActive)) {
                if (matches(op, account, authority)
                        && (extras == null || PeriodicSync.syncExtrasEquals(op.extras, extras))) {
                    op.done = true;
                    sActive.remove(op);
                    canceled.add(op);
                }
            }
        }
        for (Op op : canceled) {
            Log.i(TAG, "Canceled the sync of " + op);
            AbstractThreadedSyncAdapter adapter = op.bound;
            if (adapter != null && op.context != null) {
                adapter.cancelSync(op.context);
            }
            unbind(op);
        }
        if (pending || !canceled.isEmpty()) {
            notifyListeners(ContentResolver.SYNC_OBSERVER_TYPE_PENDING
                    | (canceled.isEmpty() ? 0 : ContentResolver.SYNC_OBSERVER_TYPE_ACTIVE));
            schedule();
        }
    }

    private static boolean matches(Op op, Account account, String authority) {
        return (account == null || account.equals(op.account))
                && (authority == null || authority.equals(op.authority()));
    }

    // ---------------------------------------------------------------------------------------
    // Accounts

    /** The app's view of the accounts of {@code type}. */
    private static Account[] accounts(String type) {
        try {
            return AccountManager.get(Services.application()).getAccountsByType(type);
        } catch (RuntimeException e) {
            Log.w(TAG, "Couldn't list the accounts of " + type, e);
            return new Account[0];
        }
    }

    /** Syncs the accounts that get added while the app runs (AOSP onAccountsUpdated). */
    private static void watchAccounts() {
        sKnownAccounts = new HashSet<>(currentAccounts());
        try {
            AccountManager.get(Services.application()).addOnAccountsUpdatedListener(
                    accounts -> post(SyncManager::accountsChanged), sHandler, false);
        } catch (RuntimeException e) {
            Log.w(TAG, "Couldn't watch the accounts", e);
        }
    }

    private static void accountsChanged() {
        HashSet<Account> now = new HashSet<>(currentAccounts());
        for (Account a : now) {
            if (!sKnownAccounts.contains(a)) {
                schedule(a, null, new Bundle(), 0, false);
            }
        }
        for (Account a : sKnownAccounts) {
            if (!now.contains(a)) {
                cancelOps(a, null, null);
            }
        }
        sKnownAccounts = now;
    }

    private static List<Account> currentAccounts() {
        HashSet<String> types = new HashSet<>();
        for (Adapter a : adapters()) {
            types.add(a.type.accountType);
        }
        ArrayList<Account> out = new ArrayList<>();
        for (String type : types) {
            out.addAll(java.util.Arrays.asList(accounts(type)));
        }
        return out;
    }

    // ---------------------------------------------------------------------------------------
    // Status listeners

    private static void notifyListeners(int which) {
        final ArrayList<Listener> targets = new ArrayList<>();
        synchronized (sLock) {
            for (Listener l : sListeners) {
                if ((l.mask & which) != 0) {
                    targets.add(l);
                }
            }
        }
        if (targets.isEmpty()) {
            return;
        }
        post(() -> {
            for (Listener l : targets) {
                l.observer.onStatusChanged(l.mask & which);
            }
        });
    }

    // ---------------------------------------------------------------------------------------
    // Adapters

    private static final int[] SYNC_ADAPTER_ATTRS = {
        android.R.attr.contentAuthority,
        android.R.attr.accountType,
        android.R.attr.userVisible,
        android.R.attr.supportsUploading,
        android.R.attr.allowParallelSyncs,
        android.R.attr.isAlwaysSyncable,
        android.R.attr.settingsActivity,
    };

    private static Adapter adapter(String authority, String accountType) {
        for (Adapter a : adapters()) {
            if (a.type.authority.equals(authority) && a.type.accountType.equals(accountType)) {
                return a;
            }
        }
        return null;
    }

    /** The app's sync adapters (AOSP {@code SyncAdaptersCache.parseServiceAttributes}). */
    private static ArrayList<Adapter> adapters() {
        synchronized (sLock) {
            if (sAdapters != null) {
                return sAdapters;
            }
        }
        ArrayList<Adapter> out = new ArrayList<>();
        Context app = Services.application();
        if (app == null) {
            return out; // not started yet: nothing to sync
        }
        PackageManager pm = app.getPackageManager();
        Intent intent = new Intent("android.content.SyncAdapter").setPackage(app.getPackageName());
        for (ResolveInfo ri : pm.queryIntentServices(intent, PackageManager.GET_META_DATA)) {
            ServiceInfo si = ri.serviceInfo;
            try (XmlResourceParser p = si.loadXmlMetaData(pm, "android.content.SyncAdapter")) {
                if (p == null) {
                    Log.w(TAG, "No android.content.SyncAdapter meta-data for " + si.name);
                    continue;
                }
                int type;
                while ((type = p.next()) != XmlPullParser.END_DOCUMENT
                        && type != XmlPullParser.START_TAG) {
                    // skip to the root element
                }
                if (!"sync-adapter".equals(p.getName())) {
                    Log.w(TAG, "Meta-data for " + si.name + " is not a sync-adapter");
                    continue;
                }
                TypedArray t = app.getResources().obtainAttributes(p, SYNC_ADAPTER_ATTRS);
                String authority = t.getString(0);
                String accountType = t.getString(1);
                if (authority == null || accountType == null) {
                    t.recycle();
                    continue;
                }
                SyncAdapterType sat = new SyncAdapterType(authority, accountType,
                        t.getBoolean(2, true), t.getBoolean(3, true), t.getBoolean(5, false),
                        t.getBoolean(4, false), t.getString(6), si.packageName);
                t.recycle();
                out.add(new Adapter(sat, new ComponentName(si.packageName, si.name),
                        Processes.isLocal(si)));
            } catch (org.xmlpull.v1.XmlPullParserException | java.io.IOException e) {
                Log.w(TAG, "Bad sync adapter " + si.name, e);
            }
        }
        synchronized (sLock) {
            if (sAdapters == null) {
                sAdapters = out;
            }
            return sAdapters;
        }
    }

    // ---------------------------------------------------------------------------------------
    // Persistence

    private static Status status(Account account, String authority) {
        if (account == null) {
            throw new IllegalArgumentException("account must not be null");
        }
        if (authority == null) {
            throw new IllegalArgumentException("authority must not be null");
        }
        return sStatus.computeIfAbsent(new Key(account, authority), k -> new Status());
    }

    private static File file() {
        Context app = Services.application();
        return app != null ? new File(app.getDataDir(), FILE) : null;
    }

    /** Reads the settings once (under sLock). */
    private static void load() {
        if (sLoaded) {
            return;
        }
        File f = file();
        if (f == null) {
            return; // before the app started: defaults, read again later
        }
        sLoaded = true;
        if (!f.exists()) {
            return;
        }
        try {
            for (String line : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) {
                String[] v = line.split("\t", -1);
                switch (v[0]) {
                    case "master" -> sMaster = "1".equals(v[1]);
                    case "authority" -> {
                        Status s = status(new Account(dec(v[2]), dec(v[1])), dec(v[3]));
                        s.syncable = Integer.parseInt(v[4]);
                        s.enabled = "1".equals(v[5]);
                    }
                    case "periodic" -> status(new Account(dec(v[2]), dec(v[1])), dec(v[3]))
                            .periodic.add(new Periodic(bundle(v[7]), Long.parseLong(v[4]),
                                    Long.parseLong(v[5]), Long.parseLong(v[6])));
                    default -> { }
                }
            }
        } catch (java.io.IOException | RuntimeException e) {
            Log.w(TAG, "Couldn't read the sync settings", e);
        }
    }

    /** Writes the settings (under sLock), replacing the file at once. */
    private static void save() {
        File f = file();
        if (f == null) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("master\t").append(sMaster ? 1 : 0).append('\n');
        for (java.util.Map.Entry<Key, Status> e : sStatus.entrySet()) {
            Key k = e.getKey();
            Status s = e.getValue();
            String target = enc(k.account.type) + '\t' + enc(k.account.name) + '\t'
                    + enc(k.authority);
            sb.append("authority\t").append(target).append('\t').append(s.syncable)
                    .append('\t').append(s.enabled ? 1 : 0).append('\n');
            for (Periodic p : s.periodic) {
                sb.append("periodic\t").append(target).append('\t').append(p.period)
                        .append('\t').append(p.flex).append('\t').append(p.lastRun)
                        .append('\t').append(bundle(p.extras)).append('\n');
            }
        }
        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        } catch (java.io.IOException e) {
            Log.w(TAG, "Couldn't save the sync settings", e);
            return;
        }
        if (!tmp.renameTo(f)) {
            Log.w(TAG, "Couldn't save the sync settings to " + f);
        }
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static String dec(String s) {
        return URLDecoder.decode(s, StandardCharsets.UTF_8);
    }

    private static String bundle(Bundle b) {
        Parcel p = Parcel.obtain();
        try {
            p.writeBundle(b);
            return Base64.encodeToString(p.marshall(), Base64.NO_WRAP);
        } finally {
            p.recycle();
        }
    }

    private static Bundle bundle(String s) {
        byte[] data = Base64.decode(s, Base64.NO_WRAP);
        Parcel p = Parcel.obtain();
        try {
            p.unmarshall(data, 0, data.length);
            p.setDataPosition(0);
            Bundle b = p.readBundle(SyncManager.class.getClassLoader());
            return b != null ? b : new Bundle();
        } finally {
            p.recycle();
        }
    }
}
