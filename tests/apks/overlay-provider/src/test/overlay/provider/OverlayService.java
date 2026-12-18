package test.overlay.provider;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.util.Log;

/**
 * The overlaid service (tests/framework/overlay.sh): logs what each bind looks like from
 * here — the action, the target class the caller named (the target package's own service,
 * which never runs), and the caller — so the test can see the redirect reached this
 * package's code.
 */
public class OverlayService extends Service {
    private static final String TAG = "OverlayProvider";

    @Override
    public void onCreate() {
        Log.i(TAG, "OverlayService onCreate");
    }

    @Override
    public IBinder onBind(Intent intent) {
        Log.i(TAG, "OverlayService onBind action=" + intent.getAction() + " target="
                + (intent.getComponent() == null ? "none" : intent.getComponent().getClassName())
                + " caller=" + intent.getStringExtra("caller"));
        return new Binder();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Log.i(TAG, "OverlayService onStartCommand action="
                + (intent == null ? "null" : intent.getAction())
                + " caller=" + (intent == null ? "null" : intent.getStringExtra("caller")));
        return START_NOT_STICKY;
    }

    @Override
    public boolean onUnbind(Intent intent) {
        Log.i(TAG, "OverlayService onUnbind");
        return false;
    }

    @Override
    public void onDestroy() {
        Log.i(TAG, "OverlayService onDestroy");
    }
}
