package android.content;

public abstract class BroadcastReceiver {
    // Droiduin: in-process delivery (droiduin.app.Broadcasts). The pending result carries
    // the ordered-broadcast state while onReceive runs; goAsync hands it to the app.
    private PendingResult mPendingResult;
    private boolean mDebugUnregister;

    /** The result of the broadcast being delivered, set by the dispatcher around onReceive. */
    @droiduin.Internal
    public final void setPendingResult(PendingResult result) {
        mPendingResult = result;
    }

    @droiduin.Internal
    public final PendingResult getPendingResult() {
        return mPendingResult;
    }

    private PendingResult ordered() {
        PendingResult r = mPendingResult;
        if (r == null) {
            throw new IllegalStateException("Call while result is not pending");
        }
        // As AOSP's checkSynchronousHint: logged, not thrown; an initial sticky value may
        // come from an ordered broadcast.
        if (!r.mOrdered && !r.mInitialStickyHint) {
            RuntimeException e = new RuntimeException(
                    "BroadcastReceiver trying to return result during a non-ordered broadcast");
            android.util.Log.e("BroadcastReceiver", e.getMessage(), e);
        }
        return r;
    }

    public BroadcastReceiver() {
    }
    public final void abortBroadcast() {
        ordered().mAbortBroadcast = true;
    }
    public final void clearAbortBroadcast() {
        if (mPendingResult != null) {
            mPendingResult.mAbortBroadcast = false;
        }
    }
    public final boolean getAbortBroadcast() {
        return mPendingResult != null && mPendingResult.mAbortBroadcast;
    }
    public final boolean getDebugUnregister() {
        return mDebugUnregister;
    }
    public final int getResultCode() {
        return mPendingResult != null ? mPendingResult.mResultCode : 0;
    }
    public final String getResultData() {
        return mPendingResult != null ? mPendingResult.mResultData : null;
    }
    public final android.os.Bundle getResultExtras(boolean p0) {
        return mPendingResult != null ? mPendingResult.getResultExtras(p0) : null;
    }
    public String getSentFromPackage() {
        return null;
    }
    public int getSentFromUid() {
        return -1;
    }
    public final android.content.BroadcastReceiver.PendingResult goAsync() {
        PendingResult r = mPendingResult;
        mPendingResult = null;
        return r;
    }
    public final boolean isInitialStickyBroadcast() {
        return mPendingResult != null && mPendingResult.mInitialStickyHint;
    }
    public final boolean isOrderedBroadcast() {
        return mPendingResult != null && mPendingResult.mOrdered;
    }
    public abstract void onReceive(android.content.Context p0, android.content.Intent p1);
    public android.os.IBinder peekService(android.content.Context p0, android.content.Intent p1) {
        throw new droiduin.NotImplemented("android.content.BroadcastReceiver#peekService(android.content.Context,android.content.Intent)");
    }
    public final void setDebugUnregister(boolean p0) {
        mDebugUnregister = p0;
    }
    public final void setOrderedHint(boolean p0) {
        // Ordered state comes from the pending result.
    }
    public final void setResult(int p0, String p1, android.os.Bundle p2) {
        ordered().setResult(p0, p1, p2);
    }
    public final void setResultCode(int p0) {
        ordered().mResultCode = p0;
    }
    public final void setResultData(String p0) {
        ordered().mResultData = p0;
    }
    public final void setResultExtras(android.os.Bundle p0) {
        ordered().mResultExtras = p0;
    }
    public static class PendingResult {
        final boolean mOrdered;
        final boolean mInitialStickyHint;
        int mResultCode;
        String mResultData;
        android.os.Bundle mResultExtras;
        boolean mAbortBroadcast;
        boolean mFinished;
        private final Runnable mOnFinish;

        /**
         * A result for one delivery ({@code initialSticky}: of a sticky intent to a receiver
         * just registered); {@code onFinish} (may be null) runs on {@link #finish}.
         */
        @droiduin.Internal
        public PendingResult(int resultCode, String resultData, android.os.Bundle resultExtras,
                boolean ordered, boolean initialSticky, Runnable onFinish) {
            mInitialStickyHint = initialSticky;
            mResultCode = resultCode;
            mResultData = resultData;
            mResultExtras = resultExtras;
            mOrdered = ordered;
            mOnFinish = onFinish;
        }
        public final void abortBroadcast() {
        mAbortBroadcast = true;
    }
        public final void clearAbortBroadcast() {
        mAbortBroadcast = false;
    }
        public final void finish() {
        if (mFinished) {
            throw new IllegalStateException("Broadcast already finished");
        }
        mFinished = true;
        if (mOnFinish != null) {
            mOnFinish.run();
        }
    }
        public final boolean getAbortBroadcast() {
        return mAbortBroadcast;
    }
        public final int getResultCode() {
        return mResultCode;
    }
        public final String getResultData() {
        return mResultData;
    }
        public final android.os.Bundle getResultExtras(boolean p0) {
        if (p0 && mResultExtras == null) {
            mResultExtras = new android.os.Bundle();
        }
        return mResultExtras;
    }
        public final void setResult(int p0, String p1, android.os.Bundle p2) {
        mResultCode = p0;
        mResultData = p1;
        mResultExtras = p2;
    }
        public final void setResultCode(int p0) {
        mResultCode = p0;
    }
        public final void setResultData(String p0) {
        mResultData = p0;
    }
        public final void setResultExtras(android.os.Bundle p0) {
        mResultExtras = p0;
    }
    }
}
