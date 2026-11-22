package android.media;

/**
 * The media scanner client. There is no media scanner service: the media provider is empty
 * (see {@code droiduin.app.SystemProviders}), so a scan indexes nothing and completes at once
 * with a null URI, which AOSP reports for a file it could not scan. Callbacks run off the
 * calling thread, on a background thread, as AOSP's binder callbacks do.
 */
public class MediaScannerConnection implements android.content.ServiceConnection {
    private final MediaScannerConnectionClient mClient;
    private boolean mConnected;

    public MediaScannerConnection(android.content.Context context, MediaScannerConnectionClient client) {
        mClient = client;
    }

    /** Connects at once; the client hears {@code onMediaScannerConnected} on another thread. */
    public void connect() {
        synchronized (this) {
            if (mConnected) {
                return;
            }
            mConnected = true;
        }
        if (mClient != null) {
            callback(mClient::onMediaScannerConnected);
        }
    }

    public void disconnect() {
        synchronized (this) {
            mConnected = false;
        }
    }

    public synchronized boolean isConnected() {
        return mConnected;
    }

    public void onServiceConnected(android.content.ComponentName p0, android.os.IBinder p1) {
        // No service binds this connection.
    }

    public void onServiceDisconnected(android.content.ComponentName p0) {
        // No service binds this connection.
    }

    public void scanFile(String path, String mimeType) {
        synchronized (this) {
            if (!mConnected) {
                throw new IllegalStateException("not connected to MediaScannerService");
            }
        }
        if (mClient != null) {
            callback(() -> mClient.onScanCompleted(path, null));
        }
    }

    public static void scanFile(android.content.Context context, String[] paths, String[] mimeTypes,
            OnScanCompletedListener callback) {
        if (callback == null || paths == null) {
            return;
        }
        final String[] copy = paths.clone();
        callback(() -> {
            for (String path : copy) {
                callback.onScanCompleted(path, null);
            }
        });
    }

    private static void callback(Runnable r) {
        Thread t = new Thread(r, "MediaScannerConnection");
        t.setDaemon(true);
        t.start();
    }

    public static interface MediaScannerConnectionClient extends android.media.MediaScannerConnection.OnScanCompletedListener {
        public void onMediaScannerConnected();
    }

    public static interface OnScanCompletedListener {
        public void onScanCompleted(String p0, android.net.Uri p1);
    }
}
