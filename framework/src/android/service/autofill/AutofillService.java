package android.service.autofill;

/**
 * An autofill service. Bound by Droiduin (as by system_server on Android) only while the user
 * chose it, for the apps the user fills: its binder is Droiduin's session host
 * ({@code droiduin.autofill.AutofillHost}), which runs the sessions in this process and calls
 * {@link #onConnected}, {@link #onFillRequest}, {@link #onSaveRequest} and
 * {@link #onDisconnected} on the main thread, as AOSP's {@code IAutoFillService} does.
 */
public abstract class AutofillService extends android.app.Service {
    public static final String EXTRA_FILL_RESPONSE = "android.service.autofill.extra.FILL_RESPONSE";
    public static final String SERVICE_INTERFACE = "android.service.autofill.AutofillService";
    public static final String SERVICE_META_DATA = "android.autofill";

    private droiduin.autofill.AutofillHost mHost;

    public AutofillService() {
    }
    /** No fill event history is kept (AOSP's answer when there is none). */
    @Deprecated public final android.service.autofill.FillEventHistory getFillEventHistory() {
        return null;
    }
    public final android.os.IBinder onBind(android.content.Intent p0) {
        if (!SERVICE_INTERFACE.equals(p0.getAction())) {
            android.util.Log.w("AutofillService", "Tried to bind to wrong intent (should be "
                    + SERVICE_INTERFACE + ": " + p0);
            return null;
        }
        if (mHost == null) {
            mHost = new droiduin.autofill.AutofillHost(this);
        }
        return mHost;
    }
    @Override
    public boolean onUnbind(android.content.Intent intent) {
        if (mHost != null) {
            mHost.unbound();
        }
        return false;
    }
    public void onConnected() {
    }
    public void onDisconnected() {
    }
    public abstract void onFillRequest(android.service.autofill.FillRequest p0, android.os.CancellationSignal p1, android.service.autofill.FillCallback p2);
    public abstract void onSaveRequest(android.service.autofill.SaveRequest p0, android.service.autofill.SaveCallback p1);
    public void onSavedDatasetsInfoRequest(android.service.autofill.SavedDatasetsInfoCallback p0) {
        p0.onError(android.service.autofill.SavedDatasetsInfoCallback.ERROR_UNSUPPORTED);
    }
    public void onSessionDestroyed(android.service.autofill.FillEventHistory p0) {
    }
}
