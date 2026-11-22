package android.os;

import java.io.IOException;
import java.nio.file.FileStore;
import java.nio.file.Files;

/**
 * Space on the file system holding a path, from the host's statvfs (through the JDK's
 * {@link FileStore}). Android paths ({@code /data}, {@code /storage/emulated/0}) are the
 * prefix's directories ({@link Environment#hostPath}). Free blocks count all free space;
 * available ones only what an unprivileged user may use.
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
            final FileStore store = Files.getFileStore(Environment.hostPath(path).toPath());
            final long blockSize = store.getBlockSize();
            mBlockSize = blockSize > 0 ? blockSize : 4096;
            mTotalBytes = store.getTotalSpace();
            mFreeBytes = store.getUnallocatedSpace();
            mAvailableBytes = store.getUsableSpace();
        } catch (IOException | RuntimeException e) {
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
