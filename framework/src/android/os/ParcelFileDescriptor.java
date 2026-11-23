package android.os;

/**
 * A file descriptor an app hands around: here one backed by a {@link java.io.RandomAccessFile}
 * on a file ({@link #open}) or by a descriptor the app already has ({@link #dup}). There is no
 * binder, so nothing is parceled; pipes and sockets are not supported.
 */
public class ParcelFileDescriptor implements java.io.Closeable, android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.os.ParcelFileDescriptor> CREATOR = null;
    public static final int MODE_APPEND = 33554432;
    public static final int MODE_CREATE = 134217728;
    public static final int MODE_READ_ONLY = 268435456;
    public static final int MODE_READ_WRITE = 805306368;
    public static final int MODE_TRUNCATE = 67108864;
    @Deprecated public static final int MODE_WORLD_READABLE = 1;
    @Deprecated public static final int MODE_WORLD_WRITEABLE = 2;
    public static final int MODE_WRITE_ONLY = 536870912;
    public ParcelFileDescriptor(android.os.ParcelFileDescriptor p0) {
        mFd = p0.mFd;
        mOwner = p0.mOwner;
        mFile = p0.mFile;
    }
    public static android.os.ParcelFileDescriptor adoptFd(int p0) {
        java.io.FileDescriptor fd = new java.io.FileDescriptor();
        nSetFd(fd, p0);
        // A stream on the descriptor closes it with the ParcelFileDescriptor.
        return new ParcelFileDescriptor(fd, new java.io.FileInputStream(fd), null);
    }
    public boolean canDetectErrors() {
        return false;
    }
    public void checkError() throws java.io.IOException {
    }
    public void close() throws java.io.IOException {
        if (mOwner != null && !mDetached) {
            mOwner.close();
        }
    }
    public void closeWithError(String p0) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.os.ParcelFileDescriptor#closeWithError(java.lang.String)");
    }
    public static android.os.ParcelFileDescriptor[] createPipe() throws java.io.IOException {
        throw new droiduin.NotImplemented("android.os.ParcelFileDescriptor#createPipe()");
    }
    public static android.os.ParcelFileDescriptor[] createReliablePipe() throws java.io.IOException {
        throw new droiduin.NotImplemented("android.os.ParcelFileDescriptor#createReliablePipe()");
    }
    public static android.os.ParcelFileDescriptor[] createReliableSocketPair() throws java.io.IOException {
        throw new droiduin.NotImplemented("android.os.ParcelFileDescriptor#createReliableSocketPair()");
    }
    public static android.os.ParcelFileDescriptor[] createSocketPair() throws java.io.IOException {
        throw new droiduin.NotImplemented("android.os.ParcelFileDescriptor#createSocketPair()");
    }
    public int describeContents() {
        return android.os.Parcelable.CONTENTS_FILE_DESCRIPTOR;
    }
    public int detachFd() {
        // The caller owns the descriptor now: this object no longer closes it.
        mDetached = true;
        return nFd(mFd);
    }
    public static android.os.ParcelFileDescriptor dup(java.io.FileDescriptor p0) throws java.io.IOException {
        return new ParcelFileDescriptor(p0, null, null);
    }
    public android.os.ParcelFileDescriptor dup() throws java.io.IOException {
        return new ParcelFileDescriptor(mFd, null, mFile);
    }
    public static android.os.ParcelFileDescriptor fromDatagramSocket(java.net.DatagramSocket p0) {
        throw new droiduin.NotImplemented("android.os.ParcelFileDescriptor#fromDatagramSocket(java.net.DatagramSocket)");
    }
    public static android.os.ParcelFileDescriptor fromFd(int p0) throws java.io.IOException {
        int copy = nDup(p0);
        if (copy < 0) {
            throw new java.io.IOException("dup(" + p0 + ") failed: errno " + -copy);
        }
        return adoptFd(copy);
    }
    public static android.os.ParcelFileDescriptor fromSocket(java.net.Socket p0) {
        throw new droiduin.NotImplemented("android.os.ParcelFileDescriptor#fromSocket(java.net.Socket)");
    }
    public int getFd() {
        return nFd(mFd);
    }
    public java.io.FileDescriptor getFileDescriptor() {
        return mFd;
    }
    public long getStatSize() {
        return mFile != null && mFile.isFile() ? mFile.length() : -1;
    }
    public static android.os.ParcelFileDescriptor open(java.io.File p0, int p1) throws java.io.FileNotFoundException {
        if ((p1 & MODE_READ_WRITE) == 0) {
            throw new IllegalArgumentException("Bad mode: " + p1);
        }
        boolean write = (p1 & MODE_WRITE_ONLY) != 0;
        if (write && (p1 & MODE_CREATE) == 0 && !p0.exists()) {
            throw new java.io.FileNotFoundException(p0 + ": No such file or directory");
        }
        java.io.RandomAccessFile file = new java.io.RandomAccessFile(p0, write ? "rw" : "r");
        try {
            if ((p1 & MODE_TRUNCATE) != 0) {
                file.setLength(0);
            }
            if ((p1 & MODE_APPEND) != 0) {
                file.seek(file.length());
            }
            return new ParcelFileDescriptor(file.getFD(), file, p0);
        } catch (java.io.IOException e) {
            try {
                file.close();
            } catch (java.io.IOException ignored) {
            }
            throw new java.io.FileNotFoundException(p0 + ": " + e.getMessage());
        }
    }
    public static android.os.ParcelFileDescriptor open(java.io.File p0, int p1, android.os.Handler p2, android.os.ParcelFileDescriptor.OnCloseListener p3) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.os.ParcelFileDescriptor#open(java.io.File,int,android.os.Handler,android.os.ParcelFileDescriptor.OnCloseListener)");
    }
    public static int parseMode(String p0) {
        // AOSP FileUtils.translateModeStringToPosix, as ParcelFileDescriptor modes.
        switch (p0) {
            case "r":
                return MODE_READ_ONLY;
            case "w":
            case "wt":
                return MODE_WRITE_ONLY | MODE_CREATE | MODE_TRUNCATE;
            case "wa":
                return MODE_WRITE_ONLY | MODE_CREATE | MODE_APPEND;
            case "rw":
                return MODE_READ_WRITE | MODE_CREATE;
            case "rwt":
                return MODE_READ_WRITE | MODE_CREATE | MODE_TRUNCATE;
            default:
                throw new IllegalArgumentException("Bad mode: " + p0);
        }
    }
    public static android.os.ParcelFileDescriptor wrap(android.os.ParcelFileDescriptor p0, android.os.Handler p1, android.os.ParcelFileDescriptor.OnCloseListener p2) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.os.ParcelFileDescriptor#wrap(android.os.ParcelFileDescriptor,android.os.Handler,android.os.ParcelFileDescriptor.OnCloseListener)");
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.os.ParcelFileDescriptor#writeToParcel(android.os.Parcel,int)");
    }
    public static class AutoCloseInputStream extends java.io.FileInputStream {
        public AutoCloseInputStream(android.os.ParcelFileDescriptor p0) {
            super(p0.getFileDescriptor());
            mPfd = p0;
        }

        private final ParcelFileDescriptor mPfd;

        @Override
        public void close() throws java.io.IOException {
            try {
                super.close();
            } finally {
                mPfd.close();
            }
        }
    }
    public static class AutoCloseOutputStream extends java.io.FileOutputStream {
        public AutoCloseOutputStream(android.os.ParcelFileDescriptor p0) {
            super(p0.getFileDescriptor());
            mPfd = p0;
        }

        private final ParcelFileDescriptor mPfd;

        @Override
        public void close() throws java.io.IOException {
            try {
                super.close();
            } finally {
                mPfd.close();
            }
        }
    }
    public static class FileDescriptorDetachedException extends java.io.IOException {
        public FileDescriptorDetachedException() {
            super();
        }
    }
    public static interface OnCloseListener {
        public void onClose(java.io.IOException p0);
    }

    private final java.io.FileDescriptor mFd;
    /** Closed with this descriptor; null for a dup, whose owner closes the descriptor. */
    private final java.io.Closeable mOwner;
    /** The file behind the descriptor, for {@link #getStatSize}; null if unknown. */
    private final java.io.File mFile;

    private ParcelFileDescriptor(java.io.FileDescriptor fd, java.io.Closeable owner,
            java.io.File file) {
        mFd = fd;
        mOwner = owner;
        mFile = file;
    }

    /** Set by {@link #detachFd}: closing no longer closes the descriptor. */
    private boolean mDetached;

    /** The JDK descriptor's number (its {@code fd} field). */
    private static native int nFd(java.io.FileDescriptor fd);
    /** A JDK descriptor for the number {@code fd}. */
    private static native void nSetFd(java.io.FileDescriptor target, int fd);
    /** dup(2): the copy, or minus errno. */
    private static native int nDup(int fd);
}
