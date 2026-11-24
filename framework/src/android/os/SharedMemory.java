package android.os;

import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

/**
 * Shared memory on a Linux memfd (AOSP uses ashmem or a memfd too). Mappings are
 * {@link java.nio.MappedByteBuffer}s of the descriptor; {@link #unmap} leaves the pages to the
 * garbage collector, since the JDK cannot unmap a buffer safely, so a buffer used after unmap
 * keeps working instead of failing. A {@link Parcel} carries a dup of the descriptor.
 */
public final class SharedMemory implements java.io.Closeable, android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.os.SharedMemory> CREATOR =
            new Parcelable.Creator<SharedMemory>() {
                public SharedMemory createFromParcel(Parcel in) {
                    ParcelFileDescriptor pfd = in.readFileDescriptor();
                    return pfd != null ? fromFileDescriptor(pfd) : null;
                }
                public SharedMemory[] newArray(int size) {
                    return new SharedMemory[size];
                }
            };
    private static final int PROT_MASK = OsConstants.PROT_READ | OsConstants.PROT_WRITE
            | OsConstants.PROT_EXEC | OsConstants.PROT_NONE;

    private final ParcelFileDescriptor mFd;
    private final int mSize;
    private int mProtect = PROT_MASK;
    private boolean mClosed;

    private SharedMemory(ParcelFileDescriptor fd, int size) {
        mFd = fd;
        mSize = size;
    }
    SharedMemory() {
        throw new UnsupportedOperationException();
    }
    public void close() {
        synchronized (this) {
            if (mClosed) {
                return;
            }
            mClosed = true;
        }
        try {
            mFd.close();
        } catch (java.io.IOException ignored) {
        }
    }
    public static android.os.SharedMemory create(String p0, int p1) throws android.system.ErrnoException {
        if (p1 <= 0) {
            throw new IllegalArgumentException("Size must be greater than zero");
        }
        java.io.FileDescriptor fd = Os.memfd_create(p0 != null ? p0 : "", OsConstants.MFD_CLOEXEC);
        try {
            Os.ftruncate(fd, p1);
        } catch (ErrnoException e) {
            Os.close(fd);
            throw e;
        }
        return new SharedMemory(ParcelFileDescriptor.owning(fd), p1);
    }
    public int describeContents() {
        return CONTENTS_FILE_DESCRIPTOR;
    }
    public static android.os.SharedMemory fromFileDescriptor(android.os.ParcelFileDescriptor p0) {
        try {
            long size = Os.fstat(p0.getFileDescriptor()).st_size;
            if (size <= 0 || size > Integer.MAX_VALUE) {
                throw new IllegalArgumentException("FileDescriptor is not a valid ashmem fd");
            }
            return new SharedMemory(ParcelFileDescriptor.fromFd(p0.getFd()), (int) size);
        } catch (ErrnoException | java.io.IOException e) {
            throw new IllegalArgumentException("FileDescriptor is not a valid ashmem fd", e);
        }
    }
    public int getSize() {
        checkOpen();
        return mSize;
    }
    public java.nio.ByteBuffer map(int p0, int p1, int p2) throws android.system.ErrnoException {
        checkOpen();
        validateProt(p0);
        if (p1 < 0) {
            throw new IllegalArgumentException("Offset must be >= 0");
        }
        if (p2 <= 0) {
            throw new IllegalArgumentException("Length must be > 0");
        }
        if ((long) p1 + p2 > mSize) {
            throw new IllegalArgumentException("offset + length must not exceed getSize()");
        }
        if ((p0 & ~mProtect) != 0) {
            throw new ErrnoException("mmap", OsConstants.EPERM);
        }
        boolean write = (p0 & OsConstants.PROT_WRITE) != 0;
        try (java.io.RandomAccessFile file = new java.io.RandomAccessFile(
                "/proc/self/fd/" + mFd.getFd(), write ? "rw" : "r")) {
            return file.getChannel().map(write ? java.nio.channels.FileChannel.MapMode.READ_WRITE
                    : java.nio.channels.FileChannel.MapMode.READ_ONLY, p1, p2);
        } catch (java.io.IOException e) {
            throw new ErrnoException("mmap", OsConstants.EIO);
        }
    }
    public java.nio.ByteBuffer mapReadOnly() throws android.system.ErrnoException {
        return map(OsConstants.PROT_READ, 0, mSize);
    }
    public java.nio.ByteBuffer mapReadWrite() throws android.system.ErrnoException {
        return map(OsConstants.PROT_READ | OsConstants.PROT_WRITE, 0, mSize);
    }
    /** Narrows the protection of later mappings; adding one back fails, as with ashmem. */
    public boolean setProtect(int p0) {
        checkOpen();
        validateProt(p0);
        if ((p0 & ~mProtect) != 0) {
            return false;
        }
        mProtect = p0;
        return true;
    }
    /** The memfd (AOSP's hidden getFileDescriptor), for MemoryFile. */
    java.io.FileDescriptor getFileDescriptor() {
        return mFd.getFileDescriptor();
    }
    public static void unmap(java.nio.ByteBuffer p0) {
        if (!(p0 instanceof java.nio.MappedByteBuffer)) {
            throw new IllegalArgumentException(
                    "ByteBuffer wasn't created by #map(int, int, int); can't unmap");
        }
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        checkOpen();
        mFd.writeToParcel(p0, p1);
    }

    private void checkOpen() {
        if (mClosed) {
            throw new IllegalStateException("SharedMemory is closed");
        }
    }

    private static void validateProt(int prot) {
        if ((prot & ~PROT_MASK) != 0) {
            throw new IllegalArgumentException("Invalid prot value");
        }
    }
}
