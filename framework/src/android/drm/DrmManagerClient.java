package android.drm;

/**
 * The legacy DRM framework's client, as AOSP's answers with no DRM plug-in installed (Droiduin
 * has none): it checks its arguments as AOSP does, handles no content and no MIME type, finds no
 * engines, rights are invalid, there are no constraints, metadata or original MIME type, and
 * acquiring, saving, removing or converting fails with {@link #ERROR_UNKNOWN}. Listeners are kept
 * but never called.
 */
@Deprecated public class DrmManagerClient implements java.lang.AutoCloseable {
    @Deprecated public static final int ERROR_NONE = 0;
    @Deprecated public static final int ERROR_UNKNOWN = -2000;

    private OnInfoListener mOnInfoListener;
    private OnEventListener mOnEventListener;
    private OnErrorListener mOnErrorListener;

    @Deprecated public DrmManagerClient(android.content.Context context) {
    }

    private static boolean empty(String s) {
        return s == null || s.isEmpty();
    }

    private static boolean empty(android.net.Uri uri) {
        return uri == null || android.net.Uri.EMPTY == uri;
    }

    private static boolean validAction(int action) {
        return action >= DrmStore.Action.DEFAULT && action <= DrmStore.Action.DISPLAY;
    }

    private static void requireUri(android.net.Uri uri) {
        if (empty(uri)) {
            throw new IllegalArgumentException("Given uri is not valid");
        }
    }

    private static void requirePath(String path) {
        if (empty(path)) {
            throw new IllegalArgumentException("Given path should be non null");
        }
    }

    @Deprecated public DrmInfo acquireDrmInfo(DrmInfoRequest drmInfoRequest) {
        if (drmInfoRequest == null) {
            throw new IllegalArgumentException("Given drmInfoRequest is invalid/null");
        }
        return null;
    }

    @Deprecated public int acquireRights(DrmInfoRequest drmInfoRequest) {
        acquireDrmInfo(drmInfoRequest);
        return ERROR_UNKNOWN;
    }

    @Deprecated public boolean canHandle(String path, String mimeType) {
        if (empty(path) && empty(mimeType)) {
            throw new IllegalArgumentException("Path or the mimetype should be non null");
        }
        return false;
    }

    @Deprecated public boolean canHandle(android.net.Uri uri, String mimeType) {
        if (empty(uri) && empty(mimeType)) {
            throw new IllegalArgumentException("Uri or the mimetype should be non null");
        }
        return false;
    }

    @Deprecated public int checkRightsStatus(String path) {
        return checkRightsStatus(path, DrmStore.Action.DEFAULT);
    }

    @Deprecated public int checkRightsStatus(android.net.Uri uri) {
        requireUri(uri);
        return DrmStore.RightsStatus.RIGHTS_INVALID;
    }

    @Deprecated public int checkRightsStatus(String path, int action) {
        if (empty(path) || !validAction(action)) {
            throw new IllegalArgumentException("Given path or action is not valid");
        }
        return DrmStore.RightsStatus.RIGHTS_INVALID;
    }

    @Deprecated public int checkRightsStatus(android.net.Uri uri, int action) {
        requireUri(uri);
        if (!validAction(action)) {
            throw new IllegalArgumentException("Given path or action is not valid");
        }
        return DrmStore.RightsStatus.RIGHTS_INVALID;
    }

    @Deprecated public void close() {
        mOnEventListener = null;
        mOnInfoListener = null;
        mOnErrorListener = null;
    }

    @Deprecated public DrmConvertedStatus closeConvertSession(int convertId) {
        return null;
    }

    @Deprecated public DrmConvertedStatus convertData(int convertId, byte[] inputData) {
        if (inputData == null || inputData.length == 0) {
            throw new IllegalArgumentException("Given inputData should be non null");
        }
        return null;
    }

    @Deprecated public String[] getAvailableDrmEngines() {
        return new String[0];
    }

    @Deprecated public java.util.Collection<DrmSupportInfo> getAvailableDrmSupportInfo() {
        return java.util.Collections.emptyList();
    }

    @Deprecated public android.content.ContentValues getConstraints(String path, int action) {
        if (empty(path) || !validAction(action)) {
            throw new IllegalArgumentException("Given usage or path is invalid/null");
        }
        return null;
    }

    @Deprecated public android.content.ContentValues getConstraints(android.net.Uri uri,
            int action) {
        if (empty(uri)) {
            throw new IllegalArgumentException("Uri should be non null");
        }
        if (!validAction(action)) {
            throw new IllegalArgumentException("Given usage or path is invalid/null");
        }
        return null;
    }

    @Deprecated public int getDrmObjectType(String path, String mimeType) {
        if (empty(path) && empty(mimeType)) {
            throw new IllegalArgumentException("Path or the mimetype should be non null");
        }
        return DrmStore.DrmObjectType.UNKNOWN;
    }

    @Deprecated public int getDrmObjectType(android.net.Uri uri, String mimeType) {
        if (empty(uri) && empty(mimeType)) {
            throw new IllegalArgumentException("Uri or the mimetype should be non null");
        }
        return DrmStore.DrmObjectType.UNKNOWN;
    }

    @Deprecated public android.content.ContentValues getMetadata(String path) {
        if (empty(path)) {
            throw new IllegalArgumentException("Given path is invalid/null");
        }
        return null;
    }

    @Deprecated public android.content.ContentValues getMetadata(android.net.Uri uri) {
        if (empty(uri)) {
            throw new IllegalArgumentException("Uri should be non null");
        }
        return null;
    }

    /** Empty, as AOSP's DRM manager answers when no plug-in handles the path. */
    @Deprecated public String getOriginalMimeType(String path) {
        requirePath(path);
        return "";
    }

    @Deprecated public String getOriginalMimeType(android.net.Uri uri) {
        requireUri(uri);
        return "";
    }

    /** -1: no plug-in converts {@code mimeType}. */
    @Deprecated public int openConvertSession(String mimeType) {
        if (empty(mimeType)) {
            throw new IllegalArgumentException("Path or the mimeType should be non null");
        }
        return -1;
    }

    @Deprecated public int processDrmInfo(DrmInfo drmInfo) {
        if (drmInfo == null) {
            throw new IllegalArgumentException("Given drmInfo is invalid/null");
        }
        return ERROR_UNKNOWN;
    }

    @Deprecated public void release() {
        close();
    }

    @Deprecated public int removeAllRights() {
        return ERROR_UNKNOWN;
    }

    @Deprecated public int removeRights(String path) {
        requirePath(path);
        return ERROR_UNKNOWN;
    }

    @Deprecated public int removeRights(android.net.Uri uri) {
        requireUri(uri);
        return ERROR_UNKNOWN;
    }

    @Deprecated public int saveRights(DrmRights drmRights, String rightsPath, String contentPath)
            throws java.io.IOException {
        if (drmRights == null) {
            throw new IllegalArgumentException("Given drmRights or contentPath is not valid");
        }
        return ERROR_UNKNOWN;
    }

    @Deprecated public synchronized void setOnErrorListener(OnErrorListener errorListener) {
        mOnErrorListener = errorListener;
    }

    @Deprecated public synchronized void setOnEventListener(OnEventListener eventListener) {
        mOnEventListener = eventListener;
    }

    @Deprecated public synchronized void setOnInfoListener(OnInfoListener infoListener) {
        mOnInfoListener = infoListener;
    }

    @Deprecated public static interface OnErrorListener {
        @Deprecated public void onError(DrmManagerClient client, DrmErrorEvent event);
    }

    @Deprecated public static interface OnEventListener {
        @Deprecated public void onEvent(DrmManagerClient client, DrmEvent event);
    }

    @Deprecated public static interface OnInfoListener {
        @Deprecated public void onInfo(DrmManagerClient client, DrmInfoEvent event);
    }
}
