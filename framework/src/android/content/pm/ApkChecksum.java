package android.content.pm;

/**
 * One checksum of an installed APK file, as {@link PackageManager#requestChecksums} hands
 * them out: the split it belongs to (null for the base APK), its {@link Checksum} type and
 * its value. Checksums here are always computed from the file on request, so none names an
 * installer or its certificate.
 */
public final class ApkChecksum implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.content.pm.ApkChecksum> CREATOR =
            new android.os.Parcelable.Creator<>() {
                @Override
                public ApkChecksum createFromParcel(android.os.Parcel in) {
                    return new ApkChecksum(in.readString(), in.readInt(), in.createByteArray());
                }

                @Override
                public ApkChecksum[] newArray(int size) {
                    return new ApkChecksum[size];
                }
            };

    private final String mSplitName;
    private final int mType;
    private final byte[] mValue;

    @droiduin.Internal
    public ApkChecksum(String splitName, int type, byte[] value) {
        mSplitName = splitName;
        mType = type;
        mValue = value;
    }
    public int describeContents() {
        return 0;
    }
    public java.security.cert.Certificate getInstallerCertificate() throws java.security.cert.CertificateException {
        return null;
    }
    public String getInstallerPackageName() {
        return null;
    }
    public String getSplitName() {
        return mSplitName;
    }
    public int getType() {
        return mType;
    }
    public byte[] getValue() {
        return mValue;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeString(mSplitName);
        p0.writeInt(mType);
        p0.writeByteArray(mValue);
    }
}
