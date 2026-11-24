package android.print;

/**
 * Printing, as AOSP's manager answers without the print service (a device without
 * {@code FEATURE_PRINTING}, which Droiduin doesn't report): {@link #print} logs and returns
 * null without driving the adapter, there are no print jobs and no print service is enabled.
 * Apps (and androidx {@code PrintHelper}) keep working; the print just doesn't happen.
 */
public final class PrintManager {
    private static final String LOG_TAG = "PrintManager";
    private static final PrintManager INSTANCE = new PrintManager();

    PrintManager() {
    }

    /** The process's (stateless) instance behind {@code Context.PRINT_SERVICE}. */
    @droiduin.Internal
    public static PrintManager get() {
        return INSTANCE;
    }

    public java.util.List<android.print.PrintJob> getPrintJobs() {
        android.util.Log.w(LOG_TAG, "Feature android.software.print not available");
        return java.util.Collections.emptyList();
    }

    public boolean isPrintServiceEnabled(android.content.ComponentName service) {
        android.util.Log.w(LOG_TAG, "Feature android.software.print not available");
        return false;
    }

    public android.print.PrintJob print(String printJobName, PrintDocumentAdapter documentAdapter,
            PrintAttributes attributes) {
        android.util.Log.w(LOG_TAG, "Feature android.software.print not available");
        return null;
    }
}
