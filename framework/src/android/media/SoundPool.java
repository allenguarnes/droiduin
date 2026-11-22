package android.media;

public class SoundPool {
    // Droiduin: one native mixer stream per pool (stereo float at 48 kHz, maxStreams voices,
    // resampled per voice). Sounds decode on a shared background thread; load completions are
    // posted to the Looper of the thread that created the pool (else the main Looper).
    private static final java.util.concurrent.ExecutorService LOADER =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "SoundPoolLoader");
                t.setDaemon(true);
                return t;
            });

    private final NativeAudio.StreamRef mRef;
    private final AudioAttributes mAttributes;
    private final android.os.Handler mHandler;
    /** soundID → native sample handle (0 while loading). */
    private final java.util.HashMap<Integer, Long> mSounds = new java.util.HashMap<>();
    private int mNextSoundId = 1;
    private OnLoadCompleteListener mListener;

    private SoundPool(int maxStreams, AudioAttributes attributes) {
        if (maxStreams < 1) {
            throw new IllegalArgumentException("Strictly positive maxStreams required");
        }
        mAttributes = attributes;
        long handle = NativeAudio.nCreatePool(maxStreams,
                AudioAttributes.toLegacyStreamType(attributes));
        mRef = new NativeAudio.StreamRef(handle);
        NativeAudio.CLEANER.register(this, mRef);
        android.os.Looper looper = android.os.Looper.myLooper();
        mHandler = new android.os.Handler(
                looper != null ? looper : android.os.Looper.getMainLooper());
    }

    /** Starts decoding an opened source; returns the new sound id. */
    private int load(long media) {
        int id;
        synchronized (this) {
            if (mRef.handle == 0) {
                NativeAudio.nMediaFree(media);
                return 0;
            }
            id = mNextSoundId++;
            mSounds.put(id, 0L);
        }
        LOADER.execute(() -> decode(id, media));
        return id;
    }

    /** Opens a source on the caller's thread (it may close its descriptor afterwards). */
    private int loadSource(String path, java.io.FileDescriptor fd, long offset, long length,
            java.io.InputStream in) {
        try {
            return load(NativeAudio.nMedia(path, fd, offset, length, in));
        } catch (java.io.IOException e) {
            android.util.Log.e("SoundPool", "load failed: " + e.getMessage());
            return 0;
        }
    }

    private void decode(int id, long media) {
        long sample = 0;
        try {
            sample = NativeAudio.nDecodeSample(media);
        } catch (java.io.IOException e) {
            android.util.Log.e("SoundPool", "Unable to load sample " + id + ": " + e.getMessage());
        }
        boolean keep;
        synchronized (this) {
            keep = mRef.handle != 0 && mSounds.containsKey(id);
            if (keep && sample != 0) {
                mSounds.put(id, sample);
            } else if (keep) {
                mSounds.remove(id);
            }
        }
        if (!keep && sample != 0) {
            NativeAudio.nFreeSample(sample);
        }
        int status = sample != 0 ? 0 : 1;
        if (keep) {
            mHandler.post(() -> {
                OnLoadCompleteListener listener;
                synchronized (this) {
                    listener = mListener;
                }
                if (listener != null) {
                    listener.onLoadComplete(this, id, status);
                }
            });
        }
    }

    private void command(int op, int streamId, float a, float b) {
        synchronized (this) {
            if (mRef.handle != 0) {
                NativeAudio.nPoolCommand(mRef.handle, op, streamId, a, b);
            }
        }
    }
    @Deprecated public SoundPool(int p0, int p1, int p2) {
        this(p0, new AudioAttributes.Builder().setLegacyStreamType(p1).build());
    }
    public final void autoPause() {
        command(NativeAudio.POOL_AUTO_PAUSE, 0, 0f, 0f);
    }
    public final void autoResume() {
        command(NativeAudio.POOL_AUTO_RESUME, 0, 0f, 0f);
    }
    protected void finalize() {
        // Native resources are freed by a Cleaner.
    }
    public int load(String p0, int p1) {
        return loadSource(p0, null, 0, -1, null);
    }
    public int load(android.content.Context p0, int p1, int p2) {
        android.content.res.AssetFileDescriptor afd;
        try {
            afd = p0.getResources().openRawResourceFd(p1);
        } catch (android.content.res.Resources.NotFoundException e) {
            afd = null;
        }
        if (afd != null) {
            try {
                return loadSource(null, afd.getFileDescriptor(), afd.getStartOffset(),
                        afd.getLength(), null);
            } finally {
                try {
                    afd.close();
                } catch (java.io.IOException ignored) {
                    // The source holds its own duplicate.
                }
            }
        }
        // A compressed resource has no descriptor: decode from its stream.
        return loadSource(null, null, 0, -1, p0.getResources().openRawResource(p1));
    }
    public int load(android.content.res.AssetFileDescriptor p0, int p1) {
        if (p0 == null) {
            return 0;
        }
        return loadSource(null, p0.getFileDescriptor(), p0.getStartOffset(), p0.getLength(), null);
    }
    public int load(java.io.FileDescriptor p0, long p1, long p2, int p3) {
        return loadSource(null, p0, p1, p2, null);
    }
    public final void pause(int p0) {
        command(NativeAudio.POOL_PAUSE, p0, 0f, 0f);
    }
    public final int play(int p0, float p1, float p2, int p3, int p4, float p5) {
        synchronized (this) {
            Long sample = mSounds.get(p0);
            if (mRef.handle == 0 || sample == null || sample == 0) {
                return 0;
            }
            return NativeAudio.nPoolPlay(mRef.handle, sample, clamp(p1), clamp(p2), p3, p4, p5);
        }
    }
    public final void release() {
        long[] samples;
        synchronized (this) {
            long h = mRef.handle;
            if (h == 0) {
                return;
            }
            mRef.handle = 0;
            NativeAudio.nInterrupt(h);
            NativeAudio.nRelease(h);
            samples = mSounds.values().stream().mapToLong(Long::longValue).toArray();
            mSounds.clear();
        }
        for (long sample : samples) {
            if (sample != 0) {
                NativeAudio.nFreeSample(sample);
            }
        }
    }
    public final void resume(int p0) {
        command(NativeAudio.POOL_RESUME, p0, 0f, 0f);
    }
    public final void setLoop(int p0, int p1) {
        command(NativeAudio.POOL_LOOP, p0, p1, 0f);
    }
    public void setOnLoadCompleteListener(android.media.SoundPool.OnLoadCompleteListener p0) {
        synchronized (this) {
            mListener = p0;
        }
    }
    public final void setPriority(int p0, int p1) {
        command(NativeAudio.POOL_PRIORITY, p0, p1, 0f);
    }
    public final void setRate(int p0, float p1) {
        command(NativeAudio.POOL_RATE, p0, Math.max(0.5f, Math.min(p1, 2.0f)), 0f);
    }
    public final void setVolume(int p0, float p1, float p2) {
        command(NativeAudio.POOL_VOLUME, p0, clamp(p1), clamp(p2));
    }
    public final void stop(int p0) {
        command(NativeAudio.POOL_STOP, p0, 0f, 0f);
    }
    public final boolean unload(int p0) {
        Long sample;
        synchronized (this) {
            sample = mSounds.remove(p0);
        }
        if (sample == null) {
            return false;
        }
        if (sample != 0) {
            // Voices still playing it keep their own reference.
            NativeAudio.nFreeSample(sample);
        }
        return true;
    }
    private static float clamp(float volume) {
        return Math.max(0f, Math.min(volume, 1f));
    }
    public static class Builder {
        private int mMaxStreams = 1;
        private AudioAttributes mAttributes;
        public Builder() {
        }
        public android.media.SoundPool build() {
            AudioAttributes attributes = mAttributes != null ? mAttributes
                    : new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build();
            return new SoundPool(mMaxStreams, attributes);
        }
        public android.media.SoundPool.Builder setAudioAttributes(android.media.AudioAttributes p0) throws java.lang.IllegalArgumentException {
            if (p0 == null) {
                throw new IllegalArgumentException("Invalid null AudioAttributes");
            }
            mAttributes = p0;
            return this;
        }
        public android.media.SoundPool.Builder setAudioSessionId(int p0) {
            return this;
        }
        public android.media.SoundPool.Builder setContext(android.content.Context p0) {
            return this;
        }
        public android.media.SoundPool.Builder setMaxStreams(int p0) throws java.lang.IllegalArgumentException {
            if (p0 <= 0) {
                throw new IllegalArgumentException("Strictly positive value required for the maximum number of streams");
            }
            mMaxStreams = p0;
            return this;
        }
    }
    public static interface OnLoadCompleteListener {
        public void onLoadComplete(android.media.SoundPool p0, int p1, int p2);
    }
}
