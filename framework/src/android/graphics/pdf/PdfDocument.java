/*
 * Copyright (C) 2013 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
// Derived from AOSP frameworks/base/graphics/java/android/graphics/pdf/PdfDocument.java @ android-15.0.0_r36

package android.graphics.pdf;

import android.graphics.Canvas;
import android.graphics.Rect;
import droiduin.graphics.DisplayList;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A PDF document written by Skia's PDF backend ({@code natives/graphics/pdf.rs}), as AOSP's.
 * A page's canvas records like any canvas (no native call per op); finishing the page turns
 * the recording into a Skia picture, and {@link #writeTo} draws every page into the PDF in
 * one native call. The page canvas spans the content rect, its origin at the rect's corner.
 */
public class PdfDocument {
    static {
        droiduin.Native.bind(PdfDocument.class);
    }

    /** Recorded page pictures; freed on close, or when the document is collected. */
    private static final class Pictures implements Runnable {
        long[] handles = new long[4];
        int count;

        @Override
        public synchronized void run() {
            for (int i = 0; i < count; i++) {
                DisplayList.freePicture(handles[i]);
            }
            count = 0;
        }
    }

    private static final java.lang.ref.Cleaner CLEANER = android.system.SystemCleaner.cleaner();

    private final List<PageInfo> mPages = new ArrayList<>();
    private final Pictures mPictures = new Pictures();
    private final java.lang.ref.Cleaner.Cleanable mCleanable;
    private boolean mClosed;
    private Page mCurrentPage;

    public PdfDocument() {
        mCleanable = CLEANER.register(this, mPictures);
    }

    public Page startPage(PageInfo pageInfo) {
        throwIfClosed();
        throwIfCurrentPageNotFinished();
        if (pageInfo == null) {
            throw new IllegalArgumentException("page cannot be null");
        }
        DisplayList list = new DisplayList(Canvas::new);
        Rect content = pageInfo.mContentRect;
        Canvas canvas = list.beginRecording(content.width(), content.height());
        mCurrentPage = new Page(list, canvas, pageInfo);
        return mCurrentPage;
    }

    public void finishPage(Page page) {
        throwIfClosed();
        if (page == null) {
            throw new IllegalArgumentException("page cannot be null");
        }
        if (page != mCurrentPage) {
            throw new IllegalStateException("invalid page");
        }
        if (page.isFinished()) {
            throw new IllegalStateException("page already finished");
        }
        mPages.add(page.getInfo());
        mCurrentPage = null;
        page.mList.endRecording();
        long picture = page.mList.recordPicture();
        synchronized (mPictures) {
            Pictures p = mPictures;
            if (p.count == p.handles.length) {
                p.handles = java.util.Arrays.copyOf(p.handles, p.count * 2);
            }
            p.handles[p.count++] = picture;
        }
        page.finish();
    }

    public void writeTo(OutputStream out) throws IOException {
        throwIfClosed();
        throwIfCurrentPageNotFinished();
        if (out == null) {
            throw new IllegalArgumentException("out cannot be null!");
        }
        byte[] pdf;
        synchronized (mPictures) {
            int[] pages = new int[6 * mPages.size()];
            for (int i = 0; i < mPages.size(); i++) {
                PageInfo info = mPages.get(i);
                Rect c = info.mContentRect;
                pages[6 * i] = info.mPageWidth;
                pages[6 * i + 1] = info.mPageHeight;
                pages[6 * i + 2] = c.left;
                pages[6 * i + 3] = c.top;
                pages[6 * i + 4] = c.right;
                pages[6 * i + 5] = c.bottom;
            }
            pdf = nWrite(java.util.Arrays.copyOf(mPictures.handles, mPictures.count), pages);
        }
        out.write(pdf);
    }

    public List<PageInfo> getPages() {
        return Collections.unmodifiableList(mPages);
    }

    public void close() {
        throwIfCurrentPageNotFinished();
        mClosed = true;
        mCleanable.clean();
    }

    private void throwIfClosed() {
        if (mClosed) {
            throw new IllegalStateException("document is closed!");
        }
    }

    private void throwIfCurrentPageNotFinished() {
        if (mCurrentPage != null) {
            throw new IllegalStateException("Current page not finished!");
        }
    }

    private static native byte[] nWrite(long[] pictures, int[] pages);

    public static final class PageInfo {
        private int mPageWidth;
        private int mPageHeight;
        private Rect mContentRect;
        private int mPageNumber;

        private PageInfo() {
        }

        public int getPageWidth() {
            return mPageWidth;
        }

        public int getPageHeight() {
            return mPageHeight;
        }

        public Rect getContentRect() {
            return mContentRect;
        }

        public int getPageNumber() {
            return mPageNumber;
        }

        public static final class Builder {
            private final PageInfo mPageInfo = new PageInfo();

            public Builder(int pageWidth, int pageHeight, int pageNumber) {
                if (pageWidth <= 0) {
                    throw new IllegalArgumentException("page width must be positive");
                }
                if (pageHeight <= 0) {
                    throw new IllegalArgumentException("page width must be positive");
                }
                if (pageNumber < 0) {
                    throw new IllegalArgumentException("pageNumber must be non negative");
                }
                mPageInfo.mPageWidth = pageWidth;
                mPageInfo.mPageHeight = pageHeight;
                mPageInfo.mPageNumber = pageNumber;
            }

            public Builder setContentRect(Rect contentRect) {
                if (contentRect != null && (contentRect.left < 0
                        || contentRect.top < 0
                        || contentRect.right > mPageInfo.mPageWidth
                        || contentRect.bottom > mPageInfo.mPageHeight)) {
                    throw new IllegalArgumentException("contentRect does not fit the page");
                }
                mPageInfo.mContentRect = contentRect;
                return this;
            }

            public PageInfo create() {
                if (mPageInfo.mContentRect == null) {
                    mPageInfo.mContentRect = new Rect(0, 0,
                            mPageInfo.mPageWidth, mPageInfo.mPageHeight);
                }
                return mPageInfo;
            }
        }
    }

    public static final class Page {
        private final PageInfo mPageInfo;
        private final DisplayList mList;
        private Canvas mCanvas;

        private Page(DisplayList list, Canvas canvas, PageInfo pageInfo) {
            mList = list;
            mCanvas = canvas;
            mPageInfo = pageInfo;
        }

        public Canvas getCanvas() {
            return mCanvas;
        }

        public PageInfo getInfo() {
            return mPageInfo;
        }

        boolean isFinished() {
            return mCanvas == null;
        }

        private void finish() {
            mCanvas = null;
        }
    }
}
