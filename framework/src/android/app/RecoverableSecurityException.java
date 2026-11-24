package android.app;

/**
 * A security exception the user could resolve: a message and the action that would ask
 * them. The media provider throws it for another app's item; its action comes back
 * cancelled (see {@code droiduin.app.MediaProvider}).
 */
public final class RecoverableSecurityException extends java.lang.SecurityException implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.app.RecoverableSecurityException> CREATOR =
            new android.os.Parcelable.Creator<>() {
                @Override
                public RecoverableSecurityException createFromParcel(android.os.Parcel in) {
                    String message = in.readString();
                    CharSequence userMessage = in.readCharSequence();
                    RemoteAction action = RemoteAction.CREATOR.createFromParcel(in);
                    return new RecoverableSecurityException(new SecurityException(message),
                            userMessage, action);
                }

                @Override
                public RecoverableSecurityException[] newArray(int size) {
                    return new RecoverableSecurityException[size];
                }
            };

    private final CharSequence mUserMessage;
    private final RemoteAction mUserAction;

    public RecoverableSecurityException(Throwable p0, CharSequence p1, android.app.RemoteAction p2) {
        super(p0.getMessage());
        mUserMessage = java.util.Objects.requireNonNull(p1);
        mUserAction = java.util.Objects.requireNonNull(p2);
    }
    public int describeContents() {
        return 0;
    }
    public android.app.RemoteAction getUserAction() {
        return mUserAction;
    }
    public CharSequence getUserMessage() {
        return mUserMessage;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeString(getMessage());
        p0.writeCharSequence(mUserMessage);
        mUserAction.writeToParcel(p0, p1);
    }
}
