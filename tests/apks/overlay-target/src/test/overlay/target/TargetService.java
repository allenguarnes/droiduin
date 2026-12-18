package test.overlay.target;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.util.Log;

/**
 * The overlaid package's own service (tests/framework/overlay.sh): logs the action of each
 * bind and start, so the test can tell its own service answering (an undeclared action)
 * from the component's service taking the declared one (nothing logged here).
 */
public class TargetService extends Service {
    private static final String TAG = "OverlayTarget";

    @Override
    public IBinder onBind(Intent intent) {
        Log.i(TAG, "TargetService onBind action=" + intent.getAction()
                + " caller=" + intent.getStringExtra("caller"));
        return new Binder();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Log.i(TAG, "TargetService onStartCommand action="
                + (intent == null ? "null" : intent.getAction()));
        return START_NOT_STICKY;
    }
}
