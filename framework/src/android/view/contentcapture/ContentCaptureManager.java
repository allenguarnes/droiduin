package android.view.contentcapture;

/**
 * Content capture. Droiduin has no capture service, so {@code
 * Context.CONTENT_CAPTURE_MANAGER_SERVICE} is null, as AOSP gives when the service is off. A
 * manager answers as a disabled one does: capture is off, no service, no conditions, and data
 * sharing fails.
 */
public final class ContentCaptureManager {
    public static final int DATA_SHARE_ERROR_CONCURRENT_REQUEST = 2;
    public static final int DATA_SHARE_ERROR_TIMEOUT_INTERRUPTED = 3;
    public static final int DATA_SHARE_ERROR_UNKNOWN = 1;

    ContentCaptureManager() {
    }

    public java.util.Set<ContentCaptureCondition> getContentCaptureConditions() {
        return null;
    }

    public android.content.ComponentName getServiceComponentName() {
        return null;
    }

    public boolean isContentCaptureEnabled() {
        return false;
    }

    public void removeData(DataRemovalRequest request) {
        java.util.Objects.requireNonNull(request);
    }

    /** Ignored: capture stays off whatever the app asks. */
    public void setContentCaptureEnabled(boolean enabled) {
    }

    public void shareData(DataShareRequest request, java.util.concurrent.Executor executor,
            DataShareWriteAdapter dataShareWriteAdapter) {
        java.util.Objects.requireNonNull(request);
        java.util.Objects.requireNonNull(executor);
        java.util.Objects.requireNonNull(dataShareWriteAdapter);
        executor.execute(() -> dataShareWriteAdapter.onError(DATA_SHARE_ERROR_UNKNOWN));
    }
}
