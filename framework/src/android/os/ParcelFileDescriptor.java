package android.os;

/**
 * A file descriptor an app hands around: here one backed by a {@link java.io.RandomAccessFile}
 * on a file ({@link #open}), by a descriptor of its own ({@link #dup}, {@link #adoptFd}), or by
 * a pipe or socket pair. A {@link Parcel} carries the descriptor and its reader gets its own dup, as over
 * binder. The "reliable" pipes and socket pairs carry a status channel (a socket pair of
 * their own, as AOSP's) on which closing reports success, an error or detaching to the other
 * end, for its {@link #checkError}. A close listener ({@link #open} with a handler,
 * {@link #wrap}) hears its own descriptor's close, as AOSP reports it when there is no peer
 * process.
 */
public class ParcelFileDescriptor implements java.io.Closeable, android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.os.ParcelFileDescriptor> CREATOR =
            new Parcelable.Creator<ParcelFileDescriptor>() {
                public ParcelFileDescriptor createFromParcel(Parcel in) {
                    return in.readFileDescriptor();
                }
                public ParcelFileDescriptor[] newArray(int size) {
                    return new ParcelFileDescriptor[size];
                }
            };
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
        mWrapped = p0;
    }
    public static android.os.ParcelFileDescriptor adoptFd(int p0) {
        java.io.FileDescriptor fd = new java.io.FileDescriptor();
        nSetFd(fd, p0);
        // A stream on the descriptor closes it with the ParcelFileDescriptor.
        return new ParcelFileDescriptor(fd, new java.io.FileInputStream(fd), null);
    }
    public boolean canDetectErrors() {
        if (mWrapped != null) {
            return mWrapped.canDetectErrors();
        }
        return mCommFd != null;
    }
    public void checkError() throws java.io.IOException {
        if (mWrapped != null) {
            mWrapped.checkError();
            return;
        }
        if (mCommFd != null && mStatus == null) {
            mStatus = readCommStatus(mCommFd);
        }
        if (mStatus != null && mStatus.status != STATUS_OK) {
            throw mStatus.asIOException();
        }
    }
    public void close() throws java.io.IOException {
        closeWithStatus(STATUS_OK, null);
    }
    public void closeWithError(String p0) throws java.io.IOException {
        if (p0 == null) {
            throw new IllegalArgumentException("Message must be specified");
        }
        // Without a status channel the message is lost, as in AOSP.
        closeWithStatus(STATUS_ERROR, p0);
    }
    public static android.os.ParcelFileDescriptor[] createPipe() throws java.io.IOException {
        try {
            java.io.FileDescriptor[] fds = android.system.Os.pipe();
            return new ParcelFileDescriptor[] {owning(fds[0]), owning(fds[1])};
        } catch (android.system.ErrnoException e) {
            throw e.rethrowAsIOException();
        }
    }
    public static android.os.ParcelFileDescriptor[] createReliablePipe() throws java.io.IOException {
        ParcelFileDescriptor[] pair = createPipe();
        return withComm(pair);
    }
    public static android.os.ParcelFileDescriptor[] createReliableSocketPair() throws java.io.IOException {
        return withComm(createSocketPair());
    }
    public static android.os.ParcelFileDescriptor[] createSocketPair() throws java.io.IOException {
        java.io.FileDescriptor a = new java.io.FileDescriptor();
        java.io.FileDescriptor b = new java.io.FileDescriptor();
        try {
            android.system.Os.socketpair(android.system.OsConstants.AF_UNIX,
                    android.system.OsConstants.SOCK_STREAM, 0, a, b);
        } catch (android.system.ErrnoException e) {
            throw e.rethrowAsIOException();
        }
        return new ParcelFileDescriptor[] {owning(a), owning(b)};
    }
    public int describeContents() {
        return android.os.Parcelable.CONTENTS_FILE_DESCRIPTOR;
    }
    public int detachFd() {
        if (mWrapped != null) {
            return mWrapped.detachFd();
        }
        if (mClosed) {
            throw new IllegalStateException("Already closed");
        }
        // The caller owns the number now: neither this object, nor a stream on its descriptor,
        // nor the JDK's cleaner for an unreachable one may close it (by then it can be the
        // number of an unrelated file).
        int fd = nRelease(mFd);
        writeCommStatusAndClose(STATUS_DETACHED, null);
        mClosed = true;
        return fd;
    }
    public static android.os.ParcelFileDescriptor dup(java.io.FileDescriptor p0) throws java.io.IOException {
        return copy(nFd(p0), null);
    }
    public android.os.ParcelFileDescriptor dup() throws java.io.IOException {
        return copy(nFd(mFd), mFile);
    }
    public static android.os.ParcelFileDescriptor fromDatagramSocket(java.net.DatagramSocket p0) {
        return fromSocketObject(p0);
    }
    public static android.os.ParcelFileDescriptor fromFd(int p0) throws java.io.IOException {
        return copy(p0, null);
    }
    public static android.os.ParcelFileDescriptor fromSocket(java.net.Socket p0) {
        return fromSocketObject(p0);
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
        if (!write && p0.isDirectory()) {
            return openDirectory(p0);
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
    /** Read-only on a directory, which open(2) and so AOSP allow, and Java's own files don't. */
    private static ParcelFileDescriptor openDirectory(java.io.File dir)
            throws java.io.FileNotFoundException {
        try {
            java.io.FileDescriptor fd = android.system.Os.open(dir.getPath(),
                    android.system.OsConstants.O_RDONLY | android.system.OsConstants.O_CLOEXEC, 0);
            nCloseUnreachable(fd);
            return new ParcelFileDescriptor(fd, new java.io.FileInputStream(fd), dir);
        } catch (android.system.ErrnoException e) {
            throw new java.io.FileNotFoundException(dir + ": " + e.getMessage());
        }
    }
    /**
     * {@link #open(java.io.File, int)}, and {@code p3} hears on {@code p2} when the descriptor
     * is closed (once; in this process the app holds the other end, not a remote one).
     */
    public static android.os.ParcelFileDescriptor open(java.io.File p0, int p1, android.os.Handler p2, android.os.ParcelFileDescriptor.OnCloseListener p3) throws java.io.IOException {
        if (p2 == null) {
            throw new IllegalArgumentException("Handler must not be null");
        }
        if (p3 == null) {
            throw new IllegalArgumentException("Listener must not be null");
        }
        ParcelFileDescriptor pfd = open(p0, p1);
        pfd.mListener = p3;
        pfd.mListenerHandler = p2;
        return pfd;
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
        if (p1 == null) {
            throw new IllegalArgumentException("Handler must not be null");
        }
        if (p2 == null) {
            throw new IllegalArgumentException("Listener must not be null");
        }
        // AOSP dups into a new descriptor with the listener; the original stays the caller's.
        ParcelFileDescriptor pfd = fromFd(p0.getFd());
        pfd.mListener = p2;
        pfd.mListenerHandler = p1;
        return pfd;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        // The reader dups it; the writer keeps its own (also for PARCELABLE_WRITE_RETURN_VALUE,
        // which only binder replies use).
        p0.writeFileDescriptor(mFd);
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
    /** Closed with this descriptor. */
    private final java.io.Closeable mOwner;
    /** The file behind the descriptor, for {@link #getStatSize}; null if unknown. */
    private final java.io.File mFile;

    private ParcelFileDescriptor(java.io.FileDescriptor fd, java.io.Closeable owner,
            java.io.File file) {
        mFd = fd;
        mOwner = owner;
        mFile = file;
    }

    /**
     * A copy (dup(2)) of descriptor {@code number}, of {@code file} if known. One the app drops
     * without closing is closed once unreachable, as AOSP's finalizer does.
     */
    private static ParcelFileDescriptor copy(int number, java.io.File file)
            throws java.io.IOException {
        int copy = nDup(number);
        if (copy < 0) {
            throw new java.io.IOException("dup(" + number + ") failed: errno " + -copy);
        }
        java.io.FileDescriptor fd = new java.io.FileDescriptor();
        nSetFd(fd, copy);
        nCloseUnreachable(fd);
        return new ParcelFileDescriptor(fd, new java.io.FileInputStream(fd), file);
    }

    /** A descriptor this object closes with {@link #close}. */
    static ParcelFileDescriptor owning(java.io.FileDescriptor fd) {
        // A JDK stream closes a shared descriptor once, whoever closes it first.
        return new ParcelFileDescriptor(fd, new java.io.FileInputStream(fd), null);
    }

    private boolean mClosed;
    /** Set by the copy constructor: the descriptor whose state this one shares. */
    private ParcelFileDescriptor mWrapped;
    /** The status channel of a reliable pair; null otherwise. */
    private java.io.FileDescriptor mCommFd;
    /** The status the other end reported, once read. */
    private Status mStatus;
    private OnCloseListener mListener;
    private Handler mListenerHandler;

    // AOSP's status codes on the channel.
    private static final int STATUS_OK = 0;
    private static final int STATUS_ERROR = 1;
    private static final int STATUS_DEAD = 2;
    private static final int STATUS_DETACHED = 3;
    private static final int MAX_STATUS = 1024;

    /** A status from the other end: its code, and the message of an error. */
    private static final class Status {
        final int status;
        final String msg;

        Status(int status, String msg) {
            this.status = status;
            this.msg = msg;
        }

        java.io.IOException asIOException() {
            switch (status) {
                case STATUS_DEAD:
                    return new java.io.IOException("Remote side is dead");
                case STATUS_OK:
                    return null;
                case STATUS_ERROR:
                    return new java.io.IOException("Remote error: " + msg);
                case STATUS_DETACHED:
                    return new FileDescriptorDetachedException();
                default:
                    return new java.io.IOException("Unknown status: " + status);
            }
        }
    }

    /** Gives each end of {@code pair} one end of a status channel. */
    private static ParcelFileDescriptor[] withComm(ParcelFileDescriptor[] pair)
            throws java.io.IOException {
        java.io.FileDescriptor a = new java.io.FileDescriptor();
        java.io.FileDescriptor b = new java.io.FileDescriptor();
        try {
            android.system.Os.socketpair(android.system.OsConstants.AF_UNIX,
                    android.system.OsConstants.SOCK_SEQPACKET, 0, a, b);
            for (java.io.FileDescriptor fd : new java.io.FileDescriptor[] {a, b}) {
                android.system.Os.fcntlInt(fd, android.system.OsConstants.F_SETFL,
                        android.system.OsConstants.O_NONBLOCK);
            }
        } catch (android.system.ErrnoException e) {
            throw e.rethrowAsIOException();
        }
        pair[0].mCommFd = a;
        pair[1].mCommFd = b;
        return pair;
    }

    /** The other end's status, or null when it has sent none and is still open. */
    private static Status readCommStatus(java.io.FileDescriptor comm) throws java.io.IOException {
        byte[] buf = new byte[MAX_STATUS];
        try {
            int n = android.system.Os.read(comm, buf, 0, buf.length);
            if (n == 0) {
                return new Status(STATUS_DEAD, null);
            }
            int status = java.nio.ByteBuffer.wrap(buf, 0, n).getInt();
            String msg = n > 4 ? new String(buf, 4, n - 4,
                    java.nio.charset.StandardCharsets.UTF_8) : null;
            return new Status(status, msg);
        } catch (android.system.ErrnoException e) {
            if (e.errno == android.system.OsConstants.EAGAIN) {
                return null;
            }
            throw e.rethrowAsIOException();
        }
    }

    /** Reports {@code status} on the status channel (if any) and closes the channel. */
    private void writeCommStatusAndClose(int status, String msg) {
        if (mCommFd == null) {
            return;
        }
        try {
            byte[] m = msg == null ? new byte[0]
                    : msg.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            java.nio.ByteBuffer buf = java.nio.ByteBuffer.allocate(4 + Math.min(m.length,
                    MAX_STATUS - 4));
            buf.putInt(status).put(m, 0, buf.remaining());
            android.system.Os.write(mCommFd, buf.array(), 0, buf.capacity());
        } catch (android.system.ErrnoException | java.io.InterruptedIOException e) {
            // The other end is gone: nobody to tell.
        } finally {
            try {
                android.system.Os.close(mCommFd);
            } catch (android.system.ErrnoException ignored) {
            }
            mCommFd = null;
        }
    }

    private void closeWithStatus(int status, String msg) throws java.io.IOException {
        if (mWrapped != null) {
            mWrapped.closeWithStatus(status, msg);
            return;
        }
        if (mClosed) {
            return;
        }
        mClosed = true;
        writeCommStatusAndClose(status, msg);
        try {
            mOwner.close();
        } finally {
            if (mListener != null) {
                OnCloseListener listener = mListener;
                java.io.IOException e = status == STATUS_OK ? null
                        : new Status(status, msg).asIOException();
                mListenerHandler.post(() -> listener.onClose(e));
            }
        }
    }

    /** A dup of the descriptor of a JDK socket, or null when it has none. */
    private static ParcelFileDescriptor fromSocketObject(Object socket) {
        java.io.FileDescriptor fd = nSocketFd(socket);
        if (fd == null || !fd.valid()) {
            return null;
        }
        try {
            return fromFd(nFd(fd));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** The number of JDK descriptor {@code fd}, for {@link BinderTransport}. */
    static int numberOf(java.io.FileDescriptor fd) {
        return nFd(fd);
    }

    /** The JDK descriptor's number (its {@code fd} field). */
    private static native int nFd(java.io.FileDescriptor fd);
    /** A JDK descriptor for the number {@code fd}. */
    private static native void nSetFd(java.io.FileDescriptor target, int fd);
    /** The JDK descriptor's number, which it gives up: it is closed (-1) from here. */
    private static native int nRelease(java.io.FileDescriptor fd);
    /** Has the JDK close {@code fd} once it is unreachable, as for a file it opened. */
    private static native void nCloseUnreachable(java.io.FileDescriptor fd);
    /** dup(2): the copy, or minus errno. */
    private static native int nDup(int fd);
    /** The descriptor inside a JDK {@code Socket} or {@code DatagramSocket}, or null. */
    private static native java.io.FileDescriptor nSocketFd(Object socket);
}
