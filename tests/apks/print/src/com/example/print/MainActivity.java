package com.example.print;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.pdf.PdfDocument;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import android.print.PrintJob;
import android.print.PrintJobInfo;
import android.print.PrintManager;
import android.print.pdf.PrintedPdfDocument;
import android.util.Log;

import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Arrays;

/**
 * Prints through PrintManager and logs what the adapter sees, one D/Print line each (compared
 * by tests/framework/print.sh): the printing feature, then a 2-page PrintedPdfDocument job the
 * dialog accepts (its attributes, callbacks in order, the job's states), then one whose dialog
 * the user cancels.
 */
public class MainActivity extends Activity {
    private final Handler mHandler = new Handler(Looper.getMainLooper());

    private static void log(String s) {
        Log.d("Print", s);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        boolean feature = getPackageManager().hasSystemFeature(PackageManager.FEATURE_PRINTING);
        PrintManager manager = (PrintManager) getSystemService(PRINT_SERVICE);
        log("feature=" + feature);
        if (!feature) {
            log("job=" + manager.print("Nothing", new Doc("none"), null));
            done();
            return;
        }
        PrintJob job = manager.print("Two pages", new Doc("first"), null);
        log("first queued state=" + job.getInfo().getState() + " jobs="
                + manager.getPrintJobs().size() + " label=" + job.getInfo().getLabel());
        whenDone(job, () -> {
            PrintJobInfo info = job.getInfo();
            log("first ended state=" + info.getState() + " completed=" + job.isCompleted()
                    + " copies=" + info.getCopies() + " pages=" + Arrays.toString(info.getPages())
                    + " media=" + info.getAttributes().getMediaSize().getId());
            PrintJob second = manager.print("Cancelled", new Doc("second"), null);
            whenDone(second, () -> {
                log("second ended state=" + second.getInfo().getState() + " cancelled="
                        + second.isCancelled() + " jobs=" + manager.getPrintJobs().size());
                done();
            });
        });
    }

    private void done() {
        log("done");
        finish();
    }

    /** Runs {@code then} once the job completed, failed or was cancelled. */
    private void whenDone(PrintJob job, Runnable then) {
        mHandler.postDelayed(() -> {
            if (job.isCompleted() || job.isCancelled() || job.isFailed()) {
                then.run();
            } else {
                whenDone(job, then);
            }
        }, 20);
    }

    /** Two pages of a PrintedPdfDocument at the attributes the layout got. */
    private final class Doc extends PrintDocumentAdapter {
        private final String mName;
        private PrintAttributes mAttributes;

        Doc(String name) {
            mName = name;
        }

        private String thread() {
            return Looper.myLooper() == Looper.getMainLooper() ? "main" : "other";
        }

        @Override
        public void onStart() {
            log(mName + " onStart " + thread());
        }

        @Override
        public void onLayout(PrintAttributes oldAttributes, PrintAttributes newAttributes,
                CancellationSignal cancellationSignal, LayoutResultCallback callback,
                Bundle extras) {
            PrintAttributes.Margins m = newAttributes.getMinMargins();
            PrintAttributes.Resolution r = newAttributes.getResolution();
            log(mName + " onLayout " + thread() + " old=" + oldAttributes.getMediaSize()
                    + " media=" + newAttributes.getMediaSize().getId()
                    + " portrait=" + newAttributes.getMediaSize().isPortrait()
                    + " margins=" + m.getLeftMils() + "," + m.getTopMils() + ","
                    + m.getRightMils() + "," + m.getBottomMils()
                    + " color=" + newAttributes.getColorMode()
                    + " duplex=" + newAttributes.getDuplexMode()
                    + " dpi=" + r.getHorizontalDpi() + "x" + r.getVerticalDpi()
                    + " preview=" + extras.getBoolean(EXTRA_PRINT_PREVIEW, true));
            mAttributes = newAttributes;
            callback.onLayoutFinished(new PrintDocumentInfo.Builder(mName + ".pdf")
                    .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                    .setPageCount(2).build(), true);
        }

        @Override
        public void onWrite(PageRange[] pages, ParcelFileDescriptor destination,
                CancellationSignal cancellationSignal, WriteResultCallback callback) {
            log(mName + " onWrite " + thread() + " pages=" + Arrays.toString(pages));
            PrintedPdfDocument pdf = new PrintedPdfDocument(MainActivity.this, mAttributes);
            Paint paint = new Paint();
            for (int i = 0; i < 2; i++) {
                PdfDocument.Page page = pdf.startPage(i);
                Canvas canvas = page.getCanvas();
                canvas.drawRect(10, 10, 100, 100, paint);
                canvas.drawText("Page " + (i + 1), 20, 140, paint);
                pdf.finishPage(page);
            }
            try (FileOutputStream out = new FileOutputStream(destination.getFileDescriptor())) {
                pdf.writeTo(out);
            } catch (IOException e) {
                callback.onWriteFailed(e.toString());
                return;
            } finally {
                pdf.close();
            }
            callback.onWriteFinished(new PageRange[] {new PageRange(0, 1)});
        }

        @Override
        public void onFinish() {
            log(mName + " onFinish " + thread());
        }
    }
}
