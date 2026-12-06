package android.content;

/**
 * Who an access is attributed to: a uid, pid, package, attribution tag and device, optionally
 * chained to the next app in a proxy chain. There is no permission service to register sources
 * with, so a source is only data here: {@link #isTrusted} holds for the process's own sources
 * and {@link #checkCallingUid} for this process's uid, the only caller there is. Parcels as
 * uid, pid, device id, package, tag, then a present flag and the next source.
 */
public final class AttributionSource implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.content.AttributionSource> CREATOR =
            new android.os.Parcelable.Creator<>() {
                @Override
                public AttributionSource createFromParcel(android.os.Parcel in) {
                    return read(in);
                }
                @Override
                public AttributionSource[] newArray(int size) {
                    return new AttributionSource[size];
                }
            };

    private final int mUid;
    private final int mPid;
    private final int mDeviceId;
    private final String mPackageName;
    private final String mAttributionTag;
    private final AttributionSource mNext;

    AttributionSource(int uid, int pid, int deviceId, String packageName, String attributionTag,
            AttributionSource next) {
        mUid = uid;
        mPid = pid;
        mDeviceId = deviceId;
        mPackageName = packageName;
        mAttributionTag = attributionTag;
        mNext = next;
    }

    /** AOSP's hidden constructor: no pid, the default device. Not public API. */
    @droiduin.Internal
    public AttributionSource(int uid, String packageName, String attributionTag) {
        this(uid, android.os.Process.INVALID_PID, Context.DEVICE_ID_DEFAULT, packageName,
                attributionTag, null);
    }

    AttributionSource() {
        this(android.os.Process.INVALID_UID, android.os.Process.INVALID_PID,
                Context.DEVICE_ID_DEFAULT, null, null, null);
    }

    /** This process's source for the given package and tag. */
    static AttributionSource of(String packageName, String attributionTag) {
        return new AttributionSource(android.os.Process.myUid(), android.os.Process.myPid(),
                Context.DEVICE_ID_DEFAULT, packageName, attributionTag, null);
    }

    private static AttributionSource read(android.os.Parcel in) {
        int uid = in.readInt();
        int pid = in.readInt();
        int deviceId = in.readInt();
        String pkg = in.readString();
        String tag = in.readString();
        AttributionSource next = in.readInt() != 0 ? read(in) : null;
        return new AttributionSource(uid, pid, deviceId, pkg, tag, next);
    }

    /** True when the source's uid is this process's (every binder caller is this process). */
    public boolean checkCallingUid() {
        return mUid == android.os.Process.myUid();
    }
    public int describeContents() {
        return 0;
    }
    public void enforceCallingUid() {
        if (!checkCallingUid()) {
            throw new SecurityException("Calling uid " + android.os.Process.myUid()
                    + " doesn't match source uid " + mUid);
        }
    }
    public String getAttributionTag() {
        return mAttributionTag;
    }
    public int getDeviceId() {
        return mDeviceId;
    }
    public android.content.AttributionSource getNext() {
        return mNext;
    }
    public String getPackageName() {
        return mPackageName;
    }
    public int getPid() {
        return mPid;
    }
    public int getUid() {
        return mUid;
    }
    /** True for this process's own sources: no other app registers sources here. */
    public boolean isTrusted(android.content.Context p0) {
        return checkCallingUid();
    }
    /** The running application's source; an empty one before it is attached. */
    public static android.content.AttributionSource myAttributionSource() {
        String pkg = android.app.ActivityThread.currentPackageName();
        return pkg != null ? of(pkg, null) : new AttributionSource();
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeInt(mUid);
        p0.writeInt(mPid);
        p0.writeInt(mDeviceId);
        p0.writeString(mPackageName);
        p0.writeString(mAttributionTag);
        p0.writeInt(mNext != null ? 1 : 0);
        if (mNext != null) mNext.writeToParcel(p0, p1);
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof AttributionSource s)) return false;
        return mUid == s.mUid && mPid == s.mPid && mDeviceId == s.mDeviceId
                && java.util.Objects.equals(mPackageName, s.mPackageName)
                && java.util.Objects.equals(mAttributionTag, s.mAttributionTag)
                && java.util.Objects.equals(mNext, s.mNext);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(mUid, mPid, mDeviceId, mPackageName, mAttributionTag, mNext);
    }

    @Override
    public String toString() {
        return "AttributionSource { uid = " + mUid + ", packageName = " + mPackageName
                + ", attributionTag = " + mAttributionTag + ", next = " + mNext + " }";
    }

    public static final class Builder {
        private int mUid;
        private int mPid = android.os.Process.INVALID_PID;
        private int mDeviceId = Context.DEVICE_ID_DEFAULT;
        private String mPackageName;
        private String mAttributionTag;
        private AttributionSource mNext;
        private boolean mBuilt;

        public Builder(int p0) {
            mUid = p0;
        }
        public Builder(android.content.AttributionSource p0) {
            mUid = p0.mUid;
            mPid = p0.mPid;
            mDeviceId = p0.mDeviceId;
            mPackageName = p0.mPackageName;
            mAttributionTag = p0.mAttributionTag;
            mNext = p0.mNext;
        }
        public android.content.AttributionSource build() {
            if (mBuilt) throw new IllegalStateException("This Builder should not be reused.");
            mBuilt = true;
            return new AttributionSource(mUid, mPid, mDeviceId, mPackageName, mAttributionTag,
                    mNext);
        }
        public android.content.AttributionSource.Builder setAttributionTag(String p0) {
            mAttributionTag = p0;
            return this;
        }
        public android.content.AttributionSource.Builder setDeviceId(int p0) {
            mDeviceId = p0;
            return this;
        }
        public android.content.AttributionSource.Builder setNext(android.content.AttributionSource p0) {
            mNext = p0;
            return this;
        }
        public android.content.AttributionSource.Builder setNextAttributionSource(android.content.AttributionSource p0) {
            mNext = p0;
            return this;
        }
        public android.content.AttributionSource.Builder setPackageName(String p0) {
            mPackageName = p0;
            return this;
        }
        public android.content.AttributionSource.Builder setPid(int p0) {
            mPid = p0;
            return this;
        }
    }
}
