package android.os;

/** Systrace markers. Droiduin has no trace buffer: tracing is never enabled, markers do nothing. */
public final class Trace {
    Trace() {
    }
    public static void beginAsyncSection(String p0, int p1) {
    }
    public static void beginSection(String p0) {
    }
    public static void endAsyncSection(String p0, int p1) {
    }
    public static void endSection() {
    }
    public static boolean isEnabled() {
        return false;
    }
    public static void setCounter(String p0, long p1) {
    }
}
