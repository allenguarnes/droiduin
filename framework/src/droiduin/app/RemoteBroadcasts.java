package droiduin.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Binder;
import android.os.Handler;
import android.os.Parcel;
import android.util.Log;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;

/**
 * Broadcasts between apps and between the app's processes, through droiduin-system's activity
 * manager ({@link AmClient}); this process's own receivers stay in {@link Broadcasts}.
 *
 * <p>Sending: an intent that may reach other apps (no package or component of this app's
 * own), or any intent when the app has other processes, also goes to the broker, which
 * delivers it to other apps' registered and manifest receivers, and to the app's receivers,
 * registered and manifest, in its other processes. An ordered one runs this app's receivers first, then the other apps' with the
 * result so far, and ends at the result receiver through a {@link Receiver} binder (or here,
 * at once, when no other app takes it). A protected system broadcast the app sends reaches
 * only its own receivers: the broker refuses it from apps (Android throws instead; apps and
 * tests here use such sends to stand in for the system, which runs in-process).
 *
 * <p>Receiving: a runtime receiver registered without {@code RECEIVER_NOT_EXPORTED} for an
 * action other apps may send (not a protected {@code android.*} one) is also registered with
 * the broker, as a {@link Receiver} (AOSP's {@code LoadedApk.ReceiverDispatcher.InnerReceiver}).
 * When the app has other processes, one registered with {@code RECEIVER_NOT_EXPORTED} for
 * such an action is too, as not exported: only the app's other processes reach it. One for a
 * broadcast droiduin-system sends ({@link #FROM_BROKER}) always is, so the system reaches it
 * even when not exported, as on Android.
 * A manifest receiver runs here when the broker schedules it ({@link #hostReceive}), the
 * process started in the background if needed. Both tell the broker when they finished, so
 * ordered broadcasts go on and the process can go idle. Result extras stay in each process.
 */
final class RemoteBroadcasts {
    private static final String TAG = "RemoteBroadcasts";

    /** Runtime receivers registered with the broker, and their binders. */
    private static final IdentityHashMap<BroadcastReceiver, ArrayList<Receiver>> sRegistered =
            new IdentityHashMap<>();

    private RemoteBroadcasts() {}

    /**
     * Whether {@code intent} may reach another app's receivers, or the app's own in another
     * of its processes.
     */
    static boolean mayBeRemote(Intent intent, String ownPackage) {
        return RemoteServices.mayBeRemote(intent, ownPackage) || Processes.count() > 1;
    }

    /** Protected broadcasts droiduin-system itself sends (its account manager and clock). */
    private static final java.util.Set<String> FROM_BROKER = java.util.Set.of(
            android.accounts.AccountManager.LOGIN_ACCOUNTS_CHANGED_ACTION,
            android.accounts.AccountManager.ACTION_ACCOUNT_REMOVED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_DATE_CHANGED);

    /** Whether {@code filter} takes a broadcast droiduin-system sends. */
    private static boolean fromBroker(IntentFilter filter) {
        for (Iterator<String> it = filter.actionsIterator(); it != null && it.hasNext();) {
            if (FROM_BROKER.contains(it.next())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether another process (an app's, or the broker) may send a broadcast {@code filter}
     * takes.
     */
    private static boolean sendable(IntentFilter filter) {
        for (Iterator<String> it = filter.actionsIterator(); it != null && it.hasNext();) {
            String action = it.next();
            if (!action.startsWith("android.")) {
                return true;
            }
        }
        return fromBroker(filter);
    }

    // ---- receivers ----

    static void register(Context context, BroadcastReceiver receiver, IntentFilter filter,
            String permission, Handler handler, int flags) {
        if (receiver == null || !sendable(filter)) {
            return;
        }
        boolean exported = (flags & Context.RECEIVER_NOT_EXPORTED) == 0;
        // The system's broadcasts reach it even so, as on Android.
        if (!exported && Processes.count() == 1 && !fromBroker(filter)) {
            return;
        }
        Receiver r = new Receiver(receiver, context,
                handler != null ? handler : new Handler(context.getMainLooper()));
        r.mFilter = filter;
        r.mPermission = permission;
        r.mExported = exported;
        if (!AmClient.registerReceiver(r, filter, permission, exported)) {
            Log.w(TAG, "Receiver for " + filter.getAction(0)
                    + " not visible outside this process");
            return;
        }
        synchronized (sRegistered) {
            sRegistered.computeIfAbsent(receiver, k -> new ArrayList<>()).add(r);
        }
    }

    /** Whether {@code receiver} was registered with the broker (it no longer is). */
    static boolean unregister(BroadcastReceiver receiver) {
        ArrayList<Receiver> list;
        synchronized (sRegistered) {
            list = sRegistered.remove(receiver);
        }
        if (list == null) {
            return false;
        }
        for (Receiver r : list) {
            r.mGone = true;
            AmClient.unregisterReceiver(r);
        }
        return true;
    }

    /** Registers every runtime receiver again (a new connection to droiduin-system). */
    static void reregister() {
        ArrayList<Receiver> all = new ArrayList<>();
        synchronized (sRegistered) {
            for (ArrayList<Receiver> list : sRegistered.values()) {
                all.addAll(list);
            }
        }
        for (Receiver r : all) {
            if (!r.mGone
                    && !AmClient.registerReceiver(r, r.mFilter, r.mPermission, r.mExported)) {
                Log.w(TAG, "Receiver for " + r.mFilter.getAction(0)
                        + " not registered again");
            }
        }
    }

    /** A receiver's binder: the broker's deliveries, run on its handler. */
    private static final class Receiver extends Binder {
        final BroadcastReceiver mReceiver;
        final Context mContext;
        final Handler mHandler;
        /** What it was registered with (none for a result receiver). */
        IntentFilter mFilter;
        String mPermission;
        boolean mExported;
        volatile boolean mGone;
        /** An ordered broadcast's end: runs after its result receiver (which may be none). */
        Runnable mDone;

        Receiver(BroadcastReceiver receiver, Context context, Handler handler) {
            mReceiver = receiver;
            mContext = context;
            mHandler = handler;
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (!AmClient.fromSystem() || code != AmClient.PERFORM_RECEIVE) {
                return false;
            }
            long id = data.readLong();
            boolean ordered = data.readInt() != 0;
            int resultCode = data.readInt();
            String resultData = data.readString();
            data.readString();
            Intent intent = AmClient.readIntent(data, mContext.getClassLoader());
            mHandler.post(() -> {
                if (mGone && id != 0) {
                    AmClient.finishReceiver(id, resultCode, resultData, false);
                    return;
                }
                if (mReceiver != null) {
                    run(mReceiver, mContext, intent, id, ordered, resultCode, resultData, false);
                }
                if (mDone != null) {
                    mDone.run();
                }
            });
            return true;
        }
    }

    /**
     * Runs {@code receiver} for a delivery: {@code id} 0 for one with nothing to finish (an
     * unordered delivery, or the final result of an ordered broadcast).
     */
    private static void run(BroadcastReceiver receiver, Context context, Intent intent, long id,
            boolean ordered, int code, String data, boolean manifest) {
        BroadcastReceiver.PendingResult[] self = new BroadcastReceiver.PendingResult[1];
        Runnable onFinish = id == 0 ? null : () -> {
            BroadcastReceiver.PendingResult r = self[0];
            AmClient.finishReceiver(id, r.getResultCode(), r.getResultData(),
                    r.getAbortBroadcast());
            if (manifest) {
                AppThread.receiverFinished();
            }
        };
        BroadcastReceiver.PendingResult result =
                new BroadcastReceiver.PendingResult(code, data, null, ordered, false, onFinish);
        self[0] = result;
        receiver.setPendingResult(result);
        try {
            receiver.onReceive(context, intent);
        } finally {
            // Unless the receiver took the result with goAsync, the delivery ends here.
            if (receiver.getPendingResult() == result) {
                receiver.setPendingResult(null);
                if (id != 0) {
                    result.finish();
                }
            }
        }
    }

    /** Main thread: manifest receiver {@code cls} of this app gets {@code intent}. */
    static void hostReceive(long id, boolean ordered, int code, String data, String cls,
            Intent intent) {
        android.app.Application app = Services.application();
        BroadcastReceiver receiver;
        try {
            receiver = AppFactory.receiver(app.getClassLoader(), cls, intent);
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w(TAG, "Unable to instantiate receiver " + cls, e);
            AmClient.finishReceiver(id, code, data, false);
            return;
        }
        intent.setComponent(new android.content.ComponentName(app.getPackageName(), cls));
        AppThread.receiverStarted();
        run(receiver, app, intent, id, ordered, code, data, true);
    }

    // ---- sending ----

    /**
     * Sends {@code intent} to other apps. A protected system broadcast (which the app also
     * sent to itself, as the framework's own services do) goes nowhere else: the broker
     * refuses it from apps.
     */
    static void send(Intent intent, String receiverPermission) {
        AmClient.broadcast(intent, receiverPermission, false, null, 0, null);
    }

    /**
     * The other apps' part of an ordered broadcast, after this app's receivers
     * ({@link Broadcasts}): how many receivers of other apps it goes to. When some, their
     * final result reaches {@code resultReceiver} on {@code handler} (if any), then
     * {@code done} runs; when none, nothing is called back.
     */
    static int sendOrdered(Context sender, Intent intent, String receiverPermission,
            BroadcastReceiver resultReceiver, Handler handler, int code, String data,
            Runnable done) {
        Receiver to = new Receiver(resultReceiver, sender, handler);
        to.mDone = done;
        return AmClient.broadcast(intent, receiverPermission, true, to, code, data);
    }
}
