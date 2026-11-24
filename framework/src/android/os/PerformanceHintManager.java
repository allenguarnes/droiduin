package android.os;

/**
 * A device without performance hint support: {@link #createHintSession} returns null and the
 * preferred update rate is -1, AOSP's answers when the HAL is absent. Sessions are never made.
 */
public final class PerformanceHintManager {
    private static final PerformanceHintManager INSTANCE = new PerformanceHintManager();

    PerformanceHintManager() {
    }

    /** The process-wide instance behind {@code PERFORMANCE_HINT_SERVICE}. */
    @droiduin.Internal
    public static PerformanceHintManager get() {
        return INSTANCE;
    }
    public android.os.PerformanceHintManager.Session createHintSession(int[] tids,
            long initialTargetWorkDurationNanos) {
        java.util.Objects.requireNonNull(tids, "tids cannot be null");
        if (tids.length == 0) {
            throw new IllegalArgumentException("thread id list can't be empty.");
        }
        if (initialTargetWorkDurationNanos <= 0) {
            throw new IllegalArgumentException("the hint target duration should be positive.");
        }
        return null;
    }

    public long getPreferredUpdateRateNanos() {
        return -1;
    }
    public static class Session implements java.io.Closeable {
        Session() {
        }
        public void close() {
            throw new droiduin.NotImplemented("android.os.PerformanceHintManager.Session#close()");
        }
        public void reportActualWorkDuration(long p0) {
            throw new droiduin.NotImplemented("android.os.PerformanceHintManager.Session#reportActualWorkDuration(long)");
        }
        public void reportActualWorkDuration(android.os.WorkDuration p0) {
            throw new droiduin.NotImplemented("android.os.PerformanceHintManager.Session#reportActualWorkDuration(android.os.WorkDuration)");
        }
        public void setPreferPowerEfficiency(boolean p0) {
            throw new droiduin.NotImplemented("android.os.PerformanceHintManager.Session#setPreferPowerEfficiency(boolean)");
        }
        public void setThreads(int[] p0) {
            throw new droiduin.NotImplemented("android.os.PerformanceHintManager.Session#setThreads(int[])");
        }
        public void updateTargetWorkDuration(long p0) {
            throw new droiduin.NotImplemented("android.os.PerformanceHintManager.Session#updateTargetWorkDuration(long)");
        }
    }
}
