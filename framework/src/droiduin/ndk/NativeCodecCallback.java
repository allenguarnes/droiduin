package droiduin.ndk;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.Handler;
import android.os.HandlerThread;

/**
 * {@code AMediaCodec_setAsyncNotifyCallback} ({@code ndk/shim/media/codec.rs}): a codec's
 * callbacks forwarded to its native handle, on a thread of the codec's own, as the NDK calls
 * them on the codec's looper thread rather than on an app thread. {@link #detach} (at
 * {@code AMediaCodec_delete}) waits for a callback in progress and stops later ones.
 */
public final class NativeCodecCallback extends MediaCodec.Callback {
    static {
        droiduin.Native.bind(NativeCodecCallback.class);
    }

    /** The {@code AMediaCodec*}, 0 once detached. Guarded by {@code this}. */
    private long mHandle;
    private final HandlerThread mThread;

    private NativeCodecCallback(long handle) {
        mHandle = handle;
        mThread = new HandlerThread("NdkMediaCodec");
    }

    /** Called natively: sets a callback forwarding {@code codec}'s events to {@code handle}. */
    static NativeCodecCallback attach(MediaCodec codec, long handle) {
        NativeCodecCallback cb = new NativeCodecCallback(handle);
        cb.mThread.start();
        try {
            codec.setCallback(cb, new Handler(cb.mThread.getLooper()));
        } catch (RuntimeException e) {
            cb.mThread.quit();
            throw e;
        }
        return cb;
    }

    /** Called natively: no callbacks after this returns; the thread ends. */
    void detach() {
        synchronized (this) {
            mHandle = 0;
        }
        mThread.quitSafely();
    }

    @Override
    public synchronized void onInputBufferAvailable(MediaCodec codec, int index) {
        if (mHandle != 0) {
            nInput(mHandle, index);
        }
    }

    @Override
    public synchronized void onOutputBufferAvailable(MediaCodec codec, int index,
            MediaCodec.BufferInfo info) {
        if (mHandle != 0) {
            nOutput(mHandle, index, info.offset, info.size, info.presentationTimeUs, info.flags);
        }
    }

    @Override
    public synchronized void onOutputFormatChanged(MediaCodec codec, MediaFormat format) {
        if (mHandle != 0) {
            nFormat(mHandle, format);
        }
    }

    @Override
    public synchronized void onError(MediaCodec codec, MediaCodec.CodecException e) {
        if (mHandle != 0) {
            // NdkMediaCodec.h: ACTION_CODE_RECOVERABLE 2, ACTION_CODE_TRANSIENT 1.
            int action = e.isRecoverable() ? 2 : e.isTransient() ? 1 : 0;
            String detail = e.getDiagnosticInfo();
            nError(mHandle, e.getErrorCode(), action, detail != null ? detail : "");
        }
    }

    private static native void nInput(long handle, int index);
    private static native void nOutput(long handle, int index, int offset, int size, long timeUs,
            int flags);
    private static native void nFormat(long handle, MediaFormat format);
    private static native void nError(long handle, int error, int action, String detail);
}
