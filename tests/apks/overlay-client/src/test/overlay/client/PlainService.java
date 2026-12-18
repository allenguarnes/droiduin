package test.overlay.client;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.util.Log;

/**
 * The client app's own service (tests/framework/overlay.sh), the one its own
 * {@code droiduin.overlay} meta-data would take for com.example.overlay.PLAIN if an ordinary
 * app's meta-data counted: it is not, so this service never runs and the target package's own
 * service answers that action.
 */
public class PlainService extends Service {
    private static final String TAG = "OverlayClient";

    @Override
    public IBinder onBind(Intent intent) {
        Log.i(TAG, "PlainService onBind action=" + intent.getAction());
        return new Binder();
    }
}
