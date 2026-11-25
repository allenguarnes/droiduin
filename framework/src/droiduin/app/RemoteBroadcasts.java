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
 * Broadcasts between apps, through droiduin-system's activity manager ({@link AmClient}); the
 * app's own receivers stay in {@link Broadcasts}.
 *
 * <p>Sending: an intent that may reach other apps (no package or component of this app's
 * own) also goes to the broker, which delivers it to other apps' registered and manifest
 * receivers. An ordered one runs this app's receivers first, then the other apps' with the
 * result so far, and ends at the result receiver through a {@link Receiver} binder.
 *
 * <p>Receiving: a runtime receiver registered without {@code RECEIVER_NOT_EXPORTED} for an
 * action other apps may send (not a protected {@code android.*} one) is also registered with
 * the broker, as a {@link Receiver} (AOSP's {@code LoadedApk.ReceiverDispatcher.InnerReceiver}).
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

    /** Whether {@code intent} may reach another app's receivers. */
    static boolean mayBeRemote(Intent intent, String ownPackage) {
        return RemoteServices.mayBeRemote(intent, ownPackage);
    }

    /** Whether other apps may send a broadcast {@code filter} takes. */
    private static boolean exportable(IntentFilter filter, int flags) {
        if ((flags & Context.RECEIVER_NOT_EXPORTED) != 0) {
            return false;
        }
        for (Iterator<String> it = filter.actionsIterator(); it != null && it.hasNext();) {
            if (!it.next().startsWith("android.")) {
                return true;
            }
        }
        return false;
    }

    // ---- receivers ----

    static void register(Context context, BroadcastReceiver receiver, IntentFilter filter,
            String permission, Handler handler, int flags) {
        if (receiver == null || !exportable(filter, flags)) {
            return;
        }
        Receiver r = new Receiver(receiver, context,
                handler != null ? handler : new Handler(context.getMainLooper()));
        if (!AmClient.registerReceiver(r, filter, permission)) {
            Log.w(TAG, "Receiver for " + filter.getAction(0) + " not visible to other apps");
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

    /** A receiver's binder: the broker's deliveries, run on its handler. */
    private static final class Receiver extends Binder {
        final BroadcastReceiver mReceiver;
        final Context mContext;
        final Handler mHandler;
        volatile boolean mGone;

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
                run(mReceiver, mContext, intent, id, ordered, resultCode, resultData, false);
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
            receiver = (BroadcastReceiver) app.getClassLoader().loadClass(cls)
                    .getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException | ClassCastException e) {
            Log.w(TAG, "Unable to instantiate receiver " + cls, e);
            AmClient.finishReceiver(id, code, data, false);
            return;
        }
        intent.setComponent(new android.content.ComponentName(app.getPackageName(), cls));
        AppThread.receiverStarted();
        run(receiver, app, intent, id, ordered, code, data, true);
    }

    // ---- sending ----

    static void send(Intent intent, String receiverPermission) {
        AmClient.broadcast(intent, receiverPermission, false, null, 0, null);
    }

    /**
     * Ordered across apps: this app's receivers, then the others' (from the broker), then
     * {@code resultReceiver} on {@code scheduler} (null: the sender's main thread).
     */
    static void sendOrdered(Context sender, Intent intent, String receiverPermission,
            BroadcastReceiver resultReceiver, Handler scheduler, int code, String data,
            android.os.Bundle extras) {
        Handler handler = scheduler != null ? scheduler : new Handler(sender.getMainLooper());
        BroadcastReceiver remote = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent received) {
                Receiver to = resultReceiver == null ? null
                        : new Receiver(resultReceiver, sender, handler);
                AmClient.broadcast(intent, receiverPermission, true, to, getResultCode(),
                        getResultData());
            }
        };
        Broadcasts.sendOrdered(sender, intent, remote, null, code, data, extras);
    }
}
