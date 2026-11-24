package android.print;

import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.IOException;
import java.util.function.Consumer;

/**
 * Drives a print adapter into a file as a print spooler would (A4, no margins). In
 * {@code android.print}, as print libraries are, for the callbacks' constructors.
 */
public final class PrintToFile {
    private PrintToFile() {
    }

    /** {@code done} gets null once written, else why not. */
    public static void print(PrintDocumentAdapter adapter, File file, Consumer<String> done) {
        PrintAttributes a4 = new PrintAttributes.Builder()
                .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                .setResolution(new PrintAttributes.Resolution("r", "300 dpi", 300, 300))
                .setColorMode(PrintAttributes.COLOR_MODE_COLOR).build();
        adapter.onStart();
        adapter.onLayout(new PrintAttributes.Builder().build(), a4, new CancellationSignal(),
                new PrintDocumentAdapter.LayoutResultCallback() {
                    @Override
                    public void onLayoutFinished(PrintDocumentInfo info, boolean changed) {
                        write(adapter, file, done);
                    }

                    @Override
                    public void onLayoutFailed(CharSequence error) {
                        done.accept("layout " + error);
                    }
                }, new Bundle());
    }

    private static void write(PrintDocumentAdapter adapter, File file, Consumer<String> done) {
        ParcelFileDescriptor out;
        try {
            out = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_CREATE
                    | ParcelFileDescriptor.MODE_TRUNCATE | ParcelFileDescriptor.MODE_WRITE_ONLY);
        } catch (IOException e) {
            done.accept(e.toString());
            return;
        }
        adapter.onWrite(new PageRange[] {PageRange.ALL_PAGES}, out, new CancellationSignal(),
                new PrintDocumentAdapter.WriteResultCallback() {
                    @Override
                    public void onWriteFinished(PageRange[] pages) {
                        close(out);
                        adapter.onFinish();
                        done.accept(null);
                    }

                    @Override
                    public void onWriteFailed(CharSequence error) {
                        close(out);
                        adapter.onFinish();
                        done.accept("write " + error);
                    }
                });
    }

    private static void close(ParcelFileDescriptor fd) {
        try {
            fd.close();
        } catch (IOException ignored) {
            // Nothing left to write.
        }
    }
}
