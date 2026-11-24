package android.webkit;

import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;

/**
 * {@link WebView#createPrintDocumentAdapter}: the page as Chromium prints it
 * ({@code Page.printToPDF} in the helper), on the paper and within the margins of the layout's
 * attributes. Every page is written whatever was asked for, as Chromium's adapter for Android
 * does with the spooler's ranges; the page count is unknown until then. A cancelled write
 * still finishes in the helper; its result is dropped.
 */
final class WebViewPrintAdapter extends PrintDocumentAdapter {
    private final WebView mView;
    private final String mName;
    private PrintAttributes mAttributes;

    WebViewPrintAdapter(WebView view, String name) {
        mView = view;
        mName = name;
    }

    @Override
    public void onLayout(PrintAttributes oldAttributes, PrintAttributes newAttributes,
            CancellationSignal cancellationSignal, LayoutResultCallback callback,
            Bundle extras) {
        mAttributes = newAttributes;
        callback.onLayoutFinished(new PrintDocumentInfo.Builder(mName)
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build(), true);
    }

    @Override
    public void onWrite(PageRange[] pages, ParcelFileDescriptor destination,
            CancellationSignal cancellationSignal, WriteResultCallback callback) {
        if (mAttributes == null || mAttributes.getMediaSize() == null) {
            callback.onWriteFailed("no layout");
            return;
        }
        mView.printPdf(mAttributes, destination, error -> {
            if (cancellationSignal.isCanceled()) {
                callback.onWriteCancelled();
            } else if (error != null) {
                callback.onWriteFailed(error);
            } else {
                callback.onWriteFinished(new PageRange[] {PageRange.ALL_PAGES});
            }
        });
    }
}
