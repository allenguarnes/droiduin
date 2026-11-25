package android.media;

/**
 * MediaPlayer's video track: a MediaExtractor feeding a MediaCodec decoder whose frames reach
 * the player's Surface through the codec's Surface output, all on one "MediaPlayer video"
 * thread. Each frame is shown at its presentation time on the player's clock (the audio
 * position, or a wall clock for video without audio); frames more than {@link #LATE_US}
 * behind are dropped, but never more than {@link #MAX_DROPS} in a row. A seek decodes from
 * the previous sync sample and shows the frame on screen at the target time, also while
 * paused. The thread allocates nothing per frame.
 */
final class VideoOutput implements Runnable {
    private static final String TAG = "MediaPlayer";
    private static final long LATE_US = 40_000;
    private static final int MAX_DROPS = 5;
    /** Longest sleep while a frame is early, so pauses and seeks are seen promptly (ms). */
    private static final long EARLY_WAIT_MS = 10;
    private static final long SEEK_TIMEOUT_MS = 3000;

    private final MediaExtractor mExtractor;
    private final MediaCodec mCodec;
    /** The player clock in µs, -1 while it is not running. Called without mLock held. */
    private final java.util.function.LongSupplier mClock;
    /** The track ended: true to loop (play again from 0). Called without mLock held. */
    private final java.util.function.BooleanSupplier mOnEnd;
    /** The first frame was shown. */
    private final Runnable mOnFirstFrame;
    final int width;
    final int height;
    /** Track duration, -1 when unknown. */
    final long durationUs;

    private final Object mLock = new Object();
    // Guarded by mLock.
    private android.view.Surface mSurface;
    private boolean mSurfaceChanged;
    private long mSeekUs = -1;
    private int mSeeksRequested;
    private int mSeeksDone;
    private boolean mQuit;

    // Playback thread only.
    private final MediaCodec.BufferInfo mInfo = new MediaCodec.BufferInfo();
    private boolean mInEos;
    private boolean mOutEos;
    /** A decoded output waiting for its time (its info in mInfo), else -1. */
    private int mHeld = -1;
    private long mHeldPts;
    /** After looping: the last pts shown; frames wait until the clock wraps below it. */
    private long mWrapUs = -1;
    private boolean mEnded;
    private boolean mShown;
    private int mLateRun;
    private int mFrames;
    private int mDropped;

    private VideoOutput(MediaExtractor extractor, MediaCodec codec, MediaFormat format,
            java.util.function.LongSupplier clock, java.util.function.BooleanSupplier onEnd,
            Runnable onFirstFrame) {
        mExtractor = extractor;
        mCodec = codec;
        mClock = clock;
        mOnEnd = onEnd;
        mOnFirstFrame = onFirstFrame;
        width = format.getInteger(MediaFormat.KEY_WIDTH, 0);
        height = format.getInteger(MediaFormat.KEY_HEIGHT, 0);
        durationUs = format.getLong(MediaFormat.KEY_DURATION, -1);
    }

    /**
     * Opens the first video track of a {@code NativeAudio.nMedia} handle (consumed) and starts
     * its thread, showing the first frame on {@code surface} (null: none yet). Returns null
     * when the source has no video track we decode.
     */
    static VideoOutput open(long media, android.view.Surface surface,
            java.util.function.LongSupplier clock, java.util.function.BooleanSupplier onEnd,
            Runnable onFirstFrame) throws java.io.IOException {
        MediaExtractor ex = new MediaExtractor();
        ex.open(media, null);
        MediaCodec codec = null;
        try {
            int track = -1;
            MediaFormat format = null;
            for (int i = 0; i < ex.getTrackCount() && track < 0; i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime.startsWith("video/") && !MediaMetadataRetriever.isPicture(mime)) {
                    track = i;
                    format = f;
                }
            }
            if (track < 0) {
                ex.release();
                return null;
            }
            ex.selectTrack(track);
            String mime = format.getString(MediaFormat.KEY_MIME);
            try {
                codec = MediaCodec.createDecoderByType(mime);
            } catch (IllegalArgumentException e) {
                android.util.Log.w(TAG, "no video decoder for " + mime + "; audio only");
                ex.release();
                return null;
            }
            codec.configure(format, surface, null, 0);
            codec.start();
            VideoOutput v = new VideoOutput(ex, codec, format, clock, onEnd, onFirstFrame);
            v.mSurface = surface;
            v.mSeekUs = 0;
            v.mSeeksRequested = 1;
            Thread t = new Thread(v, "MediaPlayer video");
            t.setDaemon(true);
            t.start();
            return v;
        } catch (java.io.IOException | RuntimeException e) {
            if (codec != null) {
                codec.release();
            }
            ex.release();
            throw e;
        }
    }

    /** Sends frames to {@code surface} from the next one on (null: decode without output). */
    void setSurface(android.view.Surface surface) {
        synchronized (mLock) {
            mSurface = surface;
            mSurfaceChanged = true;
            mLock.notifyAll();
        }
    }

    /** Shows the frame at {@code us} next (any pending seek is superseded). */
    void seek(long us) {
        synchronized (mLock) {
            mSeekUs = Math.max(0, us);
            mSeeksRequested++;
            mLock.notifyAll();
        }
    }

    /** Seeks and waits (bounded) until the frame at {@code us} is on the Surface. */
    void seekAndWait(long us) {
        synchronized (mLock) {
            seek(us);
            int want = mSeeksRequested;
            long deadline = System.nanoTime() + SEEK_TIMEOUT_MS * 1_000_000;
            while (mSeeksDone < want && !mQuit) {
                long left = (deadline - System.nanoTime()) / 1_000_000;
                if (left <= 0) {
                    return;
                }
                try {
                    mLock.wait(left);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    /** The clock may have started, stopped or jumped: re-check it now. */
    void wake() {
        synchronized (mLock) {
            mLock.notifyAll();
        }
    }

    /** Stops the thread, which then frees the decoder and extractor. */
    void release() {
        synchronized (mLock) {
            mQuit = true;
            mLock.notifyAll();
        }
    }

    @Override
    public void run() {
        try {
            loop();
        } catch (RuntimeException e) {
            android.util.Log.w(TAG, "video stopped: " + e);
        } finally {
            if (android.util.Log.DIAGNOSTICS) {
                android.util.Log.d(TAG, "video " + width + "x" + height + ": " + mFrames
                        + " frames shown, " + mDropped + " dropped");
            }
            synchronized (mLock) {
                mQuit = true;
                mLock.notifyAll();
            }
            mCodec.release();
            mExtractor.release();
        }
    }

    private void loop() {
        while (true) {
            long seek;
            boolean surfaceChanged;
            android.view.Surface surface;
            synchronized (mLock) {
                if (mQuit) {
                    return;
                }
                seek = mSeekUs;
                mSeekUs = -1;
                surfaceChanged = mSurfaceChanged;
                mSurfaceChanged = false;
                surface = mSurface;
            }
            if (surfaceChanged) {
                mCodec.setOutputSurface(surface);
            }
            if (seek >= 0) {
                seekTo(seek);
                synchronized (mLock) {
                    if (mSeekUs < 0) {
                        mSeeksDone = mSeeksRequested;
                        mLock.notifyAll();
                    }
                }
                continue;
            }
            long waitMs = step();
            if (waitMs == 0) {
                continue;
            }
            synchronized (mLock) {
                if (mQuit || mSeekUs >= 0 || mSurfaceChanged) {
                    continue;
                }
                try {
                    mLock.wait(Math.max(0, waitMs));
                } catch (InterruptedException e) {
                    return;
                }
            }
        }
    }

    /**
     * Shows the held frame when it is due. Returns how long to wait before the next step in
     * ms: 0 none, -1 until woken (paused or ended).
     */
    private long step() {
        if (mHeld < 0) {
            if (mOutEos) {
                return ended();
            }
            int o = dequeue();
            if (o < 0) {
                return mOutEos ? 0 : 1;
            }
            mHeld = o;
            mHeldPts = mInfo.presentationTimeUs;
        }
        long now = mClock.getAsLong();
        if (now < 0) {
            return -1;
        }
        if (mWrapUs >= 0) {
            if (now >= mWrapUs) {
                return EARLY_WAIT_MS;
            }
            mWrapUs = -1;
        }
        long early = mHeldPts - now;
        if (early > 1000) {
            return Math.min(EARLY_WAIT_MS, early / 1000);
        }
        int o = mHeld;
        mHeld = -1;
        if (-early > LATE_US && mShown && mLateRun < MAX_DROPS) {
            mCodec.releaseOutputBuffer(o, false);
            mLateRun++;
            mDropped++;
        } else {
            show(o);
            mLateRun = 0;
        }
        return 0;
    }

    /** The last frame was shown: loop or hold it. */
    private long ended() {
        if (mEnded) {
            return -1;
        }
        if (mOnEnd.getAsBoolean()) {
            mWrapUs = Math.max(1, mHeldPts);
            restart(0);
            return 0;
        }
        mEnded = true;
        return -1;
    }

    /** Moves decoding to the sync sample at or before {@code us}, dropping held output. */
    private void restart(long us) {
        mExtractor.seekTo(us, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        mCodec.flush();
        mInEos = false;
        mOutEos = false;
        mHeld = -1;
        mEnded = false;
    }

    /** Shows the frame on screen at {@code us}: the last one starting at or before it. */
    private void seekTo(long us) {
        restart(us);
        mWrapUs = -1;
        int prev = -1;
        while (true) {
            synchronized (mLock) {
                if (mQuit || mSeekUs >= 0) {
                    if (prev >= 0) {
                        mCodec.releaseOutputBuffer(prev, false);
                    }
                    return;
                }
            }
            int o = dequeue();
            if (o < 0) {
                if (!mOutEos) {
                    continue;
                }
                if (prev >= 0) {
                    show(prev);
                }
                return;
            }
            long pts = mInfo.presentationTimeUs;
            if (pts <= us) {
                if (prev >= 0) {
                    mCodec.releaseOutputBuffer(prev, false);
                }
                prev = o;
                mHeldPts = pts;
                continue;
            }
            if (prev >= 0) {
                show(prev);
                mHeld = o;
            } else {
                show(o);
            }
            mHeldPts = pts;
            return;
        }
    }

    private void show(int index) {
        try {
            mCodec.releaseOutputBuffer(index, true);
        } catch (RuntimeException e) {
            // The Surface went away mid-frame.
            try {
                mCodec.releaseOutputBuffer(index, false);
            } catch (IllegalStateException ignored) {
                // Already released.
            }
            return;
        }
        mFrames++;
        if (!mShown) {
            mShown = true;
            mOnFirstFrame.run();
        }
    }

    /**
     * Feeds input and returns the next decoded frame's index (its info in mInfo), else -1
     * (none yet, or the end: mOutEos).
     */
    private int dequeue() {
        while (true) {
            boolean fed = false;
            if (!mInEos) {
                int i = mCodec.dequeueInputBuffer(0);
                if (i >= 0) {
                    feed(i);
                    fed = true;
                }
            }
            int o = mCodec.dequeueOutputBuffer(mInfo, fed ? 0 : 5_000);
            if (o >= 0) {
                if ((mInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    mOutEos = true;
                }
                if (mInfo.size > 0) {
                    return o;
                }
                mCodec.releaseOutputBuffer(o, false);
                if (mOutEos) {
                    return -1;
                }
            } else if (o == MediaCodec.INFO_TRY_AGAIN_LATER && !fed) {
                return -1;
            }
        }
    }

    private void feed(int index) {
        java.nio.ByteBuffer b = mCodec.getInputBuffer(index);
        int n = mExtractor.readSampleData(b, 0);
        if (n < 0) {
            mCodec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            mInEos = true;
            return;
        }
        int flags = (mExtractor.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
        mCodec.queueInputBuffer(index, 0, n, mExtractor.getSampleTime(), flags);
        mExtractor.advance();
    }
}
