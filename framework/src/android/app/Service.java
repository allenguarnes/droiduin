package android.app;

/**
 * Base class of the app's services. {@code droiduin.app.Services} creates them in this
 * process and drives their lifecycle on the main thread; there is no binder, so
 * {@link #onBind} returns the object clients get. {@link #startForeground} posts its
 * notification as an ongoing one; a foreground service keeps the app's process running with
 * no window, and exempts it from background limits ({@code droiduin.app.AppThread}).
 */
public abstract class Service extends android.content.ContextWrapper implements android.content.ComponentCallbacks2 {
    public static final int START_CONTINUATION_MASK = 15;
    public static final int START_FLAG_REDELIVERY = 1;
    public static final int START_FLAG_RETRY = 2;
    public static final int START_NOT_STICKY = 2;
    public static final int START_REDELIVER_INTENT = 3;
    public static final int START_STICKY = 1;
    public static final int START_STICKY_COMPATIBILITY = 0;
    public static final int STOP_FOREGROUND_DETACH = 2;
    @Deprecated public static final int STOP_FOREGROUND_LEGACY = 0;
    public static final int STOP_FOREGROUND_REMOVE = 1;
    public Service() {
        super(null);
    }
    protected void dump(java.io.FileDescriptor p0, java.io.PrintWriter p1, String[] p2) {
    }
    public final android.app.Application getApplication() {
        return mApplication;
    }
    public final int getForegroundServiceType() {
        return mForegroundServiceType;
    }
    public abstract android.os.IBinder onBind(android.content.Intent p0);
    public void onConfigurationChanged(android.content.res.Configuration p0) {
    }
    public void onCreate() {
    }
    public void onDestroy() {
    }
    public void onLowMemory() {
    }
    public void onRebind(android.content.Intent p0) {
    }
    @Deprecated public void onStart(android.content.Intent p0, int p1) {
    }
    public int onStartCommand(android.content.Intent p0, int p1, int p2) {
        onStart(p0, p2);
        return START_STICKY;
    }
    public void onTaskRemoved(android.content.Intent p0) {
    }
    public void onTimeout(int p0) {
    }
    public void onTimeout(int p0, int p1) {
    }
    public void onTrimMemory(int p0) {
    }
    public boolean onUnbind(android.content.Intent p0) {
        return false;
    }
    public final void startForeground(int p0, android.app.Notification p1) {
        startForeground(p0, p1, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MANIFEST);
    }
    public final void startForeground(int p0, android.app.Notification p1, int p2) {
        if (p1 == null) {
            throw new IllegalArgumentException("null notification");
        }
        if (mForegroundNotification != null && mForegroundId != p0) {
            NotificationManager.get(this).cancel(mForegroundId);
        }
        mForegroundId = p0;
        mForegroundNotification = p1;
        mForegroundServiceType = p2;
        p1.flags |= Notification.FLAG_FOREGROUND_SERVICE | Notification.FLAG_ONGOING_EVENT;
        NotificationManager.get(this).notify(p0, p1);
        droiduin.app.Services.foreground(this, true);
    }
    @Deprecated public final void stopForeground(boolean p0) {
        stopForeground(p0 ? STOP_FOREGROUND_REMOVE : STOP_FOREGROUND_LEGACY);
    }
    public final void stopForeground(int p0) {
        if (mForegroundNotification != null && (p0 & STOP_FOREGROUND_REMOVE) != 0) {
            NotificationManager.get(this).cancel(mForegroundId);
        }
        mForegroundId = 0;
        mForegroundNotification = null;
        mForegroundServiceType = 0;
        droiduin.app.Services.foreground(this, false);
    }
    public final void stopSelf() {
        stopSelf(-1);
    }
    public final void stopSelf(int p0) {
        stopSelfResult(p0);
    }
    public final boolean stopSelfResult(int p0) {
        return droiduin.app.Services.stopSelf(this, p0);
    }

    private android.app.Application mApplication;
    private int mForegroundId;
    private android.app.Notification mForegroundNotification;
    private int mForegroundServiceType;

    /** Gives a new service its base context and Application; before {@code onCreate}. */
    @droiduin.Internal
    public final void attach(android.content.Context base, android.app.Application application) {
        attachBaseContext(base);
        mApplication = application;
    }
}
