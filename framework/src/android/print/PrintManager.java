package android.print;

/**
 * Printing through the desktop's print dialog ({@link PrintSpooler}). Without a desktop that
 * prints (its portal has no Print interface), AOSP's answers for a device without
 * {@code FEATURE_PRINTING}: {@link #print} logs and returns null without driving the adapter,
 * and there are no print jobs. No Android print service is ever enabled: the desktop's
 * printers stand in for them.
 */
public final class PrintManager {
    private static final String LOG_TAG = "PrintManager";
    private static final PrintManager INSTANCE = new PrintManager();

    /** This run's print jobs, oldest first. */
    private final java.util.ArrayList<PrintSpooler> mJobs = new java.util.ArrayList<>();

    PrintManager() {
    }

    /** The process's instance behind {@code Context.PRINT_SERVICE}. */
    @droiduin.Internal
    public static PrintManager get() {
        return INSTANCE;
    }

    /** Whether the desktop prints for apps ({@code FEATURE_PRINTING}), asked once per run. */
    @droiduin.Internal
    public static boolean available() {
        try {
            return PrintSpooler.nAvailable();
        } catch (UnsatisfiedLinkError e) {
            return false; // no Droiduin natives (unit tests): no desktop to print through
        }
    }

    public java.util.List<android.print.PrintJob> getPrintJobs() {
        if (!available()) {
            android.util.Log.w(LOG_TAG, "Feature android.software.print not available");
            return java.util.Collections.emptyList();
        }
        java.util.ArrayList<PrintJob> out = new java.util.ArrayList<>();
        synchronized (mJobs) {
            for (PrintSpooler job : mJobs) {
                out.add(new PrintJob(job.info(), this));
            }
        }
        return out;
    }

    public boolean isPrintServiceEnabled(android.content.ComponentName service) {
        return false;
    }

    public android.print.PrintJob print(String printJobName, PrintDocumentAdapter documentAdapter,
            PrintAttributes attributes) {
        if (!available()) {
            android.util.Log.w(LOG_TAG, "Feature android.software.print not available");
            return null;
        }
        if (android.text.TextUtils.isEmpty(printJobName)) {
            throw new IllegalArgumentException("printJobName cannot be empty");
        }
        if (documentAdapter == null) {
            throw new IllegalArgumentException("documentAdapter cannot be null");
        }
        PrintSpooler job = new PrintSpooler(printJobName, documentAdapter, attributes);
        synchronized (mJobs) {
            mJobs.add(job);
        }
        job.start();
        return new PrintJob(job.info(), this);
    }

    private PrintSpooler find(PrintJobId id) {
        synchronized (mJobs) {
            for (PrintSpooler job : mJobs) {
                if (job.id().equals(id)) {
                    return job;
                }
            }
        }
        return null;
    }

    PrintJobInfo getPrintJobInfo(PrintJobId id) {
        PrintSpooler job = find(id);
        return job != null ? job.info() : null;
    }

    void cancelPrintJob(PrintJobId id) {
        PrintSpooler job = find(id);
        if (job != null) {
            job.cancel();
        }
    }

    void restartPrintJob(PrintJobId id) {
        PrintSpooler job = find(id);
        if (job != null) {
            job.restart();
        }
    }
}
