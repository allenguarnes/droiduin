package android.media;

public class MediaPlayer implements android.media.AudioRouting, android.media.VolumeAutomation {
    public static final int MEDIA_ERROR_IO = -1004;
    public static final int MEDIA_ERROR_MALFORMED = -1007;
    public static final int MEDIA_ERROR_NOT_VALID_FOR_PROGRESSIVE_PLAYBACK = 200;
    public static final int MEDIA_ERROR_SERVER_DIED = 100;
    public static final int MEDIA_ERROR_TIMED_OUT = -110;
    public static final int MEDIA_ERROR_UNKNOWN = 1;
    public static final int MEDIA_ERROR_UNSUPPORTED = -1010;
    public static final int MEDIA_INFO_AUDIO_NOT_PLAYING = 804;
    public static final int MEDIA_INFO_BAD_INTERLEAVING = 800;
    public static final int MEDIA_INFO_BUFFERING_END = 702;
    public static final int MEDIA_INFO_BUFFERING_START = 701;
    public static final int MEDIA_INFO_METADATA_UPDATE = 802;
    public static final int MEDIA_INFO_NOT_SEEKABLE = 801;
    public static final int MEDIA_INFO_STARTED_AS_NEXT = 2;
    public static final int MEDIA_INFO_SUBTITLE_TIMED_OUT = 902;
    public static final int MEDIA_INFO_UNKNOWN = 1;
    public static final int MEDIA_INFO_UNSUPPORTED_SUBTITLE = 901;
    public static final int MEDIA_INFO_VIDEO_NOT_PLAYING = 805;
    public static final int MEDIA_INFO_VIDEO_RENDERING_START = 3;
    public static final int MEDIA_INFO_VIDEO_TRACK_LAGGING = 700;
    @Deprecated public static final String MEDIA_MIMETYPE_TEXT_SUBRIP = "application/x-subrip";
    public static final int PREPARE_DRM_STATUS_PREPARATION_ERROR = 3;
    public static final int PREPARE_DRM_STATUS_PROVISIONING_NETWORK_ERROR = 1;
    public static final int PREPARE_DRM_STATUS_PROVISIONING_SERVER_ERROR = 2;
    public static final int PREPARE_DRM_STATUS_SUCCESS = 0;
    public static final int SEEK_CLOSEST = 3;
    public static final int SEEK_CLOSEST_SYNC = 2;
    public static final int SEEK_NEXT_SYNC = 1;
    public static final int SEEK_PREVIOUS_SYNC = 0;
    public static final int VIDEO_SCALING_MODE_SCALE_TO_FIT = 1;
    public static final int VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING = 2;
    // Droiduin: audio-only player. A data source is opened when it is set (files, descriptors,
    // content streams) or at prepare (http(s), via HttpURLConnection on the preparing thread).
    // Each prepared source is a Session: a native decoder (WAV, Ogg Vorbis, MP3, FLAC; AAC and
    // Opus fail with MEDIA_ERROR_UNSUPPORTED) feeding a native output stream from a worker
    // thread, which also prepares asynchronously, seeks and drains at the end. Video is not
    // decoded: setDisplay/setSurface are accepted and ignored.
    private static final String TAG = "MediaPlayer";
    private static final int IDLE = 0;
    private static final int INITIALIZED = 1;
    private static final int PREPARING = 2;
    private static final int PREPARED = 3;
    private static final int STARTED = 4;
    private static final int PAUSED = 5;
    private static final int STOPPED = 6;
    private static final int COMPLETED = 7;
    private static final int ERROR = 8;
    private static final int END = 9;
    private static final int PUMP_FRAMES = 4096;
    private static final java.util.concurrent.atomic.AtomicInteger SESSION_IDS =
            new java.util.concurrent.atomic.AtomicInteger(1);

    private final Object mLock = new Object();
    private final android.os.Handler mHandler;
    private int mState = IDLE;
    private Session mSession;
    private AudioAttributes mAttributes;
    private int mAudioSessionId = SESSION_IDS.getAndIncrement();
    private boolean mLooping;
    private float mVolumeLeft = 1f;
    private float mVolumeRight = 1f;
    private OnPreparedListener mOnPrepared;
    private OnCompletionListener mOnCompletion;
    private OnErrorListener mOnError;
    private OnInfoListener mOnInfo;
    private OnSeekCompleteListener mOnSeekComplete;
    private OnBufferingUpdateListener mOnBufferingUpdate;
    private OnVideoSizeChangedListener mOnVideoSizeChanged;

    /** One opened data source and, once prepared, its decoder, stream and worker. */
    private final class Session implements Runnable {
        long media;
        final String url;
        final java.util.Map<String, String> headers;
        java.net.HttpURLConnection connection;
        long decoder;
        NativeAudio.StreamRef stream;
        int rate;
        int channels;
        long durationMs = -1;
        /** Position of stream frame 0, in ms. */
        long baseMs;
        long seekMs = -1;
        /** Whether the pending seek came from seekTo (and reports onSeekComplete). */
        boolean seekNotifies;
        boolean prepareRequested;
        boolean eof;
        boolean quit;
        Thread worker;

        Session(long media, String url, java.util.Map<String, String> headers) {
            this.media = media;
            this.url = url;
            this.headers = headers;
        }

        /** Opens the decoder and stream; the caller doesn't hold mLock (http may block). */
        void open() throws java.io.IOException {
            long m;
            synchronized (mLock) {
                m = media;
                media = 0;
            }
            if (m == 0) {
                m = openUrl();
            }
            long d = NativeAudio.nOpen(m);
            long[] info = new long[3];
            NativeAudio.nInfo(d, info);
            int streamType = AudioAttributes.toLegacyStreamType(mAttributes);
            int r = (int) info[0];
            int ch = (int) info[1];
            // Half a second of float PCM: few decoder wakeups, quick enough seeks.
            long s = NativeAudio.nCreateTrack(NativeAudio.F32, ch, r, streamType, false,
                    r / 2 * ch * 4, Math.max(256, r / 25));
            synchronized (mLock) {
                decoder = d;
                stream = new NativeAudio.StreamRef(s);
                rate = r;
                channels = ch;
                durationMs = info[2];
                NativeAudio.nSetVolume(s, mVolumeLeft, mVolumeRight);
            }
        }

        private long openUrl() throws java.io.IOException {
            if (url == null) {
                throw new java.io.IOException("No data source");
            }
            java.net.HttpURLConnection c =
                    (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            if (headers != null) {
                for (java.util.Map.Entry<String, String> e : headers.entrySet()) {
                    c.setRequestProperty(e.getKey(), e.getValue());
                }
            }
            synchronized (mLock) {
                connection = c;
                if (quit) {
                    c.disconnect();
                    throw new java.io.IOException("released");
                }
            }
            int code = c.getResponseCode();
            if (code >= 400) {
                throw new java.io.IOException("HTTP " + code + " for " + url);
            }
            String type = c.getContentType();
            if (type != null) {
                String t = type.toLowerCase(java.util.Locale.ROOT);
                if (t.contains("aac") || t.contains("mp4") || t.contains("m4a")) {
                    c.disconnect();
                    throw new java.io.IOException("AAC not supported");
                }
            }
            return NativeAudio.nMedia(null, null, 0, -1, c.getInputStream());
        }

        long positionMs() {
            if (seekMs >= 0) {
                return seekMs;
            }
            if (stream == null || rate == 0) {
                return baseMs;
            }
            long ms = baseMs + NativeAudio.nPosition(stream.handle) * 1000 / rate;
            if (durationMs > 0 && mLooping) {
                ms %= durationMs;
            } else if (durationMs > 0) {
                ms = Math.min(ms, durationMs);
            }
            return ms;
        }

        /** Stops output now and drops what is queued (wakes a blocked pump). */
        void haltOutput() {
            if (stream != null) {
                NativeAudio.nPause(stream.handle);
                NativeAudio.nFlush(stream.handle);
            }
        }

        void startWorker() {
            if (worker == null) {
                worker = new Thread(this, "MediaPlayer");
                worker.setDaemon(true);
                worker.start();
            }
        }

        /** Ends this session: the worker (or the caller, without one) frees the natives. */
        void close() {
            boolean free;
            synchronized (mLock) {
                quit = true;
                if (stream != null) {
                    NativeAudio.nInterrupt(stream.handle);
                }
                if (connection != null) {
                    connection.disconnect();
                }
                mLock.notifyAll();
                free = worker == null;
            }
            if (free) {
                freeNatives();
            }
        }

        private void freeNatives() {
            synchronized (mLock) {
                if (stream != null) {
                    NativeAudio.nInterrupt(stream.handle);
                    NativeAudio.nRelease(stream.handle);
                    stream = null;
                }
                if (decoder != 0) {
                    NativeAudio.nClose(decoder);
                    decoder = 0;
                }
                if (media != 0) {
                    NativeAudio.nMediaFree(media);
                    media = 0;
                }
            }
        }

        @Override
        public void run() {
            try {
                loop();
            } finally {
                freeNatives();
            }
        }

        private void loop() {
            final int prepare = 0;
            final int seek = 1;
            final int pump = 2;
            final int drain = 3;
            while (true) {
                int action;
                long target = 0;
                synchronized (mLock) {
                    while (true) {
                        if (quit) {
                            return;
                        }
                        if (prepareRequested) {
                            prepareRequested = false;
                            action = prepare;
                            break;
                        }
                        if (seekMs >= 0 && decoder != 0) {
                            action = seek;
                            target = seekMs;
                            break;
                        }
                        if (mSession == this && mState == STARTED && decoder != 0) {
                            action = eof ? drain : pump;
                            break;
                        }
                        try {
                            mLock.wait();
                        } catch (InterruptedException e) {
                            return;
                        }
                    }
                }
                switch (action) {
                    case prepare:
                        try {
                            open();
                            post(this, () -> prepared(this));
                        } catch (java.io.IOException e) {
                            post(this, () -> failed(this, e));
                        }
                        break;
                    case seek:
                        doSeek(target);
                        break;
                    case pump:
                        doPump();
                        break;
                    default:
                        doDrain();
                        break;
                }
            }
        }

        private void doSeek(long target) {
            boolean ok = true;
            try {
                NativeAudio.nSeek(decoder, target);
            } catch (java.io.IOException e) {
                ok = false;
                android.util.Log.w(TAG, "seekTo(" + target + "): " + e.getMessage());
            }
            boolean notify;
            synchronized (mLock) {
                notify = seekNotifies;
                if (seekMs == target) {
                    seekMs = -1;
                }
                if (ok) {
                    baseMs = target;
                    eof = false;
                }
                if (mState == STARTED) {
                    NativeAudio.nPlay(stream.handle);
                }
            }
            if (!notify) {
                return;
            }
            post(this, () -> {
                OnSeekCompleteListener l = mOnSeekComplete;
                if (l != null) {
                    l.onSeekComplete(MediaPlayer.this);
                }
            });
        }

        private void doPump() {
            int n;
            try {
                n = NativeAudio.nPump(decoder, stream.handle, PUMP_FRAMES);
            } catch (java.io.IOException e) {
                synchronized (mLock) {
                    if (quit) {
                        return;
                    }
                }
                synchronized (mLock) {
                    if (mSession == this) {
                        mState = ERROR;
                    }
                }
                post(this, () -> failed(this, e));
                return;
            }
            if (n != 0) {
                return;
            }
            synchronized (mLock) {
                if (mLooping && seekMs < 0) {
                    try {
                        NativeAudio.nSeek(decoder, 0);
                        return;
                    } catch (java.io.IOException e) {
                        android.util.Log.w(TAG, "loop: " + e.getMessage());
                    }
                }
                eof = true;
                NativeAudio.nStop(stream.handle);
            }
        }

        private void doDrain() {
            synchronized (mLock) {
                int state = NativeAudio.nState(stream.handle);
                if (state == NativeAudio.PLAYING) {
                    // Resumed while draining: stop again so the stream drains.
                    NativeAudio.nStop(stream.handle);
                } else if (state == NativeAudio.STOPPED) {
                    baseMs = durationMs > 0 ? durationMs : positionMs();
                    post(this, () -> completed(this));
                    eof = false;
                    mState = COMPLETED;
                    return;
                }
                try {
                    mLock.wait(10);
                } catch (InterruptedException e) {
                    quit = true;
                }
            }
        }
    }

    /** Posts {@code r} to the player's handler unless {@code s} was replaced meanwhile. */
    private void post(Session s, Runnable r) {
        mHandler.post(() -> {
            synchronized (mLock) {
                if (mSession != s || mState == END) {
                    return;
                }
            }
            r.run();
        });
    }

    private void prepared(Session s) {
        synchronized (mLock) {
            if (mState != PREPARING) {
                return;
            }
            mState = PREPARED;
        }
        notifyPrepared();
    }

    private void notifyPrepared() {
        OnPreparedListener l = mOnPrepared;
        if (l != null) {
            l.onPrepared(this);
        }
    }

    private void completed(Session s) {
        OnCompletionListener l = mOnCompletion;
        if (l != null) {
            l.onCompletion(this);
        }
    }

    private static int errorExtra(java.io.IOException e) {
        String m = String.valueOf(e.getMessage());
        if (m.contains("not supported") || m.contains("unrecognized")) {
            return MEDIA_ERROR_UNSUPPORTED;
        }
        if (m.contains("malformed")) {
            return MEDIA_ERROR_MALFORMED;
        }
        return e instanceof java.net.SocketTimeoutException ? MEDIA_ERROR_TIMED_OUT
                : MEDIA_ERROR_IO;
    }

    private void failed(Session s, java.io.IOException e) {
        android.util.Log.e(TAG, "error (1, " + errorExtra(e) + "): " + e.getMessage());
        synchronized (mLock) {
            mState = ERROR;
            s.haltOutput();
        }
        OnErrorListener l = mOnError;
        boolean handled = l != null && l.onError(this, MEDIA_ERROR_UNKNOWN, errorExtra(e));
        OnCompletionListener c = mOnCompletion;
        if (!handled && c != null) {
            c.onCompletion(this);
        }
    }

    private void requireState(String op, int... allowed) {
        for (int a : allowed) {
            if (mState == a) {
                return;
            }
        }
        throw new IllegalStateException(op + " called in state " + mState);
    }

    /** Sets a new source (opened media handle and/or URL) in the IDLE state. */
    private void setSource(long media, String url, java.util.Map<String, String> headers) {
        synchronized (mLock) {
            if (mState != IDLE) {
                if (media != 0) {
                    NativeAudio.nMediaFree(media);
                }
                throw new IllegalStateException("setDataSource called in state " + mState);
            }
            mSession = new Session(media, url, headers);
            mState = INITIALIZED;
        }
    }

    private void setPath(String path, java.util.Map<String, String> headers) throws java.io.IOException {
        if (path == null) {
            throw new IllegalArgumentException("null path");
        }
        String lower = path.toLowerCase(java.util.Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            setSource(0, path, headers);
            return;
        }
        if (lower.startsWith("file://")) {
            path = android.net.Uri.parse(path).getPath();
        }
        synchronized (mLock) {
            if (mState != IDLE) {
                throw new IllegalStateException("setDataSource called in state " + mState);
            }
        }
        setSource(NativeAudio.nMedia(path, null, 0, -1, null), null, null);
    }

    private void endSession(int newState) {
        Session s;
        synchronized (mLock) {
            s = mSession;
            mSession = null;
            mState = newState;
        }
        if (s != null) {
            s.close();
        }
    }
    public MediaPlayer() {
        android.os.Looper looper = android.os.Looper.myLooper();
        mHandler = new android.os.Handler(
                looper != null ? looper : android.os.Looper.getMainLooper());
        mAttributes = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
    }
    public MediaPlayer(android.content.Context p0) {
        this();
    }
    public void addOnRoutingChangedListener(android.media.AudioRouting.OnRoutingChangedListener p0, android.os.Handler p1) {
        // The output never changes route.
    }
    public void addTimedTextSource(String p0, String p1) throws java.io.IOException, java.lang.IllegalArgumentException, java.lang.IllegalStateException {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#addTimedTextSource(java.lang.String,java.lang.String)");
    }
    public void addTimedTextSource(android.content.Context p0, android.net.Uri p1, String p2) throws java.io.IOException, java.lang.IllegalArgumentException, java.lang.IllegalStateException {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#addTimedTextSource(android.content.Context,android.net.Uri,java.lang.String)");
    }
    public void addTimedTextSource(java.io.FileDescriptor p0, String p1) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#addTimedTextSource(java.io.FileDescriptor,java.lang.String)");
    }
    public void addTimedTextSource(java.io.FileDescriptor p0, long p1, long p2, String p3) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#addTimedTextSource(java.io.FileDescriptor,long,long,java.lang.String)");
    }
    public void attachAuxEffect(int p0) {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#attachAuxEffect(int)");
    }
    public void clearOnMediaTimeDiscontinuityListener() {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#clearOnMediaTimeDiscontinuityListener()");
    }
    public void clearOnSubtitleDataListener() {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#clearOnSubtitleDataListener()");
    }
    public static android.media.MediaPlayer create(android.content.Context p0, android.net.Uri p1) {
        return create(p0, p1, null, null, 0);
    }
    public static android.media.MediaPlayer create(android.content.Context p0, android.net.Uri p1, android.view.SurfaceHolder p2) {
        return create(p0, p1, p2, null, 0);
    }
    public static android.media.MediaPlayer create(android.content.Context p0, android.net.Uri p1, android.view.SurfaceHolder p2, android.media.AudioAttributes p3, int p4) {
        MediaPlayer mp = new MediaPlayer();
        try {
            if (p3 != null) {
                mp.setAudioAttributes(p3);
            }
            mp.setDataSource(p0, p1);
            mp.prepare();
            return mp;
        } catch (java.io.IOException | RuntimeException e) {
            android.util.Log.d(TAG, "create failed: " + e);
            mp.release();
            return null;
        }
    }
    public static android.media.MediaPlayer create(android.content.Context p0, int p1) {
        return create(p0, p1, null, 0);
    }
    public static android.media.MediaPlayer create(android.content.Context p0, int p1, android.media.AudioAttributes p2, int p3) {
        MediaPlayer mp = new MediaPlayer();
        try (android.content.res.AssetFileDescriptor afd =
                p0.getResources().openRawResourceFd(p1)) {
            if (afd == null) {
                return null;
            }
            if (p2 != null) {
                mp.setAudioAttributes(p2);
            }
            mp.setDataSource(afd);
            mp.prepare();
            return mp;
        } catch (java.io.IOException | RuntimeException e) {
            android.util.Log.d(TAG, "create failed: " + e);
            mp.release();
            return null;
        }
    }
    public android.media.VolumeShaper createVolumeShaper(android.media.VolumeShaper.Configuration p0) {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#createVolumeShaper(android.media.VolumeShaper.Configuration)");
    }
    public void deselectTrack(int p0) throws java.lang.IllegalStateException {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#deselectTrack(int)");
    }
    protected void finalize() {
        // Sessions end in release()/reset().
    }
    public int getAudioSessionId() {
        return mAudioSessionId;
    }
    public int getCurrentPosition() {
        synchronized (mLock) {
            Session s = mSession;
            if (s == null || mState == IDLE || mState == INITIALIZED || mState == PREPARING) {
                return 0;
            }
            if (mState == COMPLETED) {
                return (int) s.baseMs;
            }
            return (int) s.positionMs();
        }
    }
    public android.media.MediaPlayer.DrmInfo getDrmInfo() {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#getDrmInfo()");
    }
    public String getDrmPropertyString(String p0) throws android.media.MediaPlayer.NoDrmSchemeException {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#getDrmPropertyString(java.lang.String)");
    }
    public int getDuration() {
        synchronized (mLock) {
            Session s = mSession;
            if (s == null || mState == IDLE || mState == INITIALIZED || mState == PREPARING
                    || mState == ERROR) {
                return 0;
            }
            return (int) s.durationMs;
        }
    }
    public android.media.MediaDrm.KeyRequest getKeyRequest(byte[] p0, byte[] p1, String p2, int p3, java.util.Map<java.lang.String, java.lang.String> p4) throws android.media.MediaPlayer.NoDrmSchemeException {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#getKeyRequest(byte[],byte[],java.lang.String,int,java.util.Map)");
    }
    public android.os.PersistableBundle getMetrics() {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#getMetrics()");
    }
    public android.media.PlaybackParams getPlaybackParams() {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#getPlaybackParams()");
    }
    public android.media.AudioDeviceInfo getPreferredDevice() {
        return null;
    }
    public android.media.AudioDeviceInfo getRoutedDevice() {
        return null;
    }
    public java.util.List<android.media.AudioDeviceInfo> getRoutedDevices() {
        return java.util.Collections.emptyList();
    }
    public int getSelectedTrack(int p0) throws java.lang.IllegalStateException {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#getSelectedTrack(int)");
    }
    public android.media.SyncParams getSyncParams() {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#getSyncParams()");
    }
    public android.media.MediaTimestamp getTimestamp() {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#getTimestamp()");
    }
    public android.media.MediaPlayer.TrackInfo[] getTrackInfo() throws java.lang.IllegalStateException {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#getTrackInfo()");
    }
    public int getVideoHeight() {
        return 0;
    }
    public int getVideoWidth() {
        return 0;
    }
    public boolean isLooping() {
        return mLooping;
    }
    public boolean isPlaying() {
        synchronized (mLock) {
            return mState == STARTED;
        }
    }
    public void pause() throws java.lang.IllegalStateException {
        synchronized (mLock) {
            requireState("pause", STARTED, PAUSED, COMPLETED);
            if (mState == STARTED) {
                mState = PAUSED;
                NativeAudio.nPause(mSession.stream.handle);
            }
        }
    }
    public void prepare() throws java.io.IOException, java.lang.IllegalStateException {
        Session s;
        synchronized (mLock) {
            requireState("prepare", INITIALIZED, STOPPED);
            s = mSession;
            if (mState == STOPPED) {
                mState = PREPARING;
                s.seekMs = 0;
                s.seekNotifies = false;
                s.startWorker();
                mLock.notifyAll();
            } else {
                mState = PREPARING;
            }
        }
        if (s.decoder == 0) {
            try {
                s.open();
            } catch (java.io.IOException e) {
                synchronized (mLock) {
                    mState = ERROR;
                }
                throw e;
            }
        }
        synchronized (mLock) {
            if (mState == PREPARING) {
                mState = PREPARED;
            }
        }
        // As AOSP, a synchronous prepare also reports onPrepared.
        post(s, this::notifyPrepared);
    }
    public void prepareAsync() throws java.lang.IllegalStateException {
        synchronized (mLock) {
            requireState("prepareAsync", INITIALIZED, STOPPED);
            Session s = mSession;
            mState = PREPARING;
            if (s.decoder != 0) {
                s.seekMs = 0;
                s.seekNotifies = false;
                post(s, () -> prepared(s));
            } else {
                s.prepareRequested = true;
            }
            s.startWorker();
            mLock.notifyAll();
        }
    }
    public void prepareDrm(java.util.UUID p0) throws android.media.MediaPlayer.ProvisioningNetworkErrorException, android.media.MediaPlayer.ProvisioningServerErrorException, android.media.ResourceBusyException, android.media.UnsupportedSchemeException {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#prepareDrm(java.util.UUID)");
    }
    public byte[] provideKeyResponse(byte[] p0, byte[] p1) throws android.media.DeniedByServerException, android.media.MediaPlayer.NoDrmSchemeException {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#provideKeyResponse(byte[],byte[])");
    }
    public void release() {
        mOnPrepared = null;
        mOnCompletion = null;
        mOnError = null;
        mOnInfo = null;
        mOnSeekComplete = null;
        mOnBufferingUpdate = null;
        endSession(END);
    }
    public void releaseDrm() throws android.media.MediaPlayer.NoDrmSchemeException {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#releaseDrm()");
    }
    public void removeOnRoutingChangedListener(android.media.AudioRouting.OnRoutingChangedListener p0) {
        // The output never changes route.
    }
    public void reset() {
        endSession(IDLE);
    }
    public void restoreKeys(byte[] p0) throws android.media.MediaPlayer.NoDrmSchemeException {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#restoreKeys(byte[])");
    }
    public void seekTo(long p0, int p1) {
        seekTo((int) Math.min(Integer.MAX_VALUE, Math.max(0, p0)));
    }
    public void seekTo(int p0) throws java.lang.IllegalStateException {
        synchronized (mLock) {
            requireState("seekTo", PREPARED, STARTED, PAUSED, COMPLETED);
            Session s = mSession;
            long target = Math.max(0, p0);
            if (s.durationMs > 0) {
                target = Math.min(target, s.durationMs);
            }
            s.haltOutput();
            s.seekMs = target;
            s.seekNotifies = true;
            s.eof = false;
            if (mState == COMPLETED) {
                mState = PAUSED;
            }
            s.startWorker();
            mLock.notifyAll();
        }
    }
    public void selectTrack(int p0) throws java.lang.IllegalStateException {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#selectTrack(int)");
    }
    public void setAudioAttributes(android.media.AudioAttributes p0) throws java.lang.IllegalArgumentException {
        if (p0 == null) {
            throw new IllegalArgumentException("Cannot set AudioAttributes to null");
        }
        mAttributes = p0;
    }
    public void setAudioSessionId(int p0) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException {
        synchronized (mLock) {
            requireState("setAudioSessionId", IDLE);
            mAudioSessionId = p0;
        }
    }
    @Deprecated public void setAudioStreamType(int p0) {
        mAttributes = new AudioAttributes.Builder().setLegacyStreamType(p0).build();
    }
    public void setAuxEffectSendLevel(float p0) {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#setAuxEffectSendLevel(float)");
    }
    public void setDataSource(android.content.Context p0, android.net.Uri p1) throws java.io.IOException, java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.SecurityException {
        setDataSource(p0, p1, (java.util.Map<String, String>) null);
    }
    public void setDataSource(android.content.Context p0, android.net.Uri p1, java.util.Map<java.lang.String, java.lang.String> p2, java.util.List<java.net.HttpCookie> p3) throws java.io.IOException {
        setDataSource(p0, p1, p2);
    }
    public void setDataSource(android.content.Context p0, android.net.Uri p1, java.util.Map<java.lang.String, java.lang.String> p2) throws java.io.IOException, java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.SecurityException {
        if (p1 == null) {
            throw new IllegalArgumentException("null uri");
        }
        String scheme = p1.getScheme();
        if (scheme == null || "file".equals(scheme)) {
            setPath(p1.getPath(), null);
            return;
        }
        if ("http".equals(scheme) || "https".equals(scheme)) {
            setPath(p1.toString(), p2);
            return;
        }
        if ("android.resource".equals(scheme)) {
            String last = p1.getLastPathSegment();
            if (last != null && last.matches("\\d+")) {
                try (android.content.res.AssetFileDescriptor afd =
                        p0.getResources().openRawResourceFd(Integer.parseInt(last))) {
                    setDataSource(afd);
                    return;
                } catch (android.content.res.Resources.NotFoundException e) {
                    // Compressed: fall through to the stream.
                }
            }
        }
        java.io.InputStream in = p0.getContentResolver().openInputStream(p1);
        if (in == null) {
            throw new java.io.FileNotFoundException(p1.toString());
        }
        setSource(NativeAudio.nMedia(null, null, 0, -1, in), null, null);
    }
    public void setDataSource(String p0) throws java.io.IOException, java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.SecurityException {
        setPath(p0, null);
    }
    public void setDataSource(android.content.res.AssetFileDescriptor p0) throws java.io.IOException, java.lang.IllegalArgumentException, java.lang.IllegalStateException {
        if (p0 == null) {
            throw new IllegalArgumentException("null afd");
        }
        setDataSource(p0.getFileDescriptor(), p0.getStartOffset(), p0.getDeclaredLength());
    }
    public void setDataSource(java.io.FileDescriptor p0) throws java.io.IOException, java.lang.IllegalArgumentException, java.lang.IllegalStateException {
        setDataSource(p0, 0, -1);
    }
    public void setDataSource(java.io.FileDescriptor p0, long p1, long p2) throws java.io.IOException, java.lang.IllegalArgumentException, java.lang.IllegalStateException {
        if (p0 == null) {
            throw new IllegalArgumentException("null fd");
        }
        synchronized (mLock) {
            if (mState != IDLE) {
                throw new IllegalStateException("setDataSource called in state " + mState);
            }
        }
        setSource(NativeAudio.nMedia(null, p0, p1, p2, null), null, null);
    }
    public void setDataSource(android.media.MediaDataSource p0) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#setDataSource(android.media.MediaDataSource)");
    }
    public void setDisplay(android.view.SurfaceHolder p0) {
        // Audio only: no video output.
    }
    public void setDrmPropertyString(String p0, String p1) throws android.media.MediaPlayer.NoDrmSchemeException {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#setDrmPropertyString(java.lang.String,java.lang.String)");
    }
    public void setLooping(boolean p0) {
        mLooping = p0;
    }
    public void setNextMediaPlayer(android.media.MediaPlayer p0) {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#setNextMediaPlayer(android.media.MediaPlayer)");
    }
    public void setOnBufferingUpdateListener(android.media.MediaPlayer.OnBufferingUpdateListener p0) {
        mOnBufferingUpdate = p0;
    }
    public void setOnCompletionListener(android.media.MediaPlayer.OnCompletionListener p0) {
        mOnCompletion = p0;
    }
    public void setOnDrmConfigHelper(android.media.MediaPlayer.OnDrmConfigHelper p0) {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#setOnDrmConfigHelper(android.media.MediaPlayer.OnDrmConfigHelper)");
    }
    public void setOnDrmInfoListener(android.media.MediaPlayer.OnDrmInfoListener p0) {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#setOnDrmInfoListener(android.media.MediaPlayer.OnDrmInfoListener)");
    }
    public void setOnDrmInfoListener(android.media.MediaPlayer.OnDrmInfoListener p0, android.os.Handler p1) {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#setOnDrmInfoListener(android.media.MediaPlayer.OnDrmInfoListener,android.os.Handler)");
    }
    public void setOnDrmPreparedListener(android.media.MediaPlayer.OnDrmPreparedListener p0) {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#setOnDrmPreparedListener(android.media.MediaPlayer.OnDrmPreparedListener)");
    }
    public void setOnDrmPreparedListener(android.media.MediaPlayer.OnDrmPreparedListener p0, android.os.Handler p1) {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#setOnDrmPreparedListener(android.media.MediaPlayer.OnDrmPreparedListener,android.os.Handler)");
    }
    public void setOnErrorListener(android.media.MediaPlayer.OnErrorListener p0) {
        mOnError = p0;
    }
    public void setOnInfoListener(android.media.MediaPlayer.OnInfoListener p0) {
        mOnInfo = p0;
    }
    public void setOnMediaTimeDiscontinuityListener(android.media.MediaPlayer.OnMediaTimeDiscontinuityListener p0, android.os.Handler p1) {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#setOnMediaTimeDiscontinuityListener(android.media.MediaPlayer.OnMediaTimeDiscontinuityListener,android.os.Handler)");
    }
    public void setOnMediaTimeDiscontinuityListener(android.media.MediaPlayer.OnMediaTimeDiscontinuityListener p0) {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#setOnMediaTimeDiscontinuityListener(android.media.MediaPlayer.OnMediaTimeDiscontinuityListener)");
    }
    public void setOnPreparedListener(android.media.MediaPlayer.OnPreparedListener p0) {
        mOnPrepared = p0;
    }
    public void setOnSeekCompleteListener(android.media.MediaPlayer.OnSeekCompleteListener p0) {
        mOnSeekComplete = p0;
    }
    public void setOnSubtitleDataListener(android.media.MediaPlayer.OnSubtitleDataListener p0, android.os.Handler p1) {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#setOnSubtitleDataListener(android.media.MediaPlayer.OnSubtitleDataListener,android.os.Handler)");
    }
    public void setOnSubtitleDataListener(android.media.MediaPlayer.OnSubtitleDataListener p0) {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#setOnSubtitleDataListener(android.media.MediaPlayer.OnSubtitleDataListener)");
    }
    public void setOnTimedMetaDataAvailableListener(android.media.MediaPlayer.OnTimedMetaDataAvailableListener p0) {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#setOnTimedMetaDataAvailableListener(android.media.MediaPlayer.OnTimedMetaDataAvailableListener)");
    }
    public void setOnTimedTextListener(android.media.MediaPlayer.OnTimedTextListener p0) {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#setOnTimedTextListener(android.media.MediaPlayer.OnTimedTextListener)");
    }
    public void setOnVideoSizeChangedListener(android.media.MediaPlayer.OnVideoSizeChangedListener p0) {
        mOnVideoSizeChanged = p0;
    }
    public void setPlaybackParams(android.media.PlaybackParams p0) {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#setPlaybackParams(android.media.PlaybackParams)");
    }
    public boolean setPreferredDevice(android.media.AudioDeviceInfo p0) {
        return p0 == null;
    }
    public void setScreenOnWhilePlaying(boolean p0) {
        // No screen lock to hold.
    }
    public void setSurface(android.view.Surface p0) {
        // Audio only: no video output.
    }
    public void setSyncParams(android.media.SyncParams p0) {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#setSyncParams(android.media.SyncParams)");
    }
    public void setVideoScalingMode(int p0) {
        throw new droiduin.NotImplemented("android.media.MediaPlayer#setVideoScalingMode(int)");
    }
    public void setVolume(float p0, float p1) {
        synchronized (mLock) {
            mVolumeLeft = Math.max(0f, Math.min(p0, 1f));
            mVolumeRight = Math.max(0f, Math.min(p1, 1f));
            Session s = mSession;
            if (s != null && s.stream != null) {
                NativeAudio.nSetVolume(s.stream.handle, mVolumeLeft, mVolumeRight);
            }
        }
    }
    public void setWakeMode(android.content.Context p0, int p1) {
        // No wake locks on the desktop.
    }
    public void start() throws java.lang.IllegalStateException {
        synchronized (mLock) {
            requireState("start", PREPARED, STARTED, PAUSED, COMPLETED);
            Session s = mSession;
            if (mState == COMPLETED) {
                // Play again from the start.
                s.haltOutput();
                s.seekMs = 0;
                s.seekNotifies = false;
                s.eof = false;
            }
            mState = STARTED;
            if (s.seekMs < 0) {
                NativeAudio.nPlay(s.stream.handle);
            }
            s.startWorker();
            mLock.notifyAll();
        }
    }
    public void stop() throws java.lang.IllegalStateException {
        synchronized (mLock) {
            requireState("stop", PREPARED, STARTED, PAUSED, COMPLETED, STOPPED);
            Session s = mSession;
            s.haltOutput();
            s.eof = false;
            s.baseMs = 0;
            mState = STOPPED;
        }
    }
    public static final class DrmInfo {
        DrmInfo() {
        }
        public java.util.Map<java.util.UUID, byte[]> getPssh() {
            throw new droiduin.NotImplemented("android.media.MediaPlayer.DrmInfo#getPssh()");
        }
        public java.util.UUID[] getSupportedSchemes() {
            throw new droiduin.NotImplemented("android.media.MediaPlayer.DrmInfo#getSupportedSchemes()");
        }
    }
    public static final class MetricsConstants {
        public static final String CODEC_AUDIO = "android.media.mediaplayer.audio.codec";
        public static final String CODEC_VIDEO = "android.media.mediaplayer.video.codec";
        public static final String DURATION = "android.media.mediaplayer.durationMs";
        public static final String ERRORS = "android.media.mediaplayer.err";
        public static final String ERROR_CODE = "android.media.mediaplayer.errcode";
        public static final String FRAMES = "android.media.mediaplayer.frames";
        public static final String FRAMES_DROPPED = "android.media.mediaplayer.dropped";
        public static final String HEIGHT = "android.media.mediaplayer.height";
        public static final String MIME_TYPE_AUDIO = "android.media.mediaplayer.audio.mime";
        public static final String MIME_TYPE_VIDEO = "android.media.mediaplayer.video.mime";
        public static final String PLAYING = "android.media.mediaplayer.playingMs";
        public static final String WIDTH = "android.media.mediaplayer.width";
        MetricsConstants() {
        }
    }
    public static final class NoDrmSchemeException extends android.media.MediaDrmException {
        public NoDrmSchemeException(String p0) {
            super(p0);
        }
    }
    public static interface OnBufferingUpdateListener {
        public void onBufferingUpdate(android.media.MediaPlayer p0, int p1);
    }
    public static interface OnCompletionListener {
        public void onCompletion(android.media.MediaPlayer p0);
    }
    public static interface OnDrmConfigHelper {
        public void onDrmConfig(android.media.MediaPlayer p0);
    }
    public static interface OnDrmInfoListener {
        public void onDrmInfo(android.media.MediaPlayer p0, android.media.MediaPlayer.DrmInfo p1);
    }
    public static interface OnDrmPreparedListener {
        public void onDrmPrepared(android.media.MediaPlayer p0, int p1);
    }
    public static interface OnErrorListener {
        public boolean onError(android.media.MediaPlayer p0, int p1, int p2);
    }
    public static interface OnInfoListener {
        public boolean onInfo(android.media.MediaPlayer p0, int p1, int p2);
    }
    public static interface OnMediaTimeDiscontinuityListener {
        public void onMediaTimeDiscontinuity(android.media.MediaPlayer p0, android.media.MediaTimestamp p1);
    }
    public static interface OnPreparedListener {
        public void onPrepared(android.media.MediaPlayer p0);
    }
    public static interface OnSeekCompleteListener {
        public void onSeekComplete(android.media.MediaPlayer p0);
    }
    public static interface OnSubtitleDataListener {
        public void onSubtitleData(android.media.MediaPlayer p0, android.media.SubtitleData p1);
    }
    public static interface OnTimedMetaDataAvailableListener {
        public void onTimedMetaDataAvailable(android.media.MediaPlayer p0, android.media.TimedMetaData p1);
    }
    public static interface OnTimedTextListener {
        public void onTimedText(android.media.MediaPlayer p0, android.media.TimedText p1);
    }
    public static interface OnVideoSizeChangedListener {
        public void onVideoSizeChanged(android.media.MediaPlayer p0, int p1, int p2);
    }
    public static final class ProvisioningNetworkErrorException extends android.media.MediaDrmException {
        public ProvisioningNetworkErrorException(String p0) {
            super(p0);
        }
    }
    public static final class ProvisioningServerErrorException extends android.media.MediaDrmException {
        public ProvisioningServerErrorException(String p0) {
            super(p0);
        }
    }
    public static class TrackInfo implements android.os.Parcelable {
        public static final int MEDIA_TRACK_TYPE_AUDIO = 2;
        public static final int MEDIA_TRACK_TYPE_METADATA = 5;
        public static final int MEDIA_TRACK_TYPE_SUBTITLE = 4;
        public static final int MEDIA_TRACK_TYPE_TIMEDTEXT = 3;
        public static final int MEDIA_TRACK_TYPE_UNKNOWN = 0;
        public static final int MEDIA_TRACK_TYPE_VIDEO = 1;
        TrackInfo() {
        }
        public int describeContents() {
            throw new droiduin.NotImplemented("android.media.MediaPlayer.TrackInfo#describeContents()");
        }
        public android.media.MediaFormat getFormat() {
            throw new droiduin.NotImplemented("android.media.MediaPlayer.TrackInfo#getFormat()");
        }
        public String getLanguage() {
            throw new droiduin.NotImplemented("android.media.MediaPlayer.TrackInfo#getLanguage()");
        }
        public int getTrackType() {
            throw new droiduin.NotImplemented("android.media.MediaPlayer.TrackInfo#getTrackType()");
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.media.MediaPlayer.TrackInfo#writeToParcel(android.os.Parcel,int)");
        }
    }
}
