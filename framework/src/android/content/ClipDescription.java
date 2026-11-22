package android.content;

/** The label and MIME types of a {@link ClipData}. Text classification never runs. */
public class ClipDescription implements android.os.Parcelable {
    public static final int CLASSIFICATION_COMPLETE = 3;
    public static final int CLASSIFICATION_NOT_COMPLETE = 1;
    public static final int CLASSIFICATION_NOT_PERFORMED = 2;
    public static final android.os.Parcelable.Creator<android.content.ClipDescription> CREATOR =
            new android.os.Parcelable.Creator<ClipDescription>() {
                @Override
                public ClipDescription createFromParcel(android.os.Parcel in) {
                    ClipDescription d = new ClipDescription(
                            android.text.TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(in),
                            in.createStringArray());
                    d.mExtras = in.readPersistableBundle();
                    d.mTimestamp = in.readLong();
                    return d;
                }

                @Override
                public ClipDescription[] newArray(int size) {
                    return new ClipDescription[size];
                }
            };
    public static final String EXTRA_IS_REMOTE_DEVICE = "android.content.extra.IS_REMOTE_DEVICE";
    public static final String EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE";
    public static final String MIMETYPE_TEXT_HTML = "text/html";
    public static final String MIMETYPE_TEXT_INTENT = "text/vnd.android.intent";
    public static final String MIMETYPE_TEXT_PLAIN = "text/plain";
    public static final String MIMETYPE_TEXT_URILIST = "text/uri-list";
    public static final String MIMETYPE_UNKNOWN = "application/octet-stream";

    private final CharSequence mLabel;
    private final String[] mMimeTypes;
    private android.os.PersistableBundle mExtras;
    private long mTimestamp;

    public ClipDescription(CharSequence p0, String[] p1) {
        if (p1 == null) {
            throw new NullPointerException("mimeTypes is null");
        }
        mLabel = p0;
        mMimeTypes = p1.clone();
    }
    public ClipDescription(android.content.ClipDescription p0) {
        mLabel = p0.mLabel;
        mMimeTypes = p0.mMimeTypes.clone();
        mExtras = p0.mExtras;
        mTimestamp = p0.mTimestamp;
    }
    /** AOSP: {@code concreteType} matches {@code desiredType}, which may end in {@code /*}. */
    public static boolean compareMimeTypes(String p0, String p1) {
        final int typeLength = p1.length();
        if (typeLength == 3 && p1.equals("*/*")) {
            return true;
        }
        final int slashpos = p1.indexOf('/');
        if (slashpos > 0) {
            if (typeLength == slashpos + 2 && p1.charAt(slashpos + 1) == '*') {
                return p1.regionMatches(0, p0, 0, slashpos + 1);
            } else if (p1.equals(p0)) {
                return true;
            }
        }
        return false;
    }
    public int describeContents() {
        return 0;
    }
    public String[] filterMimeTypes(String p0) {
        java.util.ArrayList<String> array = new java.util.ArrayList<>();
        for (String m : mMimeTypes) {
            if (compareMimeTypes(m, p0)) {
                array.add(m);
            }
        }
        return array.isEmpty() ? null : array.toArray(new String[0]);
    }
    public int getClassificationStatus() {
        return CLASSIFICATION_NOT_PERFORMED;
    }
    public float getConfidenceScore(String p0) {
        throw new IllegalStateException("getConfidenceScore() invoked before classification "
                + "completed");
    }
    public android.os.PersistableBundle getExtras() {
        return mExtras;
    }
    public CharSequence getLabel() {
        return mLabel;
    }
    public String getMimeType(int p0) {
        return mMimeTypes[p0];
    }
    public int getMimeTypeCount() {
        return mMimeTypes.length;
    }
    public long getTimestamp() {
        return mTimestamp;
    }
    public boolean hasMimeType(String p0) {
        for (String m : mMimeTypes) {
            if (compareMimeTypes(m, p0)) {
                return true;
            }
        }
        return false;
    }
    public boolean isStyledText() {
        return false;
    }
    public void setExtras(android.os.PersistableBundle p0) {
        mExtras = new android.os.PersistableBundle(p0);
    }
    /** Stamped by the clipboard when the clip becomes the primary clip. */
    void setTimestamp(long timestamp) {
        mTimestamp = timestamp;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        android.text.TextUtils.writeToParcel(mLabel, p0, p1);
        p0.writeStringArray(mMimeTypes);
        p0.writePersistableBundle(mExtras);
        p0.writeLong(mTimestamp);
    }
}
