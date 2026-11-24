package android.media;

/**
 * Droiduin ships no DRM plugins, as a device without Widevine or ClearKey: no scheme is
 * supported and the constructor throws UnsupportedSchemeException, so no instance exists and
 * instance members are unreachable.
 */
public final class MediaDrm implements java.lang.AutoCloseable {
    private static final String NO_DRM = "no DRM schemes: no MediaDrm instance exists";
    @Deprecated public static final int EVENT_KEY_EXPIRED = 3;
    public static final int EVENT_KEY_REQUIRED = 2;
    @Deprecated public static final int EVENT_PROVISION_REQUIRED = 1;
    public static final int EVENT_SESSION_RECLAIMED = 5;
    public static final int EVENT_VENDOR_DEFINED = 4;
    public static final int HDCP_LEVEL_UNKNOWN = 0;
    public static final int HDCP_NONE = 1;
    public static final int HDCP_NO_DIGITAL_OUTPUT = 2147483647;
    public static final int HDCP_V1 = 2;
    public static final int HDCP_V2 = 3;
    public static final int HDCP_V2_1 = 4;
    public static final int HDCP_V2_2 = 5;
    public static final int HDCP_V2_3 = 6;
    public static final int KEY_TYPE_OFFLINE = 2;
    public static final int KEY_TYPE_RELEASE = 3;
    public static final int KEY_TYPE_STREAMING = 1;
    public static final int OFFLINE_LICENSE_STATE_RELEASED = 2;
    public static final int OFFLINE_LICENSE_STATE_UNKNOWN = 0;
    public static final int OFFLINE_LICENSE_STATE_USABLE = 1;
    public static final String PROPERTY_ALGORITHMS = "algorithms";
    public static final String PROPERTY_DESCRIPTION = "description";
    public static final String PROPERTY_DEVICE_UNIQUE_ID = "deviceUniqueId";
    public static final String PROPERTY_VENDOR = "vendor";
    public static final String PROPERTY_VERSION = "version";
    public static final int SECURITY_LEVEL_HW_SECURE_ALL = 5;
    public static final int SECURITY_LEVEL_HW_SECURE_CRYPTO = 3;
    public static final int SECURITY_LEVEL_HW_SECURE_DECODE = 4;
    public static final int SECURITY_LEVEL_SW_SECURE_CRYPTO = 1;
    public static final int SECURITY_LEVEL_SW_SECURE_DECODE = 2;
    public static final int SECURITY_LEVEL_UNKNOWN = 0;
    public MediaDrm(java.util.UUID p0) throws android.media.UnsupportedSchemeException {
        if (p0 == null) {
            throw new IllegalArgumentException("uuid must not be null");
        }
        throw new UnsupportedSchemeException("Failed to instantiate drm object.");
    }
    public void clearOnEventListener() {
        throw new IllegalStateException(NO_DRM);
    }
    public void clearOnExpirationUpdateListener() {
        throw new IllegalStateException(NO_DRM);
    }
    public void clearOnKeyStatusChangeListener() {
        throw new IllegalStateException(NO_DRM);
    }
    public void clearOnSessionLostStateListener() {
        throw new IllegalStateException(NO_DRM);
    }
    public void close() {
    }
    public void closeSession(byte[] p0) {
        throw new IllegalStateException(NO_DRM);
    }
    public int getConnectedHdcpLevel() {
        throw new IllegalStateException(NO_DRM);
    }
    public android.media.MediaDrm.CryptoSession getCryptoSession(byte[] p0, String p1, String p2) {
        throw new IllegalStateException(NO_DRM);
    }
    public android.media.MediaDrm.KeyRequest getKeyRequest(byte[] p0, byte[] p1, String p2, int p3, java.util.HashMap<java.lang.String, java.lang.String> p4) throws android.media.NotProvisionedException {
        throw new IllegalStateException(NO_DRM);
    }
    public java.util.List<android.media.MediaDrm.LogMessage> getLogMessages() {
        throw new IllegalStateException(NO_DRM);
    }
    public int getMaxHdcpLevel() {
        throw new IllegalStateException(NO_DRM);
    }
    public static int getMaxSecurityLevel() {
        return 6; // AOSP returns its hidden SECURITY_LEVEL_MAX
    }
    public int getMaxSessionCount() {
        throw new IllegalStateException(NO_DRM);
    }
    public android.os.PersistableBundle getMetrics() {
        throw new IllegalStateException(NO_DRM);
    }
    public java.util.List<byte[]> getOfflineLicenseKeySetIds() {
        throw new IllegalStateException(NO_DRM);
    }
    public int getOfflineLicenseState(byte[] p0) {
        throw new IllegalStateException(NO_DRM);
    }
    public int getOpenSessionCount() {
        throw new IllegalStateException(NO_DRM);
    }
    public android.media.MediaDrm.PlaybackComponent getPlaybackComponent(byte[] p0) {
        throw new IllegalStateException(NO_DRM);
    }
    public byte[] getPropertyByteArray(String p0) {
        throw new IllegalStateException(NO_DRM);
    }
    public String getPropertyString(String p0) {
        throw new IllegalStateException(NO_DRM);
    }
    public android.media.MediaDrm.ProvisionRequest getProvisionRequest() {
        throw new IllegalStateException(NO_DRM);
    }
    @Deprecated public byte[] getSecureStop(byte[] p0) {
        throw new IllegalStateException(NO_DRM);
    }
    @Deprecated public java.util.List<byte[]> getSecureStopIds() {
        throw new IllegalStateException(NO_DRM);
    }
    @Deprecated public java.util.List<byte[]> getSecureStops() {
        throw new IllegalStateException(NO_DRM);
    }
    public int getSecurityLevel(byte[] p0) {
        throw new IllegalStateException(NO_DRM);
    }
    public static java.util.List<java.util.UUID> getSupportedCryptoSchemes() {
        return new java.util.ArrayList<>();
    }
    public static boolean isCryptoSchemeSupported(java.util.UUID p0) {
        return false;
    }
    public static boolean isCryptoSchemeSupported(java.util.UUID p0, String p1) {
        return false;
    }
    public static boolean isCryptoSchemeSupported(java.util.UUID p0, String p1, int p2) {
        return false;
    }
    public byte[] openSession() throws android.media.NotProvisionedException, android.media.ResourceBusyException {
        throw new IllegalStateException(NO_DRM);
    }
    public byte[] openSession(int p0) throws android.media.NotProvisionedException, android.media.ResourceBusyException {
        throw new IllegalStateException(NO_DRM);
    }
    public byte[] provideKeyResponse(byte[] p0, byte[] p1) throws android.media.DeniedByServerException, android.media.NotProvisionedException {
        throw new IllegalStateException(NO_DRM);
    }
    public void provideProvisionResponse(byte[] p0) throws android.media.DeniedByServerException {
        throw new IllegalStateException(NO_DRM);
    }
    public java.util.HashMap<java.lang.String, java.lang.String> queryKeyStatus(byte[] p0) {
        throw new IllegalStateException(NO_DRM);
    }
    @Deprecated public void release() {
    }
    @Deprecated public void releaseAllSecureStops() {
        throw new IllegalStateException(NO_DRM);
    }
    @Deprecated public void releaseSecureStops(byte[] p0) {
        throw new IllegalStateException(NO_DRM);
    }
    @Deprecated public void removeAllSecureStops() {
        throw new IllegalStateException(NO_DRM);
    }
    public void removeKeys(byte[] p0) {
        throw new IllegalStateException(NO_DRM);
    }
    public void removeOfflineLicense(byte[] p0) {
        throw new IllegalStateException(NO_DRM);
    }
    @Deprecated public void removeSecureStop(byte[] p0) {
        throw new IllegalStateException(NO_DRM);
    }
    public boolean requiresSecureDecoder(String p0) {
        throw new IllegalStateException(NO_DRM);
    }
    public boolean requiresSecureDecoder(String p0, int p1) {
        throw new IllegalStateException(NO_DRM);
    }
    public void restoreKeys(byte[] p0, byte[] p1) {
        throw new IllegalStateException(NO_DRM);
    }
    public void setOnEventListener(android.media.MediaDrm.OnEventListener p0) {
        throw new IllegalStateException(NO_DRM);
    }
    public void setOnEventListener(android.media.MediaDrm.OnEventListener p0, android.os.Handler p1) {
        throw new IllegalStateException(NO_DRM);
    }
    public void setOnEventListener(java.util.concurrent.Executor p0, android.media.MediaDrm.OnEventListener p1) {
        throw new IllegalStateException(NO_DRM);
    }
    public void setOnExpirationUpdateListener(android.media.MediaDrm.OnExpirationUpdateListener p0, android.os.Handler p1) {
        throw new IllegalStateException(NO_DRM);
    }
    public void setOnExpirationUpdateListener(java.util.concurrent.Executor p0, android.media.MediaDrm.OnExpirationUpdateListener p1) {
        throw new IllegalStateException(NO_DRM);
    }
    public void setOnKeyStatusChangeListener(android.media.MediaDrm.OnKeyStatusChangeListener p0, android.os.Handler p1) {
        throw new IllegalStateException(NO_DRM);
    }
    public void setOnKeyStatusChangeListener(java.util.concurrent.Executor p0, android.media.MediaDrm.OnKeyStatusChangeListener p1) {
        throw new IllegalStateException(NO_DRM);
    }
    public void setOnSessionLostStateListener(android.media.MediaDrm.OnSessionLostStateListener p0, android.os.Handler p1) {
        throw new IllegalStateException(NO_DRM);
    }
    public void setOnSessionLostStateListener(java.util.concurrent.Executor p0, android.media.MediaDrm.OnSessionLostStateListener p1) {
        throw new IllegalStateException(NO_DRM);
    }
    public void setPropertyByteArray(String p0, byte[] p1) {
        throw new IllegalStateException(NO_DRM);
    }
    public void setPropertyString(String p0, String p1) {
        throw new IllegalStateException(NO_DRM);
    }
    public final class CryptoSession {
        CryptoSession() {
        }
        public byte[] decrypt(byte[] p0, byte[] p1, byte[] p2) {
            throw new IllegalStateException(NO_DRM);
        }
        public byte[] encrypt(byte[] p0, byte[] p1, byte[] p2) {
            throw new IllegalStateException(NO_DRM);
        }
        public byte[] sign(byte[] p0, byte[] p1) {
            throw new IllegalStateException(NO_DRM);
        }
        public boolean verify(byte[] p0, byte[] p1, byte[] p2) {
            throw new IllegalStateException(NO_DRM);
        }
    }
    public static final class ErrorCodes {
        public static final int ERROR_CERTIFICATE_MALFORMED = 10;
        public static final int ERROR_CERTIFICATE_MISSING = 11;
        public static final int ERROR_CRYPTO_LIBRARY = 12;
        public static final int ERROR_FRAME_TOO_LARGE = 8;
        public static final int ERROR_GENERIC_OEM = 13;
        public static final int ERROR_GENERIC_PLUGIN = 14;
        public static final int ERROR_INIT_DATA = 15;
        public static final int ERROR_INSUFFICIENT_OUTPUT_PROTECTION = 4;
        public static final int ERROR_INSUFFICIENT_SECURITY = 7;
        public static final int ERROR_KEY_EXPIRED = 2;
        public static final int ERROR_KEY_NOT_LOADED = 16;
        public static final int ERROR_LICENSE_PARSE = 17;
        public static final int ERROR_LICENSE_POLICY = 18;
        public static final int ERROR_LICENSE_RELEASE = 19;
        public static final int ERROR_LICENSE_REQUEST_REJECTED = 20;
        public static final int ERROR_LICENSE_RESTORE = 21;
        public static final int ERROR_LICENSE_STATE = 22;
        public static final int ERROR_LOST_STATE = 9;
        public static final int ERROR_MEDIA_FRAMEWORK = 23;
        public static final int ERROR_NO_KEY = 1;
        public static final int ERROR_PROVISIONING_CERTIFICATE = 24;
        public static final int ERROR_PROVISIONING_CONFIG = 25;
        public static final int ERROR_PROVISIONING_PARSE = 26;
        public static final int ERROR_PROVISIONING_REQUEST_REJECTED = 27;
        public static final int ERROR_PROVISIONING_RETRY = 28;
        public static final int ERROR_RESOURCE_BUSY = 3;
        public static final int ERROR_RESOURCE_CONTENTION = 29;
        public static final int ERROR_SECURE_STOP_RELEASE = 30;
        public static final int ERROR_SESSION_NOT_OPENED = 5;
        public static final int ERROR_STORAGE_READ = 31;
        public static final int ERROR_STORAGE_WRITE = 32;
        public static final int ERROR_UNKNOWN = 0;
        public static final int ERROR_UNSUPPORTED_OPERATION = 6;
        public static final int ERROR_ZERO_SUBSAMPLES = 33;
        ErrorCodes() {
        }
    }
    public static final class KeyRequest {
        public static final int REQUEST_TYPE_INITIAL = 0;
        public static final int REQUEST_TYPE_NONE = 3;
        public static final int REQUEST_TYPE_RELEASE = 2;
        public static final int REQUEST_TYPE_RENEWAL = 1;
        public static final int REQUEST_TYPE_UPDATE = 4;
        KeyRequest() {
        }
        public byte[] getData() {
            throw new IllegalStateException(NO_DRM);
        }
        public String getDefaultUrl() {
            throw new IllegalStateException(NO_DRM);
        }
        public int getRequestType() {
            throw new IllegalStateException(NO_DRM);
        }
    }
    public static final class KeyStatus {
        public static final int STATUS_EXPIRED = 1;
        public static final int STATUS_INTERNAL_ERROR = 4;
        public static final int STATUS_OUTPUT_NOT_ALLOWED = 2;
        public static final int STATUS_PENDING = 3;
        public static final int STATUS_USABLE = 0;
        public static final int STATUS_USABLE_IN_FUTURE = 5;
        KeyStatus() {
        }
        public byte[] getKeyId() {
            throw new IllegalStateException(NO_DRM);
        }
        public int getStatusCode() {
            throw new IllegalStateException(NO_DRM);
        }
    }
    public static final class LogMessage {
        LogMessage() {
        }
        public String getMessage() {
            throw new IllegalStateException(NO_DRM);
        }
        public int getPriority() {
            throw new IllegalStateException(NO_DRM);
        }
        public long getTimestampMillis() {
            throw new IllegalStateException(NO_DRM);
        }
    }
    public static final class MediaDrmStateException extends java.lang.IllegalStateException implements android.media.MediaDrmThrowable {
        private final int mErrorCode;
        private final String mDiagnosticInfo;

        MediaDrmStateException(int errorCode, String diagnosticInfo) {
            super(diagnosticInfo);
            mErrorCode = errorCode;
            mDiagnosticInfo = diagnosticInfo;
        }
        public String getDiagnosticInfo() {
            return mDiagnosticInfo;
        }
        public int getErrorCode() {
            return mErrorCode;
        }
        public int getErrorContext() {
            return 0;
        }
        public int getOemError() {
            return 0;
        }
        public int getVendorError() {
            return 0;
        }
        public boolean isTransient() {
            return false;
        }
    }
    public static final class MetricsConstants {
        public static final String CLOSE_SESSION_ERROR_COUNT = "drm.mediadrm.close_session.error.count";
        public static final String CLOSE_SESSION_ERROR_LIST = "drm.mediadrm.close_session.error.list";
        public static final String CLOSE_SESSION_OK_COUNT = "drm.mediadrm.close_session.ok.count";
        public static final String EVENT_KEY_EXPIRED_COUNT = "drm.mediadrm.event.KEY_EXPIRED.count";
        public static final String EVENT_KEY_NEEDED_COUNT = "drm.mediadrm.event.KEY_NEEDED.count";
        public static final String EVENT_PROVISION_REQUIRED_COUNT = "drm.mediadrm.event.PROVISION_REQUIRED.count";
        public static final String EVENT_SESSION_RECLAIMED_COUNT = "drm.mediadrm.event.SESSION_RECLAIMED.count";
        public static final String EVENT_VENDOR_DEFINED_COUNT = "drm.mediadrm.event.VENDOR_DEFINED.count";
        public static final String GET_DEVICE_UNIQUE_ID_ERROR_COUNT = "drm.mediadrm.get_device_unique_id.error.count";
        public static final String GET_DEVICE_UNIQUE_ID_ERROR_LIST = "drm.mediadrm.get_device_unique_id.error.list";
        public static final String GET_DEVICE_UNIQUE_ID_OK_COUNT = "drm.mediadrm.get_device_unique_id.ok.count";
        public static final String GET_KEY_REQUEST_ERROR_COUNT = "drm.mediadrm.get_key_request.error.count";
        public static final String GET_KEY_REQUEST_ERROR_LIST = "drm.mediadrm.get_key_request.error.list";
        public static final String GET_KEY_REQUEST_OK_COUNT = "drm.mediadrm.get_key_request.ok.count";
        public static final String GET_KEY_REQUEST_OK_TIME_MICROS = "drm.mediadrm.get_key_request.ok.average_time_micros";
        public static final String GET_PROVISION_REQUEST_ERROR_COUNT = "drm.mediadrm.get_provision_request.error.count";
        public static final String GET_PROVISION_REQUEST_ERROR_LIST = "drm.mediadrm.get_provision_request.error.list";
        public static final String GET_PROVISION_REQUEST_OK_COUNT = "drm.mediadrm.get_provision_request.ok.count";
        public static final String KEY_STATUS_EXPIRED_COUNT = "drm.mediadrm.key_status.EXPIRED.count";
        public static final String KEY_STATUS_INTERNAL_ERROR_COUNT = "drm.mediadrm.key_status.INTERNAL_ERROR.count";
        public static final String KEY_STATUS_OUTPUT_NOT_ALLOWED_COUNT = "drm.mediadrm.key_status_change.OUTPUT_NOT_ALLOWED.count";
        public static final String KEY_STATUS_PENDING_COUNT = "drm.mediadrm.key_status_change.PENDING.count";
        public static final String KEY_STATUS_USABLE_COUNT = "drm.mediadrm.key_status_change.USABLE.count";
        public static final String OPEN_SESSION_ERROR_COUNT = "drm.mediadrm.open_session.error.count";
        public static final String OPEN_SESSION_ERROR_LIST = "drm.mediadrm.open_session.error.list";
        public static final String OPEN_SESSION_OK_COUNT = "drm.mediadrm.open_session.ok.count";
        public static final String PROVIDE_KEY_RESPONSE_ERROR_COUNT = "drm.mediadrm.provide_key_response.error.count";
        public static final String PROVIDE_KEY_RESPONSE_ERROR_LIST = "drm.mediadrm.provide_key_response.error.list";
        public static final String PROVIDE_KEY_RESPONSE_OK_COUNT = "drm.mediadrm.provide_key_response.ok.count";
        public static final String PROVIDE_KEY_RESPONSE_OK_TIME_MICROS = "drm.mediadrm.provide_key_response.ok.average_time_micros";
        public static final String PROVIDE_PROVISION_RESPONSE_ERROR_COUNT = "drm.mediadrm.provide_provision_response.error.count";
        public static final String PROVIDE_PROVISION_RESPONSE_ERROR_LIST = "drm.mediadrm.provide_provision_response.error.list";
        public static final String PROVIDE_PROVISION_RESPONSE_OK_COUNT = "drm.mediadrm.provide_provision_response.ok.count";
        public static final String SESSION_END_TIMES_MS = "drm.mediadrm.session_end_times_ms";
        public static final String SESSION_START_TIMES_MS = "drm.mediadrm.session_start_times_ms";
        MetricsConstants() {
        }
    }
    public static interface OnEventListener {
        public void onEvent(android.media.MediaDrm p0, byte[] p1, int p2, int p3, byte[] p4);
    }
    public static interface OnExpirationUpdateListener {
        public void onExpirationUpdate(android.media.MediaDrm p0, byte[] p1, long p2);
    }
    public static interface OnKeyStatusChangeListener {
        public void onKeyStatusChange(android.media.MediaDrm p0, byte[] p1, java.util.List<android.media.MediaDrm.KeyStatus> p2, boolean p3);
    }
    public static interface OnSessionLostStateListener {
        public void onSessionLostState(android.media.MediaDrm p0, byte[] p1);
    }
    public final class PlaybackComponent {
        PlaybackComponent() {
        }
        public android.media.metrics.LogSessionId getLogSessionId() {
            throw new IllegalStateException(NO_DRM);
        }
        public void setLogSessionId(android.media.metrics.LogSessionId p0) {
            throw new IllegalStateException(NO_DRM);
        }
    }
    public static final class ProvisionRequest {
        ProvisionRequest() {
        }
        public byte[] getData() {
            throw new IllegalStateException(NO_DRM);
        }
        public String getDefaultUrl() {
            throw new IllegalStateException(NO_DRM);
        }
    }
    public static final class SessionException extends java.lang.RuntimeException implements android.media.MediaDrmThrowable {
        @Deprecated public static final int ERROR_RESOURCE_CONTENTION = 1;
        @Deprecated public static final int ERROR_UNKNOWN = 0;
        private final int mErrorCode;

        public SessionException(int p0, String p1) {
            super(p1);
            mErrorCode = p0;
        }
        @Deprecated public int getErrorCode() {
            return mErrorCode;
        }
        public int getErrorContext() {
            return 0;
        }
        public int getOemError() {
            return 0;
        }
        public int getVendorError() {
            return 0;
        }
        public boolean isTransient() {
            return mErrorCode == ERROR_RESOURCE_CONTENTION;
        }
    }
}
