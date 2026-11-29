package android.content;

/**
 * A {@link android.app.PendingIntent}'s sending side ({@link
 * android.app.PendingIntent#getIntentSender}): sending it sends the PendingIntent, with the
 * fill-in intent, code and finish callback given here. Only the app's own PendingIntents
 * exist, so this is the app's own too.
 */
public class IntentSender implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.content.IntentSender> CREATOR = null;
    private final android.app.PendingIntent mTarget;

    /** The sender of {@code target}. */
    @droiduin.Internal
    public IntentSender(android.app.PendingIntent target) {
        mTarget = target;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof IntentSender other && mTarget.equals(other.mTarget);
    }

    @Override
    public int hashCode() {
        return mTarget.hashCode();
    }

    @Override
    public String toString() {
        return "IntentSender{" + mTarget + "}";
    }
    public int describeContents() {
        return 0;
    }
    public String getCreatorPackage() {
        return mTarget.getCreatorPackage();
    }
    public int getCreatorUid() {
        return mTarget.getCreatorUid();
    }
    public android.os.UserHandle getCreatorUserHandle() {
        return mTarget.getCreatorUserHandle();
    }
    @Deprecated public String getTargetPackage() {
        return mTarget.getCreatorPackage();
    }
    public static android.content.IntentSender readIntentSenderOrNullFromParcel(android.os.Parcel p0) {
        throw new droiduin.NotImplemented("android.content.IntentSender#readIntentSenderOrNullFromParcel(android.os.Parcel)");
    }
    public void sendIntent(android.content.Context p0, int p1, android.content.Intent p2, android.content.IntentSender.OnFinished p3, android.os.Handler p4) throws android.content.IntentSender.SendIntentException {
        sendIntent(p0, p1, p2, p3, p4, null);
    }
    public void sendIntent(android.content.Context p0, int p1, android.content.Intent p2, android.content.IntentSender.OnFinished p3, android.os.Handler p4, String p5) throws android.content.IntentSender.SendIntentException {
        android.app.PendingIntent.OnFinished finished = p3 == null ? null
                : (pending, intent, code, data, extras) ->
                        p3.onSendFinished(this, intent, code, data, extras);
        try {
            mTarget.send(p0, p1, p2, finished, p4, p5);
        } catch (android.app.PendingIntent.CanceledException e) {
            throw new SendIntentException(e);
        }
    }
    public void sendIntent(android.content.Context p0, int p1, android.content.Intent p2, String p3, android.os.Bundle p4, java.util.concurrent.Executor p5, android.content.IntentSender.OnFinished p6) throws android.content.IntentSender.SendIntentException {
        android.os.Handler handler = null;
        if (p5 != null && p6 != null) {
            OnFinished done = p6;
            p6 = (sender, intent, code, data, extras) ->
                    p5.execute(() -> done.onSendFinished(sender, intent, code, data, extras));
        }
        sendIntent(p0, p1, p2, p6, handler, p3);
    }
    /** {@code Activity.startIntentSenderForResult}: see {@link android.app.PendingIntent#sendForResult}. */
    @droiduin.Internal
    public void sendForResult(android.app.Activity resultTo, int requestCode,
            android.content.Intent fillIn, int flagsMask, int flagsValues)
            throws SendIntentException {
        try {
            mTarget.sendForResult(resultTo, requestCode, fillIn, flagsMask, flagsValues);
        } catch (android.app.PendingIntent.CanceledException e) {
            throw new SendIntentException(e);
        }
    }
    /** See {@link android.app.PendingIntent#startForCallback}. */
    @droiduin.Internal
    public boolean startForCallback(android.content.Intent fillIn,
            java.util.function.BiConsumer<Integer, android.content.Intent> result) {
        return mTarget.startForCallback(fillIn, result);
    }
    public static void writeIntentSenderOrNullToParcel(android.content.IntentSender p0, android.os.Parcel p1) {
        throw new droiduin.NotImplemented("android.content.IntentSender#writeIntentSenderOrNullToParcel(android.content.IntentSender,android.os.Parcel)");
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.content.IntentSender#writeToParcel(android.os.Parcel,int)");
    }
    public static interface OnFinished {
        public void onSendFinished(android.content.IntentSender p0, android.content.Intent p1, int p2, String p3, android.os.Bundle p4);
    }
    public static class SendIntentException extends android.util.AndroidException {
        public SendIntentException() {
            super();
        }
        public SendIntentException(String p0) {
            super(p0);
        }
        public SendIntentException(Exception p0) {
            super(p0);
        }
    }
}
