package android.media;

public final class MediaExtractor {
    public static final int SAMPLE_FLAG_ENCRYPTED = 2;
    public static final int SAMPLE_FLAG_PARTIAL_FRAME = 4;
    public static final int SAMPLE_FLAG_SYNC = 1;
    public static final int SEEK_TO_CLOSEST_SYNC = 2;
    public static final int SEEK_TO_NEXT_SYNC = 1;
    public static final int SEEK_TO_PREVIOUS_SYNC = 0;
    // Droiduin: demuxing over the system FFmpeg's libavformat (NativeCodec / natives/codec.rs)
    // through our own I/O: files and descriptors natively, HTTP(S) and content URIs as Java
    // InputStreams (not seekable). Samples come in Android's framing (Annex-B H.264/HEVC, raw
    // AAC with csd-0).
    private static final class NativeRef implements Runnable {
        volatile long handle;
        java.net.HttpURLConnection connection;

        @Override
        public void run() {
            long h = handle;
            handle = 0;
            if (h != 0) {
                NativeCodec.nExtractorFree(h);
            }
            if (connection != null) {
                connection.disconnect();
                connection = null;
            }
        }
    }

    private final NativeRef mRef = new NativeRef();
    private final long[] mSample = new long[4];

    public MediaExtractor() {
        NativeAudio.CLEANER.register(this, mRef);
    }

    private long handle() {
        long h = mRef.handle;
        if (h == 0) {
            throw new IllegalStateException("no data source");
        }
        return h;
    }

    /**
     * Opens a {@code NativeAudio.nMedia} handle (consumed) read through {@code connection}
     * (or null), replacing any previous source.
     */
    void open(long media, java.net.HttpURLConnection connection)
            throws java.io.IOException {
        long h;
        try {
            h = NativeCodec.nExtractorOpen(media);
        } catch (java.io.IOException | RuntimeException e) {
            if (connection != null) {
                connection.disconnect();
            }
            throw e;
        }
        release();
        mRef.handle = h;
        mRef.connection = connection;
    }

    private void openUrl(String url, java.util.Map<String, String> headers)
            throws java.io.IOException {
        java.net.HttpURLConnection c = MediaHttp.request(url, headers);
        long media;
        try {
            media = MediaHttp.open(c);
        } catch (java.io.IOException | RuntimeException e) {
            c.disconnect();
            throw e;
        }
        open(media, c);
    }

    public boolean advance() {
        return NativeCodec.nAdvance(handle());
    }
    @Override
    protected void finalize() {
    }
    public java.util.List<android.media.AudioPresentation> getAudioPresentations(int trackIndex) {
        return new java.util.ArrayList<>();
    }
    public long getCachedDuration() {
        return -1;
    }
    public android.media.DrmInitData getDrmInitData() {
        return null;
    }
    public android.os.PersistableBundle getMetrics() {
        return new android.os.PersistableBundle();
    }
    public java.util.Map<java.util.UUID, byte[]> getPsshInfo() {
        return null;
    }
    public boolean getSampleCryptoInfo(android.media.MediaCodec.CryptoInfo info) {
        return false;
    }
    public int getSampleFlags() {
        return NativeCodec.nSample(handle(), mSample) ? (int) mSample[2] : -1;
    }
    public long getSampleSize() {
        return NativeCodec.nSample(handle(), mSample) ? mSample[3] : -1;
    }
    public long getSampleTime() {
        return NativeCodec.nSample(handle(), mSample) ? mSample[1] : -1;
    }
    public int getSampleTrackIndex() {
        return NativeCodec.nSample(handle(), mSample) ? (int) mSample[0] : -1;
    }
    public int getTrackCount() {
        return NativeCodec.nTrackCount(handle());
    }
    public android.media.MediaFormat getTrackFormat(int index) {
        long h = handle();
        if (index < 0 || index >= NativeCodec.nTrackCount(h)) {
            throw new IllegalArgumentException("bad track index " + index);
        }
        long[] v = new long[13];
        MediaFormat f = new MediaFormat();
        f.setString(MediaFormat.KEY_MIME, NativeCodec.nTrackFormat(h, index, v));
        if (v[0] != 0) {
            f.setInteger(MediaFormat.KEY_WIDTH, (int) v[4]);
            f.setInteger(MediaFormat.KEY_HEIGHT, (int) v[5]);
            if (v[7] > 0) {
                f.setInteger(MediaFormat.KEY_FRAME_RATE, (int) ((v[7] + 500) / 1000));
            }
            String[] color = {MediaFormat.KEY_COLOR_STANDARD, MediaFormat.KEY_COLOR_RANGE,
                    MediaFormat.KEY_COLOR_TRANSFER};
            for (int i = 0; i < color.length; i++) {
                if (v[10 + i] != 0) {
                    f.setInteger(color[i], (int) v[10 + i]);
                }
            }
        } else {
            f.setInteger(MediaFormat.KEY_SAMPLE_RATE, (int) v[2]);
            f.setInteger(MediaFormat.KEY_CHANNEL_COUNT, (int) v[3]);
        }
        if (v[8] != 0) {
            f.setInteger(MediaFormat.KEY_PROFILE, (int) v[8]);
            if (v[9] != 0) {
                f.setInteger(MediaFormat.KEY_LEVEL, (int) v[9]);
            }
        }
        if (v[1] >= 0) {
            f.setLong(MediaFormat.KEY_DURATION, v[1]);
        }
        if (v[6] > 0) {
            f.setInteger(MediaFormat.KEY_BIT_RATE, (int) Math.min(Integer.MAX_VALUE, v[6]));
        }
        String language = NativeCodec.nTrackLanguage(h, index);
        if (language != null) {
            f.setString(MediaFormat.KEY_LANGUAGE, language);
        }
        byte[][] csd = NativeCodec.nTrackCsd(h, index);
        for (int i = 0; csd != null && i < csd.length; i++) {
            f.setByteBuffer("csd-" + i, java.nio.ByteBuffer.wrap(csd[i]));
        }
        return f;
    }
    public boolean hasCacheReachedEndOfStream() {
        return false;
    }
    public int readSampleData(java.nio.ByteBuffer buffer, int offset) {
        long h = handle();
        if (!NativeCodec.nSample(h, mSample)) {
            return -1;
        }
        int size = (int) mSample[3];
        if (offset < 0 || buffer.capacity() - offset < size) {
            throw new IllegalArgumentException("buffer too small for a " + size + "-byte sample");
        }
        int got;
        if (buffer.isDirect()) {
            got = NativeCodec.nReadSample(h, buffer, offset);
        } else if (buffer.hasArray()) {
            got = NativeCodec.nReadSampleArray(h, buffer.array(), buffer.arrayOffset() + offset);
        } else {
            throw new IllegalArgumentException("read-only buffer");
        }
        if (got < 0) {
            return -1;
        }
        buffer.clear();
        buffer.position(offset).limit(offset + got);
        return got;
    }
    public void release() {
        mRef.run();
    }
    public void seekTo(long timeUs, int mode) {
        NativeCodec.nSeek(handle(), timeUs, mode);
    }
    public void selectTrack(int index) {
        long h = handle();
        if (index < 0 || index >= NativeCodec.nTrackCount(h)) {
            throw new IllegalArgumentException("bad track index " + index);
        }
        NativeCodec.nSelect(h, index, true);
    }
    public void setDataSource(android.content.Context context, android.net.Uri uri, java.util.Map<java.lang.String, java.lang.String> headers) throws java.io.IOException {
        String scheme = uri.getScheme();
        if (scheme == null || "file".equals(scheme)) {
            setDataSource(uri.getPath());
        } else if ("http".equals(scheme) || "https".equals(scheme)) {
            openUrl(uri.toString(), headers);
        } else {
            java.io.InputStream in = context.getContentResolver().openInputStream(uri);
            if (in == null) {
                throw new java.io.IOException("cannot open " + uri);
            }
            open(NativeAudio.nMedia(null, null, 0, -1, in), null);
        }
    }
    public void setDataSource(String path, java.util.Map<java.lang.String, java.lang.String> headers) throws java.io.IOException {
        if (path == null) {
            throw new IllegalArgumentException("null path");
        }
        if (MediaHttp.isHttp(path)) {
            openUrl(path, headers);
            return;
        }
        if (path.startsWith("file://")) {
            path = android.net.Uri.parse(path).getPath();
        }
        open(NativeAudio.nMedia(path, null, 0, -1, null), null);
    }
    public void setDataSource(String path) throws java.io.IOException {
        setDataSource(path, null);
    }
    public void setDataSource(android.content.res.AssetFileDescriptor afd) throws java.io.IOException, java.lang.IllegalArgumentException, java.lang.IllegalStateException {
        long length = afd.getDeclaredLength();
        setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), length < 0 ? -1 : length);
    }
    public void setDataSource(java.io.FileDescriptor fd) throws java.io.IOException {
        setDataSource(fd, 0, -1);
    }
    public void setDataSource(java.io.FileDescriptor fd, long offset, long length) throws java.io.IOException {
        if (fd == null) {
            throw new IllegalArgumentException("null fd");
        }
        open(NativeAudio.nMedia(null, fd, offset, length, null), null);
    }
    public void unselectTrack(int index) {
        NativeCodec.nSelect(handle(), index, false);
    }
    public android.media.MediaExtractor.CasInfo getCasInfo(int p0) {
        throw new droiduin.NotImplemented("android.media.MediaExtractor#getCasInfo(int)");
    }
    private android.media.metrics.LogSessionId mLogSessionId = android.media.metrics.LogSessionId.LOG_SESSION_ID_NONE;

    public android.media.metrics.LogSessionId getLogSessionId() {
        return mLogSessionId;
    }
    public void setDataSource(android.media.MediaDataSource p0) throws java.io.IOException {
        if (p0 == null) {
            throw new IllegalArgumentException("null data source");
        }
        open(NativeAudio.nMedia(null, null, 0, -1, p0), null);
    }

    /** A container or first-stream metadata value (FFmpeg key: "title", "artist", ...). */
    String metadata(String key) {
        return NativeCodec.nMetadata(handle(), key);
    }
    public void setLogSessionId(android.media.metrics.LogSessionId p0) {
        mLogSessionId = java.util.Objects.requireNonNull(p0);
    }
    @Deprecated public void setMediaCas(android.media.MediaCas p0) {
        throw new droiduin.NotImplemented("android.media.MediaExtractor#setMediaCas(android.media.MediaCas)");
    }
    public static final class CasInfo {
        CasInfo() {
        }
        public byte[] getPrivateData() {
            throw new droiduin.NotImplemented("android.media.MediaExtractor.CasInfo#getPrivateData()");
        }
        public android.media.MediaCas.Session getSession() {
            throw new droiduin.NotImplemented("android.media.MediaExtractor.CasInfo#getSession()");
        }
        public int getSystemId() {
            throw new droiduin.NotImplemented("android.media.MediaExtractor.CasInfo#getSystemId()");
        }
    }
    public static final class MetricsConstants {
        public static final String FORMAT = "android.media.mediaextractor.fmt";
        public static final String MIME_TYPE = "android.media.mediaextractor.mime";
        public static final String TRACKS = "android.media.mediaextractor.ntrk";
        MetricsConstants() {
        }
    }
}
