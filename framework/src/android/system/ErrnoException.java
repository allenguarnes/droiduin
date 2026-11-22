package android.system;

/** A failed system call: the function's name and the errno it set. */
public final class ErrnoException extends java.lang.Exception {
    public final int errno;
    private final String mFunctionName;

    public ErrnoException(String p0, int p1) {
        this(p0, p1, null);
    }
    public ErrnoException(String p0, int p1, Throwable p2) {
        super(p2);
        mFunctionName = p0;
        errno = p1;
    }

    /** As Android: {@code <function> failed: <ENAME> (<strerror>)}. */
    @Override
    public String getMessage() {
        String name = OsConstants.errnoName(errno);
        return mFunctionName + " failed: " + (name != null ? name : "errno " + errno) + " ("
                + Os.strerror(errno) + ")";
    }
    public java.io.IOException rethrowAsIOException() throws java.io.IOException {
        throw new java.io.IOException(getMessage(), this);
    }
    public java.net.SocketException rethrowAsSocketException() throws java.net.SocketException {
        throw new java.net.SocketException(getMessage(), this);
    }
}
