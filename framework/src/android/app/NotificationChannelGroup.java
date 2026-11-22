package android.app;

/** A named group of notification channels; channels join it with {@code setGroup(id)}. */
public final class NotificationChannelGroup implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.app.NotificationChannelGroup> CREATOR = null;
    private final String mId;
    private CharSequence mName;
    private String mDescription;
    private java.util.List<NotificationChannel> mChannels = new java.util.ArrayList<>();
    public NotificationChannelGroup(String p0, CharSequence p1) {
        mId = p0;
        mName = p1;
    }
    public android.app.NotificationChannelGroup clone() {
        NotificationChannelGroup g = new NotificationChannelGroup(mId, mName);
        g.mDescription = mDescription;
        g.mChannels = new java.util.ArrayList<>(mChannels);
        return g;
    }
    public int describeContents() {
        return 0;
    }
    public java.util.List<android.app.NotificationChannel> getChannels() {
        return mChannels;
    }
    public String getDescription() {
        return mDescription;
    }
    public String getId() {
        return mId;
    }
    public CharSequence getName() {
        return mName;
    }
    public boolean isBlocked() {
        return false;
    }
    public void setDescription(String p0) {
        mDescription = p0;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.app.NotificationChannelGroup#writeToParcel(android.os.Parcel,int)");
    }

    /** A copy listing {@code channels}, as {@code NotificationManager} reports groups. */
    NotificationChannelGroup withChannels(java.util.List<NotificationChannel> channels) {
        NotificationChannelGroup g = clone();
        g.mChannels = channels;
        return g;
    }
}
