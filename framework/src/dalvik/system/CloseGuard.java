package dalvik.system;

/**
 * libcore's hidden leak detector for resources that need an explicit close, for libraries
 * built against it (apps' bundled Conscrypt). Disabled, as on a user build of Android, so
 * {@link #open} records nothing and {@link #warnIfOpen} reports nothing unless an app
 * enables it; then an unclosed resource goes to the {@link Reporter}, by default a log
 * warning with the stack of its {@code open}.
 */
public final class CloseGuard {
    /** Receives the resources {@link #warnIfOpen} finds open. */
    public interface Reporter {
        void report(String message, Throwable allocationSite);

        default void report(String message) {
            report(message, null);
        }
    }

    private static volatile boolean sEnabled;
    private static volatile Reporter sReporter = (message, site) ->
            android.util.Log.w("CloseGuard", message, site);

    private Throwable mSite;

    private CloseGuard() {}

    public static CloseGuard get() {
        return new CloseGuard();
    }

    public static void setEnabled(boolean enabled) {
        sEnabled = enabled;
    }

    public static boolean isEnabled() {
        return sEnabled;
    }

    public static void setReporter(Reporter reporter) {
        if (reporter == null) {
            throw new NullPointerException("reporter == null");
        }
        sReporter = reporter;
    }

    public static Reporter getReporter() {
        return sReporter;
    }

    /** Marks the resource open; {@code closer} names the method that releases it. */
    public void open(String closer) {
        openWithCallSite(closer, null);
    }

    public void openWithCallSite(String closer, String callSite) {
        if (closer == null) {
            throw new NullPointerException("closer == null");
        }
        if (sEnabled) {
            mSite = new Throwable("Explicit termination method '" + closer + "' not called"
                    + (callSite != null ? " (" + callSite + ")" : ""));
        }
    }

    public void close() {
        mSite = null;
    }

    /** Reports the resource when it is still open (called from its finalizer or cleaner). */
    public void warnIfOpen() {
        Throwable site = mSite;
        if (site != null) {
            sReporter.report("A resource was acquired at attached stack trace but never "
                    + "released. See java.io.Closeable for information on avoiding resource "
                    + "leaks.", site);
        }
    }
}
