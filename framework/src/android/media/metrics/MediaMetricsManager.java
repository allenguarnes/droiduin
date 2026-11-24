package android.media.metrics;

/**
 * Media metrics sessions. Droiduin has no metrics service: sessions get random ids, as AOSP's
 * service makes them, and reported events are dropped.
 */
public final class MediaMetricsManager {
    public static final long INVALID_TIMESTAMP = -1L;
    private static final java.security.SecureRandom RANDOM = new java.security.SecureRandom();

    private static final MediaMetricsManager INSTANCE = new MediaMetricsManager();

    MediaMetricsManager() {
    }

    /** The process's metrics service. */
    @droiduin.Internal
    public static MediaMetricsManager get() {
        return INSTANCE;
    }

    /** A new session id: 12 random bytes, URL-safe Base64 without padding (AOSP's form). */
    static String newSessionId() {
        byte[] id = new byte[12];
        RANDOM.nextBytes(id);
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(id);
    }

    /** Drops a report: no metrics service. */
    void report(String sessionId, Object event) {
    }

    public android.media.metrics.BundleSession createBundleSession() {
        return new BundleSession(newSessionId(), this);
    }
    public android.media.metrics.EditingSession createEditingSession() {
        return new EditingSession(newSessionId(), this);
    }
    public android.media.metrics.PlaybackSession createPlaybackSession() {
        return new PlaybackSession(newSessionId(), this);
    }
    public android.media.metrics.RecordingSession createRecordingSession() {
        return new RecordingSession(newSessionId(), this);
    }
    public android.media.metrics.TranscodingSession createTranscodingSession() {
        return new TranscodingSession(newSessionId(), this);
    }
    public void releaseSessionId(String p0) {
    }
}
