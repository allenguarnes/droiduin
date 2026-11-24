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
 * explicit intent (with a component) reaches only that manifest receiver. There is no
 * system: nothing else sends broadcasts (so system broadcasts such as
 * {@code BOOT_COMPLETED} never arrive) and nothing is sticky.
 */
final class Broadcasts {
    private static final String TAG = "Broadcasts";

    /**
     * A runtime registration, or a manifest receiver ({@code receiver} null, {@code manifest}
     * its class name; created for each delivery).
     */
    private record Registration(BroadcastReceiver receiver, IntentFilter filter,
            Context context, Handler handler, String manifest) {
        BroadcastReceiver instance() {
            if (receiver != null) {
                return receiver;
            }
            try {
                return (BroadcastReceiver) context.getClassLoader().loadClass(manifest)
                        .getDeclaredConstructor().newInstance();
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
        }
    }

    /** Whether manifest receiver {@code r} is enabled now (the package manager can change it). */
    private static boolean enabled(Registration r) {
        if (r.manifest == null) {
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

    static void register(Context context, BroadcastReceiver receiver, IntentFilter filter,
            Handler scheduler) {
        if (receiver == null) {
            return; // A query for the sticky intent, and there are none.
        }
        Handler handler = scheduler != null ? scheduler : new Handler(context.getMainLooper());
        synchronized (sRegistrations) {
            sRegistrations.add(new Registration(receiver, filter, context, handler, null));
        }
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
                                && r.filter.match(intent.getAction(), intent.getType(),
                                        intent.getScheme(), intent.getData(),
                                        intent.getCategories(), TAG) >= 0) {
                            out.add(r);
                            if (r.manifest != null) {
                                seen.add(r.manifest);
                            }
                        }
                    }
                }
            }
        }
        out.removeIf(r -> !enabled(r));
        // Stable: equal priorities keep registration order.
        out.sort((a, b) -> Integer.compare(priority(b), priority(a)));
        return out;
    }

    private static int priority(Registration r) {
        return r.filter != null ? r.filter.getPriority() : 0;
    }

    static void send(Intent intent) {
        for (Registration r : matching(intent)) {
            final Intent copy = new Intent(intent);
            r.handler.post(() -> {
                BroadcastReceiver receiver = r.instance();
                BroadcastReceiver.PendingResult result =
                        new BroadcastReceiver.PendingResult(0, null, null, false, null);
                receiver.setPendingResult(result);
                receiver.onReceive(r.context, copy);
                receiver.setPendingResult(null);
            });
        }
    }

    static void sendOrdered(Context sender, Intent intent, BroadcastReceiver resultReceiver,
            Handler scheduler, int code, String data, Bundle extras) {
        new Ordered(sender, intent, matching(intent), resultReceiver, scheduler)
                .next(code, data, extras);
    }

    /** One ordered broadcast walking its receivers. */
    private static final class Ordered {
        private final Context mSender;
        private final Intent mIntent;
        private final ArrayList<Registration> mReceivers;
        private final BroadcastReceiver mResultReceiver;
        private final Handler mResultHandler;
        private int mIndex;

        Ordered(Context sender, Intent intent, ArrayList<Registration> receivers,
                BroadcastReceiver resultReceiver, Handler scheduler) {
            mSender = sender;
            mIntent = intent;
            mReceivers = receivers;
            mResultReceiver = resultReceiver;
            mResultHandler = scheduler != null ? scheduler : new Handler(sender.getMainLooper());
        }

        /** Delivers to the next receiver, or to the result receiver when done. */
        void next(int code, String data, Bundle extras) {
            if (mIndex < mReceivers.size()) {
                Registration r = mReceivers.get(mIndex++);
                deliver(r, r.context, r.handler, code, data, extras, true);
            } else if (mResultReceiver != null) {
                deliver(new Registration(mResultReceiver, null, mSender, mResultHandler, null),
                        mSender, mResultHandler, code, data, extras, false);
            }
        }

        private void deliver(Registration r, Context context, Handler handler,
                int code, String data, Bundle extras, boolean continues) {
            final Intent copy = new Intent(mIntent);
            handler.post(() -> {
                BroadcastReceiver receiver = r.instance();
                BroadcastReceiver.PendingResult[] self = new BroadcastReceiver.PendingResult[1];
                // The result receiver gets the final result, but not as an ordered delivery.
                BroadcastReceiver.PendingResult result = new BroadcastReceiver.PendingResult(
                        code, data, extras, continues, continues ? () -> finished(self[0]) : null);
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
            }
            next(result.getResultCode(), result.getResultData(), result.getResultExtras(false));
        }
    }
}
