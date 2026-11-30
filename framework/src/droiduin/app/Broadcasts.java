package droiduin.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Handler;

import java.util.ArrayList;

/**
 * In-process broadcasts: an Intent sent by the app reaches the receivers the app registered
 * at runtime ({@link Context#registerReceiver}) whose filter matches, on each receiver's
 * handler (the main thread by default), as on Android. Ordered broadcasts run one receiver at
 * a time by descending filter priority, carry the result along, stop on abort, and end at the
 * result receiver. The app's enabled manifest {@code <receiver>}s take part too: a new
 * instance per delivery, given the Application as context, as Android starts them. An
 * explicit intent (with a component) reaches only that manifest receiver, or the alarm
 * receiver of the app's private calendar ({@link PrivateCalendar}). The only system
 * senders are the framework's own services (network, Wi-Fi); broadcasts such as
 * {@code BOOT_COMPLETED} never arrive.
 *
 * <p>Runtime-only broadcasts skip manifest receivers, as Android's activity manager does:
 * those flagged {@link Intent#FLAG_RECEIVER_REGISTERED_ONLY} (battery changed), and
 * {@code CONNECTIVITY_ACTION} for apps targeting API 24+ (ConnectivityService sends it with
 * {@code setMaxManifestReceiverApiLevel(M)}). Android 8's limit on implicit broadcasts
 * applies only to apps in the background, which a running app here never is.
 *
 * <p>Sticky broadcasts: the last intent per {@link Intent#filterEquals} identity is kept, in
 * this process (each process runs its own framework). Registering returns the first one the
 * filter matches and delivers each match to the new receiver as an initial sticky broadcast.
 */
public final class Broadcasts {
    private static final String TAG = "Broadcasts";

    /**
     * A runtime registration, or a manifest receiver ({@code receiver} null, {@code manifest}
     * its class name; created for each delivery).
     */
    private record Registration(BroadcastReceiver receiver, IntentFilter filter,
            Context context, Handler handler, String manifest) {
        BroadcastReceiver instance(Intent intent) {
            if (receiver != null) {
                return receiver;
            }
            if (sCalendarAlarms && PrivateCalendar.RECEIVER.equals(manifest)) {
                return new PrivateCalendar.AlarmReceiver();
            }
            try {
                return AppFactory.receiver(context.getClassLoader(), manifest, intent);
            } catch (ReflectiveOperationException e) {
                throw new RuntimeException("Unable to instantiate receiver " + manifest, e);
            }
        }
    }

    /** Every live registration, in registration order. */
    private static final ArrayList<Registration> sRegistrations = new ArrayList<>();
    /** The manifest receivers: one registration per intent filter (or none, if explicit only). */
    private static final ArrayList<Registration> sManifest = new ArrayList<>();
    private static final ArrayList<Registration> sExplicit = new ArrayList<>();
    /** The private calendar's alarm receiver takes part ({@link #registerManifest}). */
    private static volatile boolean sCalendarAlarms;
    /** The sticky intents, in the order first sent. */
    private static final ArrayList<Intent> sSticky = new ArrayList<>();

    /** Makes the app's enabled manifest receivers take part; once, at startup. */
    static void registerManifest(Context app, ApplicationPackageManager pm) {
        Handler main = new Handler(app.getMainLooper());
        synchronized (sRegistrations) {
            for (ManifestInfo.ComponentEntry e : pm.receivers()) {
                if (e.info.name == null || !Processes.isLocal(e.info)) {
                    continue;
                }
                sExplicit.add(new Registration(null, null, app, main, e.info.name));
                for (IntentFilter f : e.filters) {
                    sManifest.add(new Registration(null, f, app, main, e.info.name));
                }
            }
            // The alarms of the app's private calendar, which name Calendar Storage's receiver
            // in the app's package (PrivateCalendar); not in Calendar Storage, whose own it is.
            if (PrivateCalendar.requested() && sExplicit.stream()
                    .noneMatch(r -> PrivateCalendar.RECEIVER.equals(r.manifest))) {
                sExplicit.add(new Registration(null, null, app, main, PrivateCalendar.RECEIVER));
                sCalendarAlarms = true;
            }
        }
    }

    /** Whether manifest receiver {@code r} is enabled now (the package manager can change it). */
    private static boolean enabled(Registration r) {
        if (r.manifest == null
                || sCalendarAlarms && PrivateCalendar.RECEIVER.equals(r.manifest)) {
            return true;
        }
        try {
            return r.context.getPackageManager().getReceiverInfo(
                    new android.content.ComponentName(r.context, r.manifest),
                    android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS).isEnabled();
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private Broadcasts() {}

    /**
     * Registers {@code receiver} (null: only asks for the sticky intent) and returns the first
     * sticky intent {@code filter} matches, or null.
     */
    static Intent register(Context context, BroadcastReceiver receiver, IntentFilter filter,
            Handler scheduler) {
        ArrayList<Intent> sticky = new ArrayList<>();
        Registration registration = receiver == null ? null : new Registration(receiver, filter,
                context, scheduler != null ? scheduler : new Handler(context.getMainLooper()),
                null);
        synchronized (sRegistrations) {
            for (Intent intent : sSticky) {
                if (matches(filter, intent)) {
                    sticky.add(new Intent(intent));
                }
            }
            if (registration != null) {
                sRegistrations.add(registration);
            }
        }
        if (registration != null) {
            for (Intent intent : sticky) {
                deliver(registration, intent, true);
            }
        }
        return sticky.isEmpty() ? null : sticky.get(0);
    }

    /**
     * Keeps {@code intent} as the sticky one of its kind without delivering it: a framework
     * service publishing its current state.
     */
    public static void stick(Intent intent) {
        Intent copy = new Intent(intent);
        synchronized (sRegistrations) {
            for (int i = 0; i < sSticky.size(); i++) {
                if (sSticky.get(i).filterEquals(intent)) {
                    sSticky.set(i, copy);
                    return;
                }
            }
            sSticky.add(copy);
        }
    }

    /** Keeps {@code intent} sticky, as {@code sendStickyBroadcast} does before sending it. */
    static void stickForSend(Intent intent) {
        if (intent.getComponent() != null) {
            throw new SecurityException("Sticky broadcasts can't target a specific component");
        }
        stick(intent);
    }

    static void unstick(Intent intent) {
        synchronized (sRegistrations) {
            sSticky.removeIf(i -> i.filterEquals(intent));
        }
    }

    private static boolean matches(IntentFilter filter, Intent intent) {
        return filter.match(intent.getAction(), intent.getType(), intent.getScheme(),
                intent.getData(), intent.getCategories(), TAG) >= 0;
    }

    static void unregister(BroadcastReceiver receiver) {
        synchronized (sRegistrations) {
            if (!sRegistrations.removeIf(r -> r.receiver == receiver)) {
                throw new IllegalArgumentException("Receiver not registered: " + receiver);
            }
        }
    }

    /**
     * The registrations {@code intent} reaches, highest priority first: for an explicit
     * intent, its manifest receiver; else the runtime registrations, then the manifest
     * receivers (one delivery each), whose filter matches.
     */
    private static ArrayList<Registration> matching(Intent intent) {
        ArrayList<Registration> out = new ArrayList<>();
        android.content.ComponentName component = intent.getComponent();
        synchronized (sRegistrations) {
            if (component != null) {
                for (Registration r : sExplicit) {
                    if (r.manifest.equals(component.getClassName())
                            && r.context.getPackageName().equals(component.getPackageName())) {
                        out.add(r);
                    }
                }
            } else {
                ArrayList<String> seen = new ArrayList<>();
                for (ArrayList<Registration> list : java.util.List.of(sRegistrations, sManifest)) {
                    for (Registration r : list) {
                        if ((r.manifest == null || !seen.contains(r.manifest))
                                && matches(r.filter, intent)) {
                            out.add(r);
                            if (r.manifest != null) {
                                seen.add(r.manifest);
                            }
                        }
                    }
                }
            }
        }
        out.removeIf(r -> r.manifest != null && !toManifest(r, intent) || !enabled(r));
        // Stable: equal priorities keep registration order.
        out.sort((a, b) -> Integer.compare(priority(b), priority(a)));
        return out;
    }

    /** Whether {@code intent} may reach manifest receiver {@code r} (see the class comment). */
    @SuppressWarnings("deprecation")
    private static boolean toManifest(Registration r, Intent intent) {
        if ((intent.getFlags() & Intent.FLAG_RECEIVER_REGISTERED_ONLY) != 0) {
            return false;
        }
        return !android.net.ConnectivityManager.CONNECTIVITY_ACTION.equals(intent.getAction())
                || r.context.getApplicationInfo().targetSdkVersion
                        <= android.os.Build.VERSION_CODES.M;
    }

    private static int priority(Registration r) {
        return r.filter != null ? r.filter.getPriority() : 0;
    }

    static void send(Intent intent) {
        for (Registration r : matching(intent)) {
            deliver(r, intent, false);
        }
    }

    /**
     * Posts a copy of {@code intent} to {@code r}, unordered; a runtime receiver unregistered
     * by then doesn't get it.
     */
    private static void deliver(Registration r, Intent intent, boolean initialSticky) {
        final Intent copy = new Intent(intent);
        r.handler.post(() -> {
            if (r.receiver != null) {
                synchronized (sRegistrations) {
                    if (!sRegistrations.contains(r)) {
                        return;
                    }
                }
            }
            BroadcastReceiver receiver = r.instance(copy);
            BroadcastReceiver.PendingResult result = new BroadcastReceiver.PendingResult(
                    0, null, null, false, initialSticky, null);
            receiver.setPendingResult(result);
            receiver.onReceive(r.context, copy);
            receiver.setPendingResult(null);
        });
    }

    /**
     * An ordered broadcast; {@code remotePermission} non-null-or-{@code remote}: it then also
     * goes to other apps' receivers, after this app's, through droiduin-system
     * ({@link RemoteBroadcasts}).
     */
    static void sendOrdered(Context sender, Intent intent, BroadcastReceiver resultReceiver,
            Handler scheduler, int code, String data, Bundle extras) {
        sendOrdered(sender, intent, resultReceiver, scheduler, code, data, extras, false, null);
    }

    /**
     * Ordered broadcasts run one after the other, in send order, as Android's ordered queue
     * does: the next starts once the one before ended at its result receiver.
     * {@code remote}: after this app's receivers, other apps' (with {@code permission}).
     */
    static void sendOrdered(Context sender, Intent intent, BroadcastReceiver resultReceiver,
            Handler scheduler, int code, String data, Bundle extras, boolean remote,
            String permission) {
        Ordered o = new Ordered(sender, intent, matching(intent), resultReceiver, scheduler,
                remote, permission);
        o.mCode = code;
        o.mData = data;
        o.mExtras = extras;
        boolean start;
        synchronized (sOrderedQueue) {
            sOrderedQueue.add(o);
            start = sOrderedQueue.size() == 1;
        }
        if (start) {
            o.next(code, data, extras);
        }
    }

    /** Ordered broadcasts not ended yet; the first runs. */
    private static final java.util.ArrayDeque<Ordered> sOrderedQueue = new java.util.ArrayDeque<>();

    /** {@code o} ended: the next queued ordered broadcast starts. */
    private static void orderedDone(Ordered o) {
        Ordered next;
        synchronized (sOrderedQueue) {
            if (sOrderedQueue.peekFirst() != o) {
                return;
            }
            sOrderedQueue.pollFirst();
            next = sOrderedQueue.peekFirst();
        }
        if (next != null) {
            next.next(next.mCode, next.mData, next.mExtras);
        }
    }

    /** One ordered broadcast walking its receivers. */
    private static final class Ordered {
        private final Context mSender;
        private final Intent mIntent;
        private final ArrayList<Registration> mReceivers;
        private final BroadcastReceiver mResultReceiver;
        private final Handler mResultHandler;
        private final boolean mRemote;
        private final String mPermission;
        private boolean mRemoteSent;
        private int mIndex;
        /** The initial result, for a queued start. */
        int mCode;
        String mData;
        Bundle mExtras;

        Ordered(Context sender, Intent intent, ArrayList<Registration> receivers,
                BroadcastReceiver resultReceiver, Handler scheduler, boolean remote,
                String permission) {
            mSender = sender;
            mIntent = intent;
            mReceivers = receivers;
            mResultReceiver = resultReceiver;
            mResultHandler = scheduler != null ? scheduler : new Handler(sender.getMainLooper());
            mRemote = remote;
            mPermission = permission;
        }

        /**
         * Delivers to the next receiver; then to other apps' (when remote); then to the result
         * receiver, which ends it.
         */
        void next(int code, String data, Bundle extras) {
            if (mIndex < mReceivers.size()) {
                Registration r = mReceivers.get(mIndex++);
                deliver(r, r.context, r.handler, code, data, extras, true);
                return;
            }
            if (mRemote && !mRemoteSent) {
                mRemoteSent = true;
                // Other apps' receivers go on from this result; when there are none, the
                // broker says so at once and the result receiver runs here as usual.
                if (RemoteBroadcasts.sendOrdered(mSender, mIntent, mPermission,
                        mResultReceiver, mResultHandler, code, data,
                        () -> orderedDone(this)) > 0) {
                    return;
                }
            }
            if (mResultReceiver != null) {
                deliver(new Registration(mResultReceiver, null, mSender, mResultHandler, null),
                        mSender, mResultHandler, code, data, extras, false);
            }
            orderedDone(this);
        }

        private void deliver(Registration r, Context context, Handler handler,
                int code, String data, Bundle extras, boolean continues) {
            final Intent copy = new Intent(mIntent);
            handler.post(() -> {
                BroadcastReceiver receiver = r.instance(copy);
                BroadcastReceiver.PendingResult[] self = new BroadcastReceiver.PendingResult[1];
                // The result receiver gets the final result, but not as an ordered delivery.
                BroadcastReceiver.PendingResult result = new BroadcastReceiver.PendingResult(
                        code, data, extras, continues, false,
                        continues ? () -> finished(self[0]) : null);
                self[0] = result;
                receiver.setPendingResult(result);
                receiver.onReceive(context, copy);
                // Unless the receiver took the result with goAsync, the delivery ends here.
                if (receiver.getPendingResult() == result) {
                    receiver.setPendingResult(null);
                    result.finish();
                }
            });
        }

        private void finished(BroadcastReceiver.PendingResult result) {
            if (result.getAbortBroadcast()) {
                mIndex = mReceivers.size();
                mRemoteSent = true;
            }
            next(result.getResultCode(), result.getResultData(), result.getResultExtras(false));
        }
    }
}
