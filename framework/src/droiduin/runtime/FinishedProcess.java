package droiduin.runtime;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * A process in the app's VM that has already run ({@link ProcessLauncher}): an Android tool
 * that answers at once ({@link Getprop}, {@link Pm}), with its whole output, error output and
 * exit status. Pure JDK.
 */
final class FinishedProcess extends Process {
    private final InputStream mOut;
    private final InputStream mErr;
    private final int mExit;

    FinishedProcess(String out, String err, int exit) {
        mOut = new ByteArrayInputStream(out.getBytes(StandardCharsets.UTF_8));
        mErr = new ByteArrayInputStream(err.getBytes(StandardCharsets.UTF_8));
        mExit = exit;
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
        return mErr;
    }

    @Override
    public int waitFor() {
        return mExit;
    }

    @Override
    public int exitValue() {
        return mExit;
    }

    @Override
    public boolean isAlive() {
        return false;
    }

    @Override
    public void destroy() {}
}
