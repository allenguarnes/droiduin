package android.content.res;

/**
 * A range of an open file: a whole file ({@link #UNKNOWN_LENGTH}) or, for an asset, the bytes
 * of one uncompressed APK entry.
 */
public class AssetFileDescriptor implements java.io.Closeable, android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.content.res.AssetFileDescriptor> CREATOR = null;
    public static final long UNKNOWN_LENGTH = -1L;

    private final android.os.ParcelFileDescriptor mFd;
    private final long mStartOffset;
    private final long mLength;
    private final android.os.Bundle mExtras;

    public AssetFileDescriptor(android.os.ParcelFileDescriptor p0, long p1, long p2) {
        this(p0, p1, p2, null);
    }
    public AssetFileDescriptor(android.os.ParcelFileDescriptor p0, long p1, long p2, android.os.Bundle p3) {
        if (p0 == null) {
            throw new IllegalArgumentException("fd must not be null");
        }
        if (p2 < 0 && p1 != 0) {
            throw new IllegalArgumentException("startOffset must be 0 when using UNKNOWN_LENGTH");
        }
        mFd = p0;
        mStartOffset = p1;
        mLength = p2;
        mExtras = p3;
    }
    public void close() throws java.io.IOException {
        mFd.close();
    }
    public java.io.FileInputStream createInputStream() throws java.io.IOException {
        if (mLength < 0) {
            return new android.os.ParcelFileDescriptor.AutoCloseInputStream(mFd);
        }
        return new AutoCloseInputStream(this);
    }
    public java.io.FileOutputStream createOutputStream() throws java.io.IOException {
        if (mLength < 0) {
            return new android.os.ParcelFileDescriptor.AutoCloseOutputStream(mFd);
        }
        return new AutoCloseOutputStream(this);
    }
    public int describeContents() {
        return mFd.describeContents();
    }
    public long getDeclaredLength() {
        return mLength;
    }
    public android.os.Bundle getExtras() {
        return mExtras;
    }
    public java.io.FileDescriptor getFileDescriptor() {
        return mFd.getFileDescriptor();
    }
    public long getLength() {
        if (mLength >= 0) {
            return mLength;
        }
        long len = mFd.getStatSize();
        return len >= 0 ? len : UNKNOWN_LENGTH;
    }
    public android.os.ParcelFileDescriptor getParcelFileDescriptor() {
        return mFd;
    }
    public long getStartOffset() {
        return mStartOffset;
    }
    @Override
    public String toString() {
        return "{AssetFileDescriptor: " + mFd + " start=" + mStartOffset + " len=" + mLength + "}";
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.content.res.AssetFileDescriptor#writeToParcel(android.os.Parcel,int)");
    }

    /** Reads the descriptor's range only, then closes it. */
    public static class AutoCloseInputStream extends android.os.ParcelFileDescriptor.AutoCloseInputStream {
        private long mRemaining;

        public AutoCloseInputStream(android.content.res.AssetFileDescriptor p0) throws java.io.IOException {
            super(p0.getParcelFileDescriptor());
            long start = p0.getStartOffset();
            if (super.skip(start) != start) {
                throw new java.io.IOException("cannot seek to " + start);
            }
            mRemaining = p0.getLength();
        }
        @Override
        public int available() throws java.io.IOException {
            return (int) Math.min(mRemaining, Integer.MAX_VALUE);
        }
        @Override
        public int read() throws java.io.IOException {
            byte[] b = new byte[1];
            return read(b, 0, 1) == 1 ? b[0] & 0xff : -1;
        }
        @Override
        public int read(byte[] b, int off, int len) throws java.io.IOException {
            if (mRemaining <= 0) {
                return len == 0 ? 0 : -1;
            }
            int n = super.read(b, off, (int) Math.min(len, mRemaining));
            if (n > 0) {
                mRemaining -= n;
            }
            return n;
        }
        @Override
        public int read(byte[] b) throws java.io.IOException {
            return read(b, 0, b.length);
        }
        @Override
        public long skip(long n) throws java.io.IOException {
            long k = super.skip(Math.max(0, Math.min(n, mRemaining)));
            mRemaining -= k;
            return k;
        }
        @Override
        public boolean markSupported() {
            return false;
        }
    }
    /** Writes from the descriptor's start offset, at most its length, then closes it. */
    public static class AutoCloseOutputStream extends android.os.ParcelFileDescriptor.AutoCloseOutputStream {
        private long mRemaining;

        public AutoCloseOutputStream(android.content.res.AssetFileDescriptor p0) throws java.io.IOException {
            super(p0.getParcelFileDescriptor());
            getChannel().position(p0.getStartOffset());
            mRemaining = p0.getLength();
        }
        @Override
        public void write(byte[] b, int off, int len) throws java.io.IOException {
            if (mRemaining >= 0) {
                if (mRemaining == 0 || len > mRemaining) {
                    throw new java.io.IOException("write past the descriptor's length");
                }
                mRemaining -= len;
            }
            super.write(b, off, len);
        }
        @Override
        public void write(int b) throws java.io.IOException {
            write(new byte[] {(byte) b}, 0, 1);
        }
    }
}
