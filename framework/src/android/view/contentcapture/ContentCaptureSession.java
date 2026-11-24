package android.view.contentcapture;

import android.view.ViewStructure;
import android.view.autofill.AutofillId;

/**
 * A content capture session. Droiduin has no content capture service (no
 * {@code Context.CONTENT_CAPTURE_MANAGER_SERVICE}, {@code View.getContentCaptureSession} is
 * null), so a session only exists if made from another one; it is inert: it checks its
 * arguments as AOSP does, makes ids and structures, and reports nothing, as AOSP's session does
 * when capture is disabled.
 */
public abstract class ContentCaptureSession implements java.lang.AutoCloseable {
    private static final java.util.concurrent.atomic.AtomicInteger sNextId =
            new java.util.concurrent.atomic.AtomicInteger(1);

    private final int mId = sNextId.getAndIncrement();
    private ContentCaptureContext mClientContext;

    ContentCaptureSession() {
    }

    ContentCaptureSession(ContentCaptureContext context) {
        mClientContext = context;
    }

    /** Same as {@link #destroy}. */
    @Override
    public void close() {
        destroy();
    }

    public final ContentCaptureSession createContentCaptureSession(ContentCaptureContext context) {
        java.util.Objects.requireNonNull(context);
        return new ContentCaptureSession(context) {};
    }

    public final void destroy() {
    }

    public final ContentCaptureContext getContentCaptureContext() {
        return mClientContext;
    }

    public final ContentCaptureSessionId getContentCaptureSessionId() {
        return new ContentCaptureSessionId(mId);
    }

    public AutofillId newAutofillId(AutofillId hostId, long virtualChildId) {
        java.util.Objects.requireNonNull(hostId);
        if (hostId.isVirtual()) {
            throw new IllegalArgumentException("hostId cannot be virtual: " + hostId);
        }
        return new AutofillId(hostId, virtualChildId, mId);
    }

    public final ViewStructure newViewStructure(android.view.View view) {
        return new CapturedViewStructure(view.getAutofillId());
    }

    public final ViewStructure newVirtualViewStructure(AutofillId parentId, long virtualId) {
        return new CapturedViewStructure(new AutofillId(parentId, virtualId, mId));
    }

    public final void notifySessionPaused() {
    }

    public final void notifySessionResumed() {
    }

    public final void notifyViewAppeared(ViewStructure node) {
        java.util.Objects.requireNonNull(node);
    }

    public final void notifyViewDisappeared(AutofillId id) {
        java.util.Objects.requireNonNull(id);
    }

    public final void notifyViewInsetsChanged(android.graphics.Insets viewInsets) {
        java.util.Objects.requireNonNull(viewInsets);
    }

    public final void notifyViewTextChanged(AutofillId id, CharSequence text) {
        java.util.Objects.requireNonNull(id);
    }

    public final void notifyViewsAppeared(java.util.List<ViewStructure> appearedNodes) {
        if (appearedNodes == null || appearedNodes.isEmpty()) {
            throw new IllegalArgumentException("appearedNodes cannot be empty");
        }
    }

    public final void notifyViewsDisappeared(AutofillId hostId, long[] virtualIds) {
        if (hostId == null || hostId.isVirtual()) {
            throw new IllegalArgumentException("hostId cannot be virtual");
        }
        if (virtualIds == null || virtualIds.length == 0) {
            throw new IllegalArgumentException("virtual ids cannot be empty");
        }
    }

    public final void setContentCaptureContext(ContentCaptureContext context) {
        mClientContext = context;
    }
}
