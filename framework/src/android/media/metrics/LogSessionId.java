package android.media.metrics;

/** A metrics session id. No metrics service exists, so only {@link #LOG_SESSION_ID_NONE} is used. */
public final class LogSessionId {
    public static final android.media.metrics.LogSessionId LOG_SESSION_ID_NONE = new LogSessionId("");
    private final String mSessionId;

    LogSessionId() {
        this("");
    }
    LogSessionId(String id) {
        mSessionId = id;
    }
    public String getStringId() {
        return mSessionId;
    }
    @Override
    public boolean equals(Object o) {
        return o instanceof LogSessionId other && other.mSessionId.equals(mSessionId);
    }
    @Override
    public int hashCode() {
        return mSessionId.hashCode();
    }
    @Override
    public String toString() {
        return mSessionId;
    }
}
