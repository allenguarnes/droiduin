package android.graphics.pdf;

/**
 * Renders PDF pages to bitmaps, as AOSP's, over hayro (pure Rust) in {@link NativePdf} where
 * Android uses pdfium. Editing, forms, text, image and link content are not implemented.
 */
public final class PdfRenderer implements java.lang.AutoCloseable {
    private final NativePdf mPdf;

    public static final int DOCUMENT_LINEARIZED_TYPE_LINEARIZED = 1;
    public static final int DOCUMENT_LINEARIZED_TYPE_NON_LINEARIZED = 0;
    public static final int PDF_FORM_TYPE_ACRO_FORM = 1;
    public static final int PDF_FORM_TYPE_NONE = 0;
    public static final int PDF_FORM_TYPE_XFA_FOREGROUND = 3;
    public static final int PDF_FORM_TYPE_XFA_FULL = 2;
    public PdfRenderer(android.os.ParcelFileDescriptor p0) throws java.io.IOException {
        if (p0 == null) {
            throw new NullPointerException("input cannot be null");
        }
        mPdf = new NativePdf(this, p0, null);
    }
    public PdfRenderer(android.os.ParcelFileDescriptor p0, android.graphics.pdf.LoadParams p1) throws java.io.IOException {
        if (p0 == null) {
            throw new NullPointerException("input cannot be null");
        }
        if (p1 == null) {
            throw new NullPointerException("LoadParams cannot be null");
        }
        mPdf = new NativePdf(this, p0, p1.getPassword());
    }
    public void close() {
        mPdf.close();
    }
    public int getDocumentLinearizationType() {
        return mPdf.linearization();
    }
    public int getPageCount() {
        return mPdf.pageCount();
    }
    public int getPdfFormType() {
        return mPdf.formType();
    }
    public android.graphics.pdf.PdfRenderer.Page openPage(int p0) {
        int[] size = new int[2];
        mPdf.openPage(p0, size);
        Page page = new Page(p0, size[0], size[1]);
        mPdf.pageOpened(page);
        return page;
    }
    public boolean shouldScaleForPrinting() {
        return mPdf.scaleForPrinting();
    }
    public void write(android.os.ParcelFileDescriptor p0, boolean p1) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.graphics.pdf.PdfRenderer#write(android.os.ParcelFileDescriptor,boolean)");
    }
    public final class Page implements java.lang.AutoCloseable {
        public static final int RENDER_MODE_FOR_DISPLAY = 1;
        public static final int RENDER_MODE_FOR_PRINT = 2;
        private final int mIndex;
        private final int mWidth;
        private final int mHeight;
        private boolean mClosed;

        Page(int index, int width, int height) {
            mIndex = index;
            mWidth = width;
            mHeight = height;
        }

        private void throwIfClosed() {
            if (mClosed) {
                throw new IllegalStateException("Already closed");
            }
        }

        public int addPageAnnotation(android.graphics.pdf.component.PdfAnnotation p0) {
            throw new droiduin.NotImplemented("android.graphics.pdf.PdfRenderer.Page#addPageAnnotation(android.graphics.pdf.component.PdfAnnotation)");
        }
        public int addPageObject(android.graphics.pdf.component.PdfPageObject p0) {
            throw new droiduin.NotImplemented("android.graphics.pdf.PdfRenderer.Page#addPageObject(android.graphics.pdf.component.PdfPageObject)");
        }
        public java.util.List<android.graphics.Rect> applyEdit(android.graphics.pdf.models.FormEditRecord p0) {
            throw new droiduin.NotImplemented("android.graphics.pdf.PdfRenderer.Page#applyEdit(android.graphics.pdf.models.FormEditRecord)");
        }
        public void close() {
            throwIfClosed();
            mClosed = true;
            mPdf.pageClosed(this);
        }
        public android.graphics.pdf.models.FormWidgetInfo getFormWidgetInfoAtIndex(int p0) {
            throw new droiduin.NotImplemented("android.graphics.pdf.PdfRenderer.Page#getFormWidgetInfoAtIndex(int)");
        }
        public android.graphics.pdf.models.FormWidgetInfo getFormWidgetInfoAtPosition(int p0, int p1) {
            throw new droiduin.NotImplemented("android.graphics.pdf.PdfRenderer.Page#getFormWidgetInfoAtPosition(int,int)");
        }
        public java.util.List<android.graphics.pdf.models.FormWidgetInfo> getFormWidgetInfos() {
            throw new droiduin.NotImplemented("android.graphics.pdf.PdfRenderer.Page#getFormWidgetInfos()");
        }
        public java.util.List<android.graphics.pdf.models.FormWidgetInfo> getFormWidgetInfos(int[] p0) {
            throw new droiduin.NotImplemented("android.graphics.pdf.PdfRenderer.Page#getFormWidgetInfos(int[])");
        }
        public java.util.List<android.graphics.pdf.content.PdfPageGotoLinkContent> getGotoLinks() {
            throw new droiduin.NotImplemented("android.graphics.pdf.PdfRenderer.Page#getGotoLinks()");
        }
        public int getHeight() {
            return mHeight;
        }
        public java.util.List<android.graphics.pdf.content.PdfPageImageContent> getImageContents() {
            throw new droiduin.NotImplemented("android.graphics.pdf.PdfRenderer.Page#getImageContents()");
        }
        public int getIndex() {
            return mIndex;
        }
        public java.util.List<android.graphics.pdf.content.PdfPageLinkContent> getLinkContents() {
            throw new droiduin.NotImplemented("android.graphics.pdf.PdfRenderer.Page#getLinkContents()");
        }
        public java.util.List<android.graphics.pdf.component.PdfAnnotation> getPageAnnotations() {
            throw new droiduin.NotImplemented("android.graphics.pdf.PdfRenderer.Page#getPageAnnotations()");
        }
        public java.util.List<android.graphics.pdf.component.PdfPageObject> getPageObjects() {
            throw new droiduin.NotImplemented("android.graphics.pdf.PdfRenderer.Page#getPageObjects()");
        }
        public java.util.List<android.graphics.pdf.content.PdfPageTextContent> getTextContents() {
            throw new droiduin.NotImplemented("android.graphics.pdf.PdfRenderer.Page#getTextContents()");
        }
        public int getWidth() {
            return mWidth;
        }
        public android.graphics.pdf.component.PdfAnnotation removePageAnnotation(int p0) {
            throw new droiduin.NotImplemented("android.graphics.pdf.PdfRenderer.Page#removePageAnnotation(int)");
        }
        public android.graphics.pdf.component.PdfPageObject removePageObject(int p0) {
            throw new droiduin.NotImplemented("android.graphics.pdf.PdfRenderer.Page#removePageObject(int)");
        }
        public void render(android.graphics.Bitmap p0, android.graphics.Rect p1, android.graphics.Matrix p2, int p3) {
            throwIfClosed();
            mPdf.render(mIndex, mWidth, mHeight, p0, p1, p2, p3, false);
        }
        public void render(android.graphics.Bitmap p0, android.graphics.Rect p1, android.graphics.Matrix p2, android.graphics.pdf.RenderParams p3) {
            throwIfClosed();
            mPdf.render(mIndex, mWidth, mHeight, p0, p1, p2, p3.getRenderMode(),
                    (p3.getRenderFlags() & (RenderParams.FLAG_RENDER_TEXT_ANNOTATIONS
                            | RenderParams.FLAG_RENDER_HIGHLIGHT_ANNOTATIONS)) != 0);
        }
        public java.util.List<android.graphics.pdf.models.PageMatchBounds> searchText(String p0) {
            throw new droiduin.NotImplemented("android.graphics.pdf.PdfRenderer.Page#searchText(java.lang.String)");
        }
        public android.graphics.pdf.models.selection.PageSelection selectContent(android.graphics.pdf.models.selection.SelectionBoundary p0, android.graphics.pdf.models.selection.SelectionBoundary p1) {
            throw new droiduin.NotImplemented("android.graphics.pdf.PdfRenderer.Page#selectContent(android.graphics.pdf.models.selection.SelectionBoundary,android.graphics.pdf.models.selection.SelectionBoundary)");
        }
        public boolean updatePageAnnotation(android.graphics.pdf.component.PdfAnnotation p0) {
            throw new droiduin.NotImplemented("android.graphics.pdf.PdfRenderer.Page#updatePageAnnotation(android.graphics.pdf.component.PdfAnnotation)");
        }
        public boolean updatePageObject(android.graphics.pdf.component.PdfPageObject p0) {
            throw new droiduin.NotImplemented("android.graphics.pdf.PdfRenderer.Page#updatePageObject(android.graphics.pdf.component.PdfPageObject)");
        }
    }
}
