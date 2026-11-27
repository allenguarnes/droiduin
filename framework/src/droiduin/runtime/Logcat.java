package droiduin.runtime;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.List;

/**
 * Android's {@code logcat} as an app runs it ({@link ProcessLauncher}): a process in the app's
 * VM whose output is the app process's own log, from the buffers the runtime keeps of every
 * line {@code android.util.Log} and the NDK's liblog write (as Android 4.1+ shows an app only
 * its own lines). The options, filters and formats are logcat's; the natives parse and
 * format them. {@code logcat -d} (or {@code -t}) prints what is there and exits 0, plain
 * {@code logcat} follows new lines until destroyed (or {@code -m} lines); a bad command line
 * exits 1 with logcat's message on stderr.
 *
 * <p>Pure JDK. Without the natives (the translator tests) it is a process with no output
 * that exits 0.
 */
final class Logcat extends Process {
    /** How long one wait for new lines lasts, so {@link #destroy} is noticed. */
    private static final int WAIT_MS = 500;

    private final ArrayDeque<byte[]> mChunks = new ArrayDeque<>();
    private final byte[] mErr;
    private final int mExit;
    private long mHandle;
    private boolean mEnded;
    /** Ended by {@link #destroy} rather than by itself. */
    private boolean mKilled;
    private volatile boolean mDestroyed;

    private final InputStream mOut = new InputStream() {
        private byte[] mChunk;
        private int mPos;

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            java.util.Objects.checkFromIndexSize(off, len, b.length);
            if (len == 0) {
                return 0;
            }
            while (mChunk == null || mPos == mChunk.length) {
                mChunk = take();
                mPos = 0;
                if (mChunk == null) {
                    return -1;
                }
            }
            int n = Math.min(len, mChunk.length - mPos);
            System.arraycopy(mChunk, mPos, b, off, n);
            mPos += n;
            return n;
        }

        @Override
        public int available() {
            return mChunk == null ? 0 : mChunk.length - mPos;
        }
    };

    /** {@code logcat} run with {@code args} (the words after the program). */
    static Process start(List<String> args) {
        long handle;
        try {
            handle = nOpen(args.toArray(new String[0]));
        } catch (IllegalArgumentException e) {
            return new Logcat(0, ("logcat: " + e.getMessage() + "\n")
                    .getBytes(StandardCharsets.UTF_8), 1);
        } catch (UnsatisfiedLinkError e) {
            return new Logcat(0, new byte[0], 0);
        }
        return new Logcat(handle, new byte[0], 0);
    }

    private Logcat(long handle, byte[] err, int exit) {
        mHandle = handle;
        mErr = err;
        mExit = exit;
        if (handle == 0) {
            mEnded = true;
            return;
        }
        // What is there now, so a dump is complete when it is started (and waitFor returns).
        synchronized (this) {
            byte[] first = fetch(0);
            if (first != null) {
                mChunks.add(first);
                byte[] rest = fetch(0);
                if (rest != null && rest.length > 0) {
                    mChunks.add(rest);
                }
            }
        }
    }

    /** The next output from the natives (waiting up to {@code waitMs}), null once ended. */
    private synchronized byte[] fetch(int waitMs) {
        if (mEnded) {
            return null;
        }
        if (mDestroyed) {
            mKilled = true;
            end();
            return null;
        }
        byte[] b = nNext(mHandle, waitMs);
        if (b == null) {
            end();
        }
        return b;
    }

    /** The next chunk of output, waiting for one; null at the end of the output. */
    private synchronized byte[] take() {
        while (true) {
            byte[] b = mChunks.poll();
            if (b != null) {
                return b;
            }
            b = fetch(WAIT_MS);
            if (b == null) {
                return null;
            }
            if (b.length > 0) {
                return b;
            }
        }
    }

    private void end() {
        if (!mEnded) {
            mEnded = true;
            nClose(mHandle);
            mHandle = 0;
            notifyAll();
        }
    }

    @Override
    public OutputStream getOutputStream() {
        return OutputStream.nullOutputStream();
    }

    @Override
    public InputStream getInputStream() {
        return mOut;
    }

    @Override
    public InputStream getErrorStream() {
        return new java.io.ByteArrayInputStream(mErr);
    }

    /** Waits for the end, keeping the output that comes meanwhile for the reader. */
    @Override
    public synchronized int waitFor() throws InterruptedException {
        while (!mEnded) {
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            byte[] b = fetch(WAIT_MS);
            if (b != null && b.length > 0) {
                mChunks.add(b);
            }
        }
        return exitValue();
    }

    @Override
    public synchronized int exitValue() {
        if (!mEnded) {
            throw new IllegalThreadStateException("logcat has not exited");
        }
        return mKilled ? 143 : mExit; // 128 + SIGTERM, as a destroyed process
    }

    @Override
    public synchronized boolean isAlive() {
        return !mEnded;
    }

    @Override
    public void destroy() {
        mDestroyed = true;
        synchronized (this) {
            if (!mEnded) {
                mKilled = true;
                end();
            }
        }
    }

    private static native long nOpen(String[] args);

    private static native byte[] nNext(long handle, int waitMs);

    private static native void nClose(long handle);
}
