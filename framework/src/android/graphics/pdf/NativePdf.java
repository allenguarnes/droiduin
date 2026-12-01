package android.graphics.pdf;

import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.os.ParcelFileDescriptor;
import droiduin.graphics.DisplayList;
import java.io.IOException;

/**
 * The document behind {@link PdfRenderer} and {@link PdfRendererPreV}, read by hayro in Rust
 * ({@code natives/graphics/pdf_renderer.rs}) where AOSP uses pdfium. The file is read and its
 * cross-reference table parsed once, at open; pages render on the calling thread. State checks
 * and exceptions are AOSP's: one open page at a time, {@link IllegalStateException} after close.
 */
final class NativePdf {
    static {
        droiduin.Native.bind(NativePdf.class);
    }

    /** The native document; freed once, on close or after the renderer is collected. */
    private static final class Handle implements Runnable {
        long value;

        @Override
        public synchronized void run() {
            if (value != 0) {
                nClose(value);
                value = 0;
            }
        }
    }

    private static final java.lang.ref.Cleaner CLEANER = android.system.SystemCleaner.cleaner();

    private final Handle mHandle = new Handle();
    private final java.lang.ref.Cleaner.Cleanable mCleanable;
    private ParcelFileDescriptor mInput;
    private final int mPageCount;
    private final boolean mScaleForPrinting;
    private final int mFormType;
    private final int mLinearization;
    private Object mCurrentPage;

    NativePdf(Object owner, ParcelFileDescriptor input, String password) throws IOException {
        long h = nOpen(input.getFd(), password);
        mHandle.value = h;
        mCleanable = CLEANER.register(owner, mHandle);
        int[] info = new int[4];
        nInfo(h, info);
        mPageCount = info[0];
        mScaleForPrinting = info[1] != 0;
        mFormType = info[2];
        mLinearization = info[3];
        mInput = input;
    }

    void throwIfClosed() {
        if (mInput == null) {
            throw new IllegalStateException("Already closed");
        }
    }

    int pageCount() {
        throwIfClosed();
        return mPageCount;
    }

    boolean scaleForPrinting() {
        throwIfClosed();
        return mScaleForPrinting;
    }

    int formType() {
        throwIfClosed();
        return mFormType;
    }

    int linearization() {
        throwIfClosed();
        return mLinearization;
    }

    /** Checks that {@code index} can open now; its size in points goes to {@code size}. */
    synchronized void openPage(int index, int[] size) {
        throwIfClosed();
        if (mCurrentPage != null) {
            throw new IllegalStateException("Current page not closed");
        }
        if (index < 0 || index >= mPageCount) {
            throw new IllegalArgumentException("Invalid page index");
        }
        nPageSize(mHandle.value, index, size);
    }

    synchronized void pageOpened(Object page) {
        mCurrentPage = page;
    }

    synchronized void pageClosed(Object page) {
        if (mCurrentPage == page) {
            mCurrentPage = null;
        }
    }

    synchronized void close() {
        throwIfClosed();
        if (mCurrentPage != null) {
            throw new IllegalStateException("Current page not closed");
        }
        mCleanable.clean();
        try {
            mInput.close();
        } catch (IOException ignored) {
            // AOSP closes quietly.
        }
        mInput = null;
    }

    /**
     * Renders page {@code index} ({@code width}×{@code height} points) over {@code destination}
     * as AOSP's {@code Page.render}: inside {@code destClip} (the whole bitmap if null), through
     * {@code transform} from page points (top-left origin) to bitmap pixels, or, without one,
     * stretched to fill the clip.
     */
    void render(int index, int width, int height, Bitmap destination, Rect destClip,
            Matrix transform, int renderMode, boolean annotations) {
        if (destination == null) {
            throw new NullPointerException("bitmap null");
        }
        if (destination.getConfig() != Bitmap.Config.ARGB_8888) {
            throw new IllegalArgumentException("Unsupported pixel format");
        }
        if (destClip != null && (destClip.left < 0 || destClip.top < 0
                || destClip.right > destination.getWidth()
                || destClip.bottom > destination.getHeight())) {
            throw new IllegalArgumentException("destBounds not in destination");
        }
        if (transform != null && !transform.isAffine()) {
            throw new IllegalArgumentException("transform not affine");
        }
        if (renderMode != PdfRenderer.Page.RENDER_MODE_FOR_PRINT
                && renderMode != PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) {
            throw new IllegalArgumentException("Unsupported render mode");
        }
        int left = destClip != null ? destClip.left : 0;
        int top = destClip != null ? destClip.top : 0;
        int right = destClip != null ? destClip.right : destination.getWidth();
        int bottom = destClip != null ? destClip.bottom : destination.getHeight();
        float[] m = new float[9];
        if (transform == null) {
            m[0] = (right - left) / (float) width;
            m[2] = left;
            m[4] = (bottom - top) / (float) height;
            m[5] = top;
            m[8] = 1;
        } else {
            transform.getValues(m);
        }
        if (right <= left || bottom <= top) {
            return;
        }
        // The pixmap covers the clip only.
        m[2] -= left;
        m[5] -= top;
        long pixmap;
        synchronized (this) {
            throwIfClosed();
            pixmap = nRender(mHandle.value, index, right - left, bottom - top, m, annotations,
                    renderMode == PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
        }
        destination.syncPending();
        synchronized (DisplayList.HANDLE_LOCK) {
            nComposite(pixmap, destination.nativeHandle(), left, top);
        }
    }

    private static native long nOpen(int fd, String password) throws IOException;

    private static native void nClose(long handle);

    private static native void nInfo(long handle, int[] out);

    private static native void nPageSize(long handle, int index, int[] out);

    private static native long nRender(long handle, int index, int width, int height,
            float[] matrix, boolean annotations, boolean print);

    private static native void nComposite(long pixmap, long bitmap, int x, int y);
}
