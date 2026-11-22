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
    // Hidden members apps reach by reflection (pre-API 30 storage code paths).

    /** Hidden {@code getId()}: the primary emulated volume's id. */
    @droiduin.Internal
    public String getId() {
        return "emulated;0";
    }
    /** Hidden {@code getPath()}: the volume's mount point. */
    @droiduin.Internal
    public String getPath() {
        return mPath.getPath();
    }
    /** Hidden {@code getInternalPath()}: no FUSE layer here, so the mount point itself. */
    @droiduin.Internal
    public String getInternalPath() {
        return mPath.getPath();
    }
    /** Hidden {@code getPathFile()}. */
    @droiduin.Internal
    public java.io.File getPathFile() {
        return mPath;
    }
    /** Hidden {@code getUserLabel()}: the label of a removable volume; null for the primary. */
    @droiduin.Internal
    public String getUserLabel() {
        return null;
    }
    /** Hidden {@code allowMassStorage()}. */
    @droiduin.Internal
    public boolean allowMassStorage() {
        return false;
    }
    /** Hidden {@code getMaxFileSize()}: 0 is "no limit". */
    @droiduin.Internal
    public long getMaxFileSize() {
        return 0;
    }
    /** Hidden {@code isExternallyManaged()}. */
    @droiduin.Internal
    public boolean isExternallyManaged() {
        return false;
    }
    /** Hidden {@code getFatVolumeId()}: -1 when the volume is not FAT. */
    @droiduin.Internal
    public int getFatVolumeId() {
        return -1;
    }
    /** Hidden {@code getNormalizedUuid()}. */
    @droiduin.Internal
    public String getNormalizedUuid() {
        return null;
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
