package android.os;

import android.system.ErrnoException;
import android.system.Os;
import android.system.StructStatVfs;

/**
 * Space on the file system holding a path, from the host's statvfs, as Android's own (not
 * the JDK's {@code FileStore}, which looks the path's mount up in the process's mount list:
 * a sandboxed app's is empty). Android paths ({@code /data}, {@code /storage/emulated/0})
 * are the prefix's directories ({@code Os} maps them). As on Android, a path that can't be
 * statted (the empty one too) is an {@code IllegalArgumentException}, a null one a
 * {@code NullPointerException}. Free blocks count all free
 * space; available ones only what an unprivileged user may use.
 */
public class StatFs {
    private long mBlockSize;
    private long mTotalBytes;
    private long mFreeBytes;
    private long mAvailableBytes;

    /** @throws IllegalArgumentException if {@code path} can't be statted */
    public StatFs(String path) {
        restat(path);
    }

    public void restat(String path) {
        try {
            final StructStatVfs stat = Os.statvfs(path);
            mBlockSize = stat.f_frsize > 0 ? stat.f_frsize : 4096;
            mTotalBytes = stat.f_blocks * mBlockSize;
            mFreeBytes = stat.f_bfree * mBlockSize;
            mAvailableBytes = stat.f_bavail * mBlockSize;
        } catch (ErrnoException e) {
            throw new IllegalArgumentException("Invalid path: " + path, e);
        }
    }

    @Deprecated
    public int getBlockSize() {
        return (int) mBlockSize;
    }

    public long getBlockSizeLong() {
        return mBlockSize;
    }

    @Deprecated
    public int getBlockCount() {
        return (int) getBlockCountLong();
    }

    public long getBlockCountLong() {
        return mTotalBytes / mBlockSize;
    }

    @Deprecated
    public int getFreeBlocks() {
        return (int) getFreeBlocksLong();
    }

    public long getFreeBlocksLong() {
        return mFreeBytes / mBlockSize;
    }

    public long getFreeBytes() {
        return mFreeBytes;
    }

    @Deprecated
    public int getAvailableBlocks() {
        return (int) getAvailableBlocksLong();
    }

    public long getAvailableBlocksLong() {
        return mAvailableBytes / mBlockSize;
    }

    public long getAvailableBytes() {
        return mAvailableBytes;
    }

    public long getTotalBytes() {
        return mTotalBytes;
    }
}
