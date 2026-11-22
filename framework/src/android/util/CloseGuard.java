package android.util;

/**
 * Finds resources that were opened and never closed: {@link #open} remembers where, and
 * {@link #warnIfOpen} (from a finalizer or cleaner) logs that stack if {@link #close} never
 * ran. Always enabled, unlike AOSP's (StrictMode-controlled) reporter.
 */
public final class CloseGuard {
    private Throwable mOpened;

    public CloseGuard() {
    }
    public void close() {
        mOpened = null;
    }
    public void open(String p0) {
        java.util.Objects.requireNonNull(p0, "closeMethodName");
        mOpened = new Throwable("Explicit termination method '" + p0 + "' not called");
    }
    public void warnIfOpen() {
        Throwable opened = mOpened;
        if (opened != null) {
            Log.w("System", "A resource was acquired at attached stack trace but never released."
                    + " See java.io.Closeable for information on avoiding resource leaks.",
                    opened);
        }
    }
}
