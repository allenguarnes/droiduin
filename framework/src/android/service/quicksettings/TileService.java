package android.service.quicksettings;

/**
 * A quick settings tile's service. A desktop has no quick settings panel, so nothing ever binds
 * a TileService: {@link #onBind} returns null (the panel would unbind), {@link #getQsTile} is
 * null and the lifecycle callbacks never come. What the service may still call answers as on an
 * unlocked device without a screen lock: not locked, not secure, {@link #unlockAndRun} runs at
 * once, activities and dialogs start directly (there is no panel to collapse), and
 * {@link #requestListeningState} finds no status bar, as AOSP logs without one.
 */
public class TileService extends android.app.Service {
    private static final String TAG = "TileService";

    public static final String ACTION_QS_TILE = "android.service.quicksettings.action.QS_TILE";
    public static final String ACTION_QS_TILE_PREFERENCES = "android.service.quicksettings.action.QS_TILE_PREFERENCES";
    public static final String META_DATA_ACTIVE_TILE = "android.service.quicksettings.ACTIVE_TILE";
    public static final String META_DATA_TOGGLEABLE_TILE = "android.service.quicksettings.TOGGLEABLE_TILE";

    public TileService() {
    }

    /** Null: no panel ever binds this service, so it has no tile. */
    public final Tile getQsTile() {
        return null;
    }

    public final boolean isLocked() {
        return false;
    }

    public final boolean isSecure() {
        return false;
    }

    @Override
    public android.os.IBinder onBind(android.content.Intent intent) {
        return null;
    }

    public void onClick() {
    }

    public void onStartListening() {
    }

    public void onStopListening() {
    }

    public void onTileAdded() {
    }

    public void onTileRemoved() {
    }

    public static final void requestListeningState(android.content.Context context,
            android.content.ComponentName component) {
        android.util.Log.e(TAG, "No StatusBarManager service found");
    }

    public final void showDialog(android.app.Dialog dialog) {
        dialog.show();
    }

    /** Throws from API 34 on, as AOSP does; before, starts the activity. */
    @Deprecated public final void startActivityAndCollapse(android.content.Intent intent) {
        if (getApplicationInfo().targetSdkVersion
                >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            throw new UnsupportedOperationException(
                    "startActivityAndCollapse: Starting activity from TileService using an Intent"
                            + " is not allowed.");
        }
        startActivity(intent);
    }

    public final void startActivityAndCollapse(android.app.PendingIntent pendingIntent) {
        java.util.Objects.requireNonNull(pendingIntent);
        try {
            pendingIntent.send();
        } catch (android.app.PendingIntent.CanceledException e) {
            android.util.Log.w(TAG, "startActivityAndCollapse: " + e);
        }
    }

    /** Runs {@code runnable} now: there is no lock screen to dismiss first. */
    public final void unlockAndRun(Runnable runnable) {
        runnable.run();
    }
}
