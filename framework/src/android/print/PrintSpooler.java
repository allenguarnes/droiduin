package android.print;

import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.print.PrintAttributes.Margins;
import android.print.PrintAttributes.MediaSize;
import android.print.PrintAttributes.Resolution;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * One print job, driven as AOSP's print spooler drives the app's adapter, with the desktop's
 * print dialog in place of Android's (xdg-desktop-portal Print, natives in
 * {@code natives/print.rs}):
 * <ol>
 * <li>{@link PrintManager#print}: the job is CREATED, the adapter gets {@code onStart} and the
 * dialog opens;</li>
 * <li>the user prints: QUEUED, with the attributes the dialog chose ({@link #attributes});
 * {@code onLayout}, then {@code onWrite} of every page into a file in the app's cache. The
 * desktop applies the page ranges and copies the user picked, as for its own apps;</li>
 * <li>{@code onFinish}, STARTED, and the file goes to the desktop; COMPLETED once it took
 * it.</li>
 * </ol>
 * A dialog the user cancelled, a cancelled layout or write, or {@link PrintJob#cancel} before
 * the file went out ends the job CANCELED; a failure, FAILED. The adapter's calls run on the
 * main thread (its callbacks may come from any thread), the blocking natives on threads of
 * their own.
 */
final class PrintSpooler {
    static {
        droiduin.Native.bind(PrintSpooler.class);
    }

    private static final String LOG_TAG = "PrintSpooler";

    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final PrintDocumentAdapter mAdapter;
    private final String mLabel;
    private final PrintJobId mId = new PrintJobId();
    /** Guarded by this. */
    private final PrintJobInfo mInfo = new PrintJobInfo();

    // Main thread only.
    private CancellationSignal mCancel = new CancellationSignal();
    /** Counts steps: a callback for an earlier step (or a job that ended) is ignored. */
    private int mStep;
    /** The adapter got onStart, and not yet onFinish. */
    private boolean mStarted;
    /** The written document, until the job completes or is cancelled. */
    private File mFile;
    private int mToken;

    PrintSpooler(String label, PrintDocumentAdapter adapter, PrintAttributes attributes) {
        mAdapter = adapter;
        mLabel = label;
        mInfo.setId(mId);
        mInfo.setLabel(label);
        mInfo.setState(PrintJobInfo.STATE_CREATED);
        mInfo.setCreationTime(System.currentTimeMillis());
        mInfo.setCopies(1);
        mInfo.setAttributes(
                attributes != null ? attributes : new PrintAttributes.Builder().build());
    }

    static native boolean nAvailable();

    /** {@code token=<n>}, then the dialog's settings; null when the user cancelled. */
    private static native String[] nPrepare(String title) throws IOException;

    /** True when printed, false when the user cancelled. */
    private static native boolean nPrint(String title, String path, int token)
            throws IOException;

    PrintJobId id() {
        return mId;
    }

    synchronized PrintJobInfo info() {
        return new PrintJobInfo(mInfo);
    }

    private synchronized int state() {
        return mInfo.getState();
    }

    private synchronized void setState(int state) {
        mInfo.setState(state);
    }

    void start() {
        mMain.post(() -> {
            int step = ++mStep;
            mStarted = true;
            mAdapter.onStart();
            background("print dialog", () -> prepare(step));
        });
    }

    /** On the dialog's thread: shows it, then lays the document out for what was chosen. */
    private void prepare(int step) {
        String[] chosen;
        try {
            chosen = nPrepare(mLabel);
        } catch (IOException e) {
            post(step, () -> end(PrintJobInfo.STATE_FAILED, "no print dialog: " + e));
            return;
        }
        if (chosen == null) {
            post(step, () -> end(PrintJobInfo.STATE_CANCELED, null));
            return;
        }
        Map<String, String> settings = new HashMap<>();
        for (String s : chosen) {
            int eq = s.indexOf('=');
            if (eq > 0) {
                settings.put(s.substring(0, eq), s.substring(eq + 1));
            }
        }
        post(step, () -> layout(settings));
    }

    void cancel() {
        mMain.post(() -> {
            if (state() == PrintJobInfo.STATE_FAILED) {
                end(PrintJobInfo.STATE_CANCELED, null);
            } else {
                mCancel.cancel();
            }
        });
    }

    /**
     * A failed job again: the written document to the desktop once more, or from the dialog
     * when the job failed before.
     */
    void restart() {
        mMain.post(() -> {
            if (state() != PrintJobInfo.STATE_FAILED) {
                return;
            }
            mCancel = new CancellationSignal();
            if (mFile != null) {
                setState(PrintJobInfo.STATE_STARTED);
                send(++mStep);
            } else {
                setState(PrintJobInfo.STATE_CREATED);
                start();
            }
        });
    }

    private void layout(Map<String, String> settings) {
        if (mCancel.isCanceled()) {
            end(PrintJobInfo.STATE_CANCELED, null);
            return;
        }
        mToken = (int) (long) number(settings, "token", 0);
        PrintAttributes attributes;
        synchronized (this) {
            attributes = attributes(settings, mInfo.getAttributes());
            mInfo.setAttributes(attributes);
            mInfo.setCopies(Math.max(1, (int) number(settings, "settings.n-copies", 1)));
            mInfo.setState(PrintJobInfo.STATE_QUEUED);
        }
        int step = ++mStep;
        android.os.Bundle extras = new android.os.Bundle();
        extras.putBoolean(PrintDocumentAdapter.EXTRA_PRINT_PREVIEW, false);
        mAdapter.onLayout(new PrintAttributes.Builder().build(), attributes, mCancel,
                new PrintDocumentAdapter.LayoutResultCallback() {
                    @Override
                    public void onLayoutFinished(PrintDocumentInfo info, boolean changed) {
                        post(step, () -> write());
                    }

                    @Override
                    public void onLayoutFailed(CharSequence error) {
                        post(step, () -> end(PrintJobInfo.STATE_FAILED, "layout: " + error));
                    }

                    @Override
                    public void onLayoutCancelled() {
                        post(step, () -> end(PrintJobInfo.STATE_CANCELED, null));
                    }
                }, extras);
    }

    private void write() {
        if (mCancel.isCanceled()) {
            end(PrintJobInfo.STATE_CANCELED, null);
            return;
        }
        ParcelFileDescriptor out;
        try {
            File cache = android.app.ActivityThread.currentApplication().getCacheDir();
            mFile = File.createTempFile("print", ".pdf", cache);
            out = ParcelFileDescriptor.open(mFile,
                    ParcelFileDescriptor.MODE_WRITE_ONLY | ParcelFileDescriptor.MODE_TRUNCATE);
        } catch (IOException e) {
            end(PrintJobInfo.STATE_FAILED, "no file to write to: " + e);
            return;
        }
        int step = ++mStep;
        mAdapter.onWrite(new PageRange[] {PageRange.ALL_PAGES}, out, mCancel,
                new PrintDocumentAdapter.WriteResultCallback() {
                    @Override
                    public void onWriteFinished(PageRange[] pages) {
                        post(step, () -> {
                            close(out);
                            written(pages);
                        });
                    }

                    @Override
                    public void onWriteFailed(CharSequence error) {
                        post(step, () -> {
                            close(out);
                            end(PrintJobInfo.STATE_FAILED, "write: " + error);
                        });
                    }

                    @Override
                    public void onWriteCancelled() {
                        post(step, () -> {
                            close(out);
                            end(PrintJobInfo.STATE_CANCELED, null);
                        });
                    }
                });
    }

    private void written(PageRange[] pages) {
        synchronized (this) {
            mInfo.setPages(pages);
        }
        finishAdapter();
        if (mCancel.isCanceled()) {
            end(PrintJobInfo.STATE_CANCELED, null);
            return;
        }
        setState(PrintJobInfo.STATE_STARTED);
        send(++mStep);
    }

    private void send(int step) {
        String path = mFile.getPath();
        int token = mToken;
        background("print", () -> {
            int state;
            String why = null;
            try {
                state = nPrint(mLabel, path, token)
                        ? PrintJobInfo.STATE_COMPLETED : PrintJobInfo.STATE_CANCELED;
            } catch (IOException e) {
                state = PrintJobInfo.STATE_FAILED;
                why = "not printed: " + e;
            }
            int s = state;
            String w = why;
            post(step, () -> end(s, w));
        });
    }

    /** Ends the job in {@code state}: onFinish when the adapter started, and no more steps. */
    private void end(int state, String why) {
        if (why != null) {
            Log.w(LOG_TAG, mLabel + ": " + why);
        }
        mStep++;
        finishAdapter();
        setState(state);
        if (state != PrintJobInfo.STATE_FAILED && mFile != null) {
            mFile.delete();
            mFile = null;
        }
    }

    private void finishAdapter() {
        if (mStarted) {
            mStarted = false;
            mAdapter.onFinish();
        }
    }

    /** Runs {@code r} on the main thread, if the job is still at {@code step} then. */
    private void post(int step, Runnable r) {
        mMain.post(() -> {
            if (step == mStep) {
                r.run();
            }
        });
    }

    private static void background(String name, Runnable r) {
        Thread thread = new Thread(r, name);
        thread.setDaemon(true);
        thread.start();
    }

    private static void close(ParcelFileDescriptor fd) {
        try {
            fd.close();
        } catch (IOException ignored) {
            // Written already.
        }
    }

    private static double number(Map<String, String> settings, String key, double fallback) {
        String value = settings.get(key);
        if (value == null) {
            return fallback;
        }
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static int mils(double millimeters) {
        return (int) Math.round(millimeters * 1000 / 25.4);
    }

    /**
     * The attributes the dialog chose ({@code settings.} keys are GtkPrintSettings',
     * {@code page-setup.} keys the portal's, lengths in millimeters), from what the app asked
     * for: the paper (a predefined size when one matches within a millimeter) and its
     * orientation, the margins, color, duplex and resolution.
     */
    static PrintAttributes attributes(Map<String, String> settings, PrintAttributes asked) {
        PrintAttributes.Builder builder = new PrintAttributes.Builder();
        MediaSize media = asked.getMediaSize() != null ? asked.getMediaSize() : MediaSize.ISO_A4;
        double width = number(settings, "page-setup.Width", 0);
        double height = number(settings, "page-setup.Height", 0);
        if (width > 0 && height > 0) {
            media = mediaSize(mils(width), mils(height), settings.get("page-setup.DisplayName"));
        }
        String orientation = settings.getOrDefault("settings.orientation",
                settings.get("page-setup.Orientation"));
        if (orientation != null) {
            media = orientation.endsWith("landscape") ? media.asLandscape() : media.asPortrait();
        }
        builder.setMediaSize(media);

        Margins margins = asked.getMinMargins() != null ? asked.getMinMargins()
                : Margins.NO_MARGINS;
        if (settings.containsKey("page-setup.MarginLeft")) {
            margins = new Margins(mils(number(settings, "page-setup.MarginLeft", 0)),
                    mils(number(settings, "page-setup.MarginTop", 0)),
                    mils(number(settings, "page-setup.MarginRight", 0)),
                    mils(number(settings, "page-setup.MarginBottom", 0)));
        }
        builder.setMinMargins(margins);

        int color = asked.getColorMode() != 0 ? asked.getColorMode()
                : PrintAttributes.COLOR_MODE_COLOR;
        String useColor = settings.get("settings.use-color");
        if (useColor != null) {
            color = "false".equals(useColor) ? PrintAttributes.COLOR_MODE_MONOCHROME
                    : PrintAttributes.COLOR_MODE_COLOR;
        }
        builder.setColorMode(color);

        // GTK's duplex directions as its CUPS backend sends them (horizontal: no tumble).
        int duplex = asked.getDuplexMode() != 0 ? asked.getDuplexMode()
                : PrintAttributes.DUPLEX_MODE_NONE;
        String gtkDuplex = settings.get("settings.duplex");
        if ("simplex".equals(gtkDuplex)) {
            duplex = PrintAttributes.DUPLEX_MODE_NONE;
        } else if ("horizontal".equals(gtkDuplex)) {
            duplex = PrintAttributes.DUPLEX_MODE_LONG_EDGE;
        } else if ("vertical".equals(gtkDuplex)) {
            duplex = PrintAttributes.DUPLEX_MODE_SHORT_EDGE;
        }
        builder.setDuplexMode(duplex);

        Resolution resolution = asked.getResolution();
        double dpi = number(settings, "settings.resolution", 0);
        int x = (int) number(settings, "settings.resolution-x", dpi);
        int y = (int) number(settings, "settings.resolution-y", dpi);
        if (x > 0 && y > 0) {
            resolution = new Resolution("droiduin:" + x + "x" + y,
                    x == y ? x + " dpi" : x + "x" + y + " dpi", x, y);
        } else if (resolution == null) {
            resolution = new Resolution("droiduin:300x300", "300 dpi", 300, 300);
        }
        builder.setResolution(resolution);
        return builder.build();
    }

    /** The predefined size closest to {@code width x height} (portrait, mils), else a new one. */
    private static MediaSize mediaSize(int width, int height, String label) {
        MediaSize best = null;
        int bestOff = Integer.MAX_VALUE;
        for (MediaSize m : MediaSize.getAllPredefinedSizes()) {
            int off = Math.abs(m.getWidthMils() - width) + Math.abs(m.getHeightMils() - height);
            boolean better = off < bestOff
                    || (off == bestOff && m.getId().compareTo(best.getId()) < 0);
            if (better) {
                best = m;
                bestOff = off;
            }
        }
        if (best != null && bestOff <= 40) {
            return best;
        }
        String name = label != null && !label.isEmpty() ? label
                : (width / 1000.0) + " x " + (height / 1000.0) + " in";
        return new MediaSize("droiduin:" + width + "x" + height, name, width, height);
    }
}
