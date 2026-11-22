package android.os.storage;

/**
 * A storage volume; here only the primary external storage exists: emulated, not removable,
 * always mounted, with no UUID of its own.
 */
public final class StorageVolume implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.os.storage.StorageVolume> CREATOR =
            new android.os.Parcelable.Creator<>() {
                @Override
                public StorageVolume createFromParcel(android.os.Parcel in) {
                    return new StorageVolume(new java.io.File(in.readString()));
                }
                @Override
                public StorageVolume[] newArray(int size) {
                    return new StorageVolume[size];
                }
            };
    public static final String EXTRA_STORAGE_VOLUME = "android.os.storage.extra.STORAGE_VOLUME";

    private final java.io.File mPath;

    StorageVolume() {
        this(android.os.Environment.getExternalStorageDirectory());
    }
    StorageVolume(java.io.File path) {
        mPath = path;
    }
    @Deprecated public android.content.Intent createAccessIntent(String p0) {
        throw new droiduin.NotImplemented("android.os.storage.StorageVolume#createAccessIntent(java.lang.String)");
    }
    public android.content.Intent createOpenDocumentTreeIntent() {
        return new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT_TREE)
                .putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI,
                        android.provider.DocumentsContract.buildRootUri(
                                "com.android.externalstorage.documents", "primary"))
                .putExtra("android.provider.extra.SHOW_ADVANCED", true);
    }
    public int describeContents() {
        return 0;
    }
    public String getDescription(android.content.Context p0) {
        return "Internal shared storage";
    }
    public java.io.File getDirectory() {
        return mPath;
    }
    public String getMediaStoreVolumeName() {
        return android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY;
    }
    public android.os.UserHandle getOwner() {
        return android.os.Process.myUserHandle();
    }
    public String getState() {
        return android.os.Environment.MEDIA_MOUNTED;
    }
    public java.util.UUID getStorageUuid() {
        return StorageManager.UUID_DEFAULT;
    }
    public String getUuid() {
        return null;
    }
    public boolean isEmulated() {
        return true;
    }
    public boolean isPrimary() {
        return true;
    }
    public boolean isRemovable() {
        return false;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeString(mPath.getPath());
    }
    @Override
    public boolean equals(Object o) {
        return o instanceof StorageVolume v && mPath.equals(v.mPath);
    }
    @Override
    public int hashCode() {
        return mPath.hashCode();
    }
    @Override
    public String toString() {
        return "StorageVolume: Internal shared storage";
    }
}
