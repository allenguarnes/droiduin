package android.util;

/**
 * Logging to statsd. Droiduin has no statsd: the app breadcrumb and push-state calls report
 * that nothing was sent, and {@link #write} (system API, used by app-packaged libraries such
 * as Cronet's metrics) drops the event.
 */
public final class StatsLog {
    StatsLog() {
    }

    public static boolean logBinaryPushStateChanged(String trainName, long trainVersionCode,
            int options, int state, long[] experimentIds) {
        return false;
    }

    public static boolean logEvent(int label) {
        return false;
    }

    public static boolean logStart(int label) {
        return false;
    }

    public static boolean logStop(int label) {
        return false;
    }

    /** {@code @SystemApi}: writes {@code event} to statsd; here it is released unsent. */
    @droiduin.Internal
    public static void write(StatsEvent event) {
        event.release();
    }
}
