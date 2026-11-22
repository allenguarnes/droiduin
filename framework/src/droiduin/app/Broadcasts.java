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
 * result receiver. There is no system: nothing else sends broadcasts, nothing is sticky, and
 * receivers declared in the manifest are not started (logged once per broadcast).
 */
final class Broadcasts {
    private static final String TAG = "Broadcasts";

    private record Registration(BroadcastReceiver receiver, IntentFilter filter,
            Context context, Handler handler) {}

    /** Every live registration, in registration order. */
    private static final ArrayList<Registration> sRegistrations = new ArrayList<>();

    private Broadcasts() {}

    static void register(Context context, BroadcastReceiver receiver, IntentFilter filter,
            Handler scheduler) {
        if (receiver == null) {
            return; // A query for the sticky intent, and there are none.
        }
        Handler handler = scheduler != null ? scheduler : new Handler(context.getMainLooper());
        synchronized (sRegistrations) {
            sRegistrations.add(new Registration(receiver, filter, context, handler));
        }
    }

    static void unregister(BroadcastReceiver receiver) {
        synchronized (sRegistrations) {
            if (!sRegistrations.removeIf(r -> r.receiver == receiver)) {
                throw new IllegalArgumentException("Receiver not registered: " + receiver);
            }
        }
    }

    /** The registrations whose filter matches {@code intent}, highest priority first. */
    private static ArrayList<Registration> matching(Intent intent) {
        ArrayList<Registration> out = new ArrayList<>();
        synchronized (sRegistrations) {
            for (Registration r : sRegistrations) {
                if (r.filter.match(intent.getAction(), intent.getType(), intent.getScheme(),
                        intent.getData(), intent.getCategories(), TAG) >= 0) {
                    out.add(r);
                }
            }
        }
        // Stable: equal priorities keep registration order.
        out.sort((a, b) -> Integer.compare(b.filter.getPriority(), a.filter.getPriority()));
        if (out.isEmpty() && intent.getComponent() != null) {
            android.util.Log.i(TAG, "not delivered (manifest receivers are not started): "
                    + intent);
        }
        return out;
    }

    static void send(Intent intent) {
        for (Registration r : matching(intent)) {
            final Intent copy = new Intent(intent);
            r.handler.post(() -> {
                BroadcastReceiver.PendingResult result =
                        new BroadcastReceiver.PendingResult(0, null, null, false, null);
                r.receiver.setPendingResult(result);
                r.receiver.onReceive(r.context, copy);
                r.receiver.setPendingResult(null);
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
                deliver(r.receiver, r.context, r.handler, code, data, extras, true);
            } else if (mResultReceiver != null) {
                deliver(mResultReceiver, mSender, mResultHandler, code, data, extras, false);
            }
        }

        private void deliver(BroadcastReceiver receiver, Context context, Handler handler,
                int code, String data, Bundle extras, boolean continues) {
            final Intent copy = new Intent(mIntent);
            handler.post(() -> {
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
