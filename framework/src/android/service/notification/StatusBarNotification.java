package android.service.notification;

/** A posted notification as {@code NotificationManager.getActiveNotifications} reports it. */
public class StatusBarNotification implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.service.notification.StatusBarNotification> CREATOR = null;
    private final String mPkg;
    private final String mOpPkg;
    private final int mId;
    private final String mTag;
    private final int mUid;
    private final android.app.Notification mNotification;
    private final android.os.UserHandle mUser;
    private final long mPostTime;
    private String mOverrideGroupKey;
    @Deprecated public StatusBarNotification(String p0, String p1, int p2, String p3, int p4, int p5, int p6, android.app.Notification p7, android.os.UserHandle p8, long p9) {
        mPkg = p0;
        mOpPkg = p1;
        mId = p2;
        mTag = p3;
        mUid = p4;
        mNotification = p7;
        mUser = p8;
        mPostTime = p9;
    }
    public StatusBarNotification(android.os.Parcel p0) {
        throw new droiduin.NotImplemented("android.service.notification.StatusBarNotification#<init>(android.os.Parcel)");
    }
    public android.service.notification.StatusBarNotification clone() {
        StatusBarNotification s = new StatusBarNotification(mPkg, mOpPkg, mId, mTag, mUid, 0, 0,
                mNotification.clone(), mUser, mPostTime);
        s.mOverrideGroupKey = mOverrideGroupKey;
        return s;
    }
    public int describeContents() {
        return 0;
    }
    public String getGroupKey() {
        String group = mOverrideGroupKey != null ? mOverrideGroupKey : mNotification.getGroup();
        return "0|" + mPkg + "|" + (group != null ? "g:" + group : "p:" + mId + (mTag == null ? "" : ":" + mTag));
    }
    public int getId() {
        return mId;
    }
    public String getKey() {
        return "0|" + mPkg + "|" + mId + "|" + mTag + "|" + mUid;
    }
    public android.app.Notification getNotification() {
        return mNotification;
    }
    public String getOpPkg() {
        return mOpPkg;
    }
    public String getOverrideGroupKey() {
        return mOverrideGroupKey;
    }
    public String getPackageName() {
        return mPkg;
    }
    public long getPostTime() {
        return mPostTime;
    }
    public String getTag() {
        return mTag;
    }
    public int getUid() {
        return mUid;
    }
    public android.os.UserHandle getUser() {
        return mUser;
    }
    @Deprecated public int getUserId() {
        return 0;
    }
    public boolean isAppGroup() {
        return mNotification.getGroup() != null || mNotification.getSortKey() != null;
    }
    public boolean isClearable() {
        return (mNotification.flags & (android.app.Notification.FLAG_ONGOING_EVENT
                | android.app.Notification.FLAG_NO_CLEAR)) == 0;
    }
    public boolean isGroup() {
        return mOverrideGroupKey != null || mNotification.getGroup() != null;
    }
    public boolean isOngoing() {
        return (mNotification.flags & android.app.Notification.FLAG_ONGOING_EVENT) != 0;
    }
    public void setOverrideGroupKey(String p0) {
        mOverrideGroupKey = p0;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.service.notification.StatusBarNotification#writeToParcel(android.os.Parcel,int)");
    }
}
