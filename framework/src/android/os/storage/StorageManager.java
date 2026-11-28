package android.os.storage;

/**
 * The prefix's storage: one volume, the primary external storage
 * ({@code /storage/emulated/0}, backed by the prefix's {@code data/media}, emulated on the
 * internal storage, never removed), and the internal storage
 * ({@link #UUID_DEFAULT}) holding every path of the prefix. Space figures come from the host
 * filesystem the prefix lives on. OBBs are not supported.
 */
public class StorageManager {
    public static final String ACTION_CLEAR_APP_CACHE = "android.os.storage.action.CLEAR_APP_CACHE";
    public static final String ACTION_MANAGE_STORAGE = "android.os.storage.action.MANAGE_STORAGE";
    public static final String EXTRA_REQUESTED_BYTES = "android.os.storage.extra.REQUESTED_BYTES";
    public static final String EXTRA_UUID = "android.os.storage.extra.UUID";
    public static final java.util.UUID UUID_DEFAULT =
            java.util.UUID.fromString("41217664-9172-527a-b3d5-edabb50a7d69");

    private static final StorageManager INSTANCE = new StorageManager();

    StorageManager() {
    }

    /** The process-wide instance behind {@code Context.STORAGE_SERVICE}. */
    @droiduin.Internal
    public static StorageManager get() {
        return INSTANCE;
    }

    public void allocateBytes(java.util.UUID p0, long p1) throws java.io.IOException {
        if (p1 > getAllocatableBytes(p0)) {
            throw new java.io.IOException("Failed to allocate " + p1 + " bytes");
        }
    }
    public void allocateBytes(java.io.FileDescriptor p0, long p1) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.os.storage.StorageManager#allocateBytes(java.io.FileDescriptor,long)");
    }
    public long getAllocatableBytes(java.util.UUID p0) throws java.io.IOException {
        return internal(p0).getUsableSpace();
    }
    /**
     * A tenth of the free space: Android derives the quota from usage statistics there are
     * none of here.
     */
    public long getCacheQuotaBytes(java.util.UUID p0) throws java.io.IOException {
        return internal(p0).getUsableSpace() / 10;
    }
    public long getCacheSizeBytes(java.util.UUID p0) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.os.storage.StorageManager#getCacheSizeBytes(java.util.UUID)");
    }
    public android.app.PendingIntent getManageSpaceActivityIntent(String p0, int p1) {
        throw new droiduin.NotImplemented("android.os.storage.StorageManager#getManageSpaceActivityIntent(java.lang.String,int)");
    }
    public String getMountedObbPath(String p0) {
        return null;
    }
    public android.os.storage.StorageVolume getPrimaryStorageVolume() {
        return new StorageVolume(android.os.Environment.getExternalStorageDirectory());
    }
    public java.util.List<android.os.storage.StorageVolume> getRecentStorageVolumes() {
        return getStorageVolumes();
    }
    public android.os.storage.StorageVolume getStorageVolume(java.io.File p0) {
        StorageVolume primary = getPrimaryStorageVolume();
        return android.os.Environment.MEDIA_MOUNTED.equals(android.os.Environment.getExternalStorageState(p0))
                ? primary : null;
    }
    public android.os.storage.StorageVolume getStorageVolume(android.net.Uri p0) {
        java.util.List<String> segments = p0.getPathSegments();
        String volume = segments.isEmpty() ? null : segments.get(0);
        if ("external".equals(volume) || "external_primary".equals(volume)) {
            return getPrimaryStorageVolume();
        }
        throw new IllegalStateException("Unknown volume for " + p0);
    }
    // Hidden members apps reach by reflection.

    /** Hidden {@code getVolumeList()}: the primary volume only. */
    @droiduin.Internal
    public StorageVolume[] getVolumeList() {
        return new StorageVolume[] {getPrimaryStorageVolume()};
    }
    /** Hidden static {@code getVolumeList(userId, flags)}: the flags select nothing extra here. */
    @droiduin.Internal
    public static StorageVolume[] getVolumeList(int userId, int flags) {
        return INSTANCE.getVolumeList();
    }
    /** Hidden {@code getVolumePaths()}. */
    @droiduin.Internal
    public String[] getVolumePaths() {
        return new String[] {getPrimaryStorageVolume().getPath()};
    }
    /** Hidden {@code getVolumeState(mountPoint)}. */
    @droiduin.Internal
    public String getVolumeState(String mountPoint) {
        StorageVolume vol = getStorageVolume(new java.io.File(mountPoint));
        return vol != null ? vol.getState() : android.os.Environment.MEDIA_UNKNOWN;
    }
    /** Hidden {@code getPrimaryVolume()}. */
    @droiduin.Internal
    public StorageVolume getPrimaryVolume() {
        return getPrimaryStorageVolume();
    }
    /** Hidden {@code getPrimaryStorageSize()}: the size of the filesystem holding the prefix. */
    @droiduin.Internal
    public long getPrimaryStorageSize() {
        return android.os.Environment.getDataDirectory().getTotalSpace();
    }
    public java.util.List<android.os.storage.StorageVolume> getStorageVolumes() {
        return java.util.List.of(getPrimaryStorageVolume());
    }
    public java.util.List<android.os.storage.StorageVolume> getStorageVolumesIncludingSharedProfiles() {
        return getStorageVolumes();
    }
    /** The internal storage's for paths under {@code /data} and in the external storage. */
    public java.util.UUID getUuidForPath(java.io.File p0) throws java.io.IOException {
        if (!android.os.Environment.isExternal(p0) && !p0.getCanonicalFile().toPath().startsWith(
                android.os.Environment.getDataDirectory().getCanonicalFile().toPath())) {
            throw new java.io.FileNotFoundException("Failed to find a storage device for " + p0);
        }
        return UUID_DEFAULT;
    }
    public boolean isAllocationSupported(java.io.FileDescriptor p0) {
        return false;
    }
    public boolean isCacheBehaviorGroup(java.io.File p0) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.os.storage.StorageManager#isCacheBehaviorGroup(java.io.File)");
    }
    public boolean isCacheBehaviorTombstone(java.io.File p0) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.os.storage.StorageManager#isCacheBehaviorTombstone(java.io.File)");
    }
    public boolean isCheckpointSupported() {
        return false;
    }
    public boolean isEncrypted(java.io.File p0) {
        return false;
    }
    public boolean isObbMounted(String p0) {
        return false;
    }
    public boolean mountObb(String p0, String p1, android.os.storage.OnObbStateChangeListener p2) {
        throw new droiduin.NotImplemented("android.os.storage.StorageManager#mountObb(java.lang.String,java.lang.String,android.os.storage.OnObbStateChangeListener)");
    }
    public android.os.ParcelFileDescriptor openProxyFileDescriptor(int p0, android.os.ProxyFileDescriptorCallback p1, android.os.Handler p2) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.os.storage.StorageManager#openProxyFileDescriptor(int,android.os.ProxyFileDescriptorCallback,android.os.Handler)");
    }
    /** The one volume never changes state, so callbacks are never called. */
    public void registerStorageVolumeCallback(java.util.concurrent.Executor p0, android.os.storage.StorageManager.StorageVolumeCallback p1) {
    }
    public void setCacheBehaviorGroup(java.io.File p0, boolean p1) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.os.storage.StorageManager#setCacheBehaviorGroup(java.io.File,boolean)");
    }
    public void setCacheBehaviorTombstone(java.io.File p0, boolean p1) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.os.storage.StorageManager#setCacheBehaviorTombstone(java.io.File,boolean)");
    }
    public boolean unmountObb(String p0, boolean p1, android.os.storage.OnObbStateChangeListener p2) {
        throw new droiduin.NotImplemented("android.os.storage.StorageManager#unmountObb(java.lang.String,boolean,android.os.storage.OnObbStateChangeListener)");
    }
    public void unregisterStorageVolumeCallback(android.os.storage.StorageManager.StorageVolumeCallback p0) {
    }

    /** The internal storage's root; {@code uuid} must be {@link #UUID_DEFAULT}. */
    private static java.io.File internal(java.util.UUID uuid) throws java.io.IOException {
        if (!UUID_DEFAULT.equals(uuid)) {
            throw new java.io.FileNotFoundException("Failed to find storage device for " + uuid);
        }
        return android.os.Environment.getDataDirectory();
    }

    public static class StorageVolumeCallback {
        public StorageVolumeCallback() {
        }
        public void onStateChanged(android.os.storage.StorageVolume p0) {
        }
    }
}
