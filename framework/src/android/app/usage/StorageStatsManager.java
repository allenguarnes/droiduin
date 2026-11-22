package android.app.usage;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.storage.StorageManager;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;

/**
 * Storage statistics of the prefix's one internal volume ({@link StorageManager#UUID_DEFAULT}),
 * from the host filesystem: totals from the filesystem the prefix lives on, an app's use by
 * walking its APK and data directories. Only the calling app's package is known. Per-user and
 * external media statistics are not implemented.
 */
public class StorageStatsManager {
    private final Context mContext;

    StorageStatsManager(Context context) {
        mContext = context;
    }

    /** The {@code Context.STORAGE_STATS_SERVICE} of {@code context}. */
    @droiduin.Internal
    public static StorageStatsManager create(Context context) {
        return new StorageStatsManager(context);
    }

    public long getFreeBytes(java.util.UUID p0) throws java.io.IOException {
        return volume(p0).getUsableSpace();
    }
    public long getTotalBytes(java.util.UUID p0) throws java.io.IOException {
        return volume(p0).getTotalSpace();
    }
    public android.app.usage.ExternalStorageStats queryExternalStatsForUser(java.util.UUID p0, android.os.UserHandle p1) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.app.usage.StorageStatsManager#queryExternalStatsForUser(java.util.UUID,android.os.UserHandle)");
    }
    public android.app.usage.StorageStats queryStatsForPackage(java.util.UUID p0, String p1, android.os.UserHandle p2) throws java.io.IOException, android.content.pm.PackageManager.NameNotFoundException {
        volume(p0);
        // Throws NameNotFoundException for any package but this app's.
        android.content.pm.ApplicationInfo app =
                mContext.getPackageManager().getApplicationInfo(p1, 0);
        return stats(app);
    }
    public android.app.usage.StorageStats queryStatsForUid(java.util.UUID p0, int p1) throws java.io.IOException {
        volume(p0);
        String[] packages = mContext.getPackageManager().getPackagesForUid(p1);
        if (packages == null) {
            throw new IOException("Unknown uid " + p1);
        }
        try {
            return stats(mContext.getPackageManager().getApplicationInfo(packages[0], 0));
        } catch (PackageManager.NameNotFoundException e) {
            throw new IOException(e);
        }
    }
    public android.app.usage.StorageStats queryStatsForUser(java.util.UUID p0, android.os.UserHandle p1) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.app.usage.StorageStatsManager#queryStatsForUser(java.util.UUID,android.os.UserHandle)");
    }

    /** The internal storage's root; {@code uuid} must be {@link StorageManager#UUID_DEFAULT}. */
    private static File volume(java.util.UUID uuid) throws IOException {
        if (!StorageManager.UUID_DEFAULT.equals(uuid)) {
            throw new java.io.FileNotFoundException("Failed to find storage device for " + uuid);
        }
        return android.os.Environment.getDataDirectory();
    }

    /** As AOSP: data bytes include the cache, internal and external. */
    private StorageStats stats(android.content.pm.ApplicationInfo app) throws IOException {
        long code = size(new File(app.sourceDir));
        long cache = size(mContext.getCacheDir()) + size(mContext.getCodeCacheDir());
        File externalCache = mContext.getExternalCacheDir();
        long externalCacheBytes = size(externalCache);
        long data = size(mContext.getDataDir()) + size(externalCache.getParentFile());
        return new StorageStats(code, data, cache + externalCacheBytes, externalCacheBytes);
    }

    /** Bytes of the regular files under {@code root} (symbolic links not followed). */
    private static long size(File root) throws IOException {
        if (!root.exists()) {
            return 0;
        }
        long[] total = {0};
        Files.walkFileTree(root.toPath(), new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (attrs.isRegularFile()) {
                    total[0] += attrs.size();
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException e) {
                return FileVisitResult.CONTINUE;
            }
        });
        return total[0];
    }
}
