package android.service.autofill;

/**
 * Where a service answers a fill request, once (AOSP: a second answer throws). The answer
 * goes to Droiduin's session in the service's process ({@code droiduin.autofill}), which
 * ignores answers after the request timed out or was cancelled.
 */
public final class FillCallback {
    private final java.util.function.Consumer<Object> mReply;
    private boolean mCalled;

    /** {@code reply} gets the {@link FillResponse} (or null), or the failure's message. */
    @droiduin.Internal
    public FillCallback(java.util.function.Consumer<Object> reply) {
        mReply = reply;
    }
    public void onFailure(CharSequence p0) {
        assertNotCalled();
        mReply.accept(p0 != null ? p0 : "");
    }
    public void onSuccess(android.service.autofill.FillResponse p0) {
        assertNotCalled();
        mReply.accept(p0);
    }

    private synchronized void assertNotCalled() {
        if (mCalled) {
            throw new IllegalStateException("Already called");
        }
        mCalled = true;
    }
}
