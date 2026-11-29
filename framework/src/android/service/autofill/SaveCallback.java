package android.service.autofill;

/**
 * Where a service answers a save request, once (AOSP: a second answer throws): success,
 * optionally with an activity of its own to finish the save in, or a failure.
 */
public final class SaveCallback {
    private final java.util.function.Consumer<Object> mReply;
    private boolean mCalled;

    /**
     * {@code reply} gets {@link Boolean#TRUE} on success, the {@code IntentSender} to start
     * on success with one, or the failure's message.
     */
    @droiduin.Internal
    public SaveCallback(java.util.function.Consumer<Object> reply) {
        mReply = reply;
    }
    public void onFailure(CharSequence p0) {
        assertNotCalled();
        mReply.accept(p0 != null ? p0 : "");
    }
    public void onSuccess() {
        assertNotCalled();
        mReply.accept(Boolean.TRUE);
    }
    public void onSuccess(android.content.IntentSender p0) {
        assertNotCalled();
        mReply.accept(java.util.Objects.requireNonNull(p0, "intentSender"));
    }

    private synchronized void assertNotCalled() {
        if (mCalled) {
            throw new IllegalStateException("Already called");
        }
        mCalled = true;
    }
}
