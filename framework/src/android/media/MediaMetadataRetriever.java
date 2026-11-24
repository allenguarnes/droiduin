package android.media;

public class MediaMetadataRetriever implements java.lang.AutoCloseable {
    public static final int METADATA_KEY_ALBUM = 1;
    public static final int METADATA_KEY_ALBUMARTIST = 13;
    public static final int METADATA_KEY_ARTIST = 2;
    public static final int METADATA_KEY_AUTHOR = 3;
    public static final int METADATA_KEY_BITRATE = 20;
    public static final int METADATA_KEY_BITS_PER_SAMPLE = 39;
    public static final int METADATA_KEY_CAPTURE_FRAMERATE = 25;
    public static final int METADATA_KEY_CD_TRACK_NUMBER = 0;
    public static final int METADATA_KEY_COLOR_RANGE = 37;
    public static final int METADATA_KEY_COLOR_STANDARD = 35;
    public static final int METADATA_KEY_COLOR_TRANSFER = 36;
    public static final int METADATA_KEY_COMPILATION = 15;
    public static final int METADATA_KEY_COMPOSER = 4;
    public static final int METADATA_KEY_DATE = 5;
    public static final int METADATA_KEY_DISC_NUMBER = 14;
    public static final int METADATA_KEY_DURATION = 9;
    public static final int METADATA_KEY_EXIF_LENGTH = 34;
    public static final int METADATA_KEY_EXIF_OFFSET = 33;
    public static final int METADATA_KEY_GENRE = 6;
    public static final int METADATA_KEY_HAS_AUDIO = 16;
    public static final int METADATA_KEY_HAS_IMAGE = 26;
    public static final int METADATA_KEY_HAS_VIDEO = 17;
    public static final int METADATA_KEY_IMAGE_COUNT = 27;
    public static final int METADATA_KEY_IMAGE_HEIGHT = 30;
    public static final int METADATA_KEY_IMAGE_PRIMARY = 28;
    public static final int METADATA_KEY_IMAGE_ROTATION = 31;
    public static final int METADATA_KEY_IMAGE_WIDTH = 29;
    public static final int METADATA_KEY_LOCATION = 23;
    public static final int METADATA_KEY_MIMETYPE = 12;
    public static final int METADATA_KEY_NUM_TRACKS = 10;
    public static final int METADATA_KEY_SAMPLERATE = 38;
    public static final int METADATA_KEY_TITLE = 7;
    public static final int METADATA_KEY_VIDEO_FRAME_COUNT = 32;
    public static final int METADATA_KEY_VIDEO_HEIGHT = 19;
    public static final int METADATA_KEY_VIDEO_ROTATION = 24;
    public static final int METADATA_KEY_VIDEO_WIDTH = 18;
    public static final int METADATA_KEY_WRITER = 11;
    public static final int METADATA_KEY_XMP_LENGTH = 42;
    public static final int METADATA_KEY_XMP_OFFSET = 41;
    public static final int METADATA_KEY_YEAR = 8;
    public static final int OPTION_CLOSEST = 3;
    public static final int OPTION_CLOSEST_SYNC = 2;
    public static final int OPTION_NEXT_SYNC = 1;
    public static final int OPTION_PREVIOUS_SYNC = 0;
    // Droiduin: sources open as a MediaExtractor (FFmpeg demuxer) kept until release, which
    // gives track metadata and container tags, cover art (an attached-picture stream) and video
    // frames through the FFmpeg decoders. Without FFmpeg, or for a format it doesn't read,
    // audio metadata comes from the playback decoders. HEIF/AVIF still images are not read
    // (METADATA_KEY_HAS_IMAGE is never "yes").
    private java.util.Map<Integer, String> mMetadata;
    private MediaExtractor mExtractor;
    private MediaDataSource mDataSource;

    /** Opens a source two ways: as an extractor, else as a playback-decoder media handle. */
    private interface Opener {
        void extractor(MediaExtractor e) throws java.io.IOException;

        long media() throws java.io.IOException;
    }

    /** FFmpeg metadata keys for the tag-valued METADATA_KEY_* codes. */
    private static final Object[][] TAGS = {
        {METADATA_KEY_CD_TRACK_NUMBER, "track"},
        {METADATA_KEY_ALBUM, "album"},
        {METADATA_KEY_ARTIST, "artist"},
        {METADATA_KEY_AUTHOR, "author"},
        {METADATA_KEY_COMPOSER, "composer"},
        {METADATA_KEY_GENRE, "genre"},
        {METADATA_KEY_TITLE, "title"},
        {METADATA_KEY_WRITER, "lyricist"},
        {METADATA_KEY_ALBUMARTIST, "album_artist"},
        {METADATA_KEY_DISC_NUMBER, "disc"},
        {METADATA_KEY_COMPILATION, "compilation"},
        {METADATA_KEY_LOCATION, "location"},
    };

    private void open(Opener source) {
        releaseSource();
        MediaExtractor e = new MediaExtractor();
        try {
            source.extractor(e);
            mMetadata = metadata(e);
            mExtractor = e;
            return;
        } catch (java.io.IOException | RuntimeException ex) {
            e.release();
        }
        long media;
        try {
            media = source.media();
        } catch (java.io.IOException ex) {
            throw new IllegalArgumentException(ex.getMessage(), ex);
        }
        long decoder;
        try {
            decoder = NativeAudio.nOpen(media);
        } catch (java.io.IOException ex) {
            throw new IllegalArgumentException(ex.getMessage(), ex);
        }
        try {
            long[] info = new long[3];
            NativeAudio.nInfo(decoder, info);
            java.util.Map<Integer, String> m = new java.util.HashMap<>();
            m.put(METADATA_KEY_HAS_AUDIO, "yes");
            m.put(METADATA_KEY_NUM_TRACKS, "1");
            m.put(METADATA_KEY_SAMPLERATE, Long.toString(info[0]));
            if (info[2] >= 0) {
                m.put(METADATA_KEY_DURATION, Long.toString(info[2]));
            }
            String title = NativeAudio.nTitle(decoder);
            if (title != null) {
                m.put(METADATA_KEY_TITLE, title);
            }
            mMetadata = m;
        } finally {
            NativeAudio.nClose(decoder);
        }
    }

    private static java.util.Map<Integer, String> metadata(MediaExtractor e) {
        java.util.Map<Integer, String> m = new java.util.HashMap<>();
        int tracks = 0;
        long durationUs = -1;
        long bitrate = 0;
        for (int i = 0; i < e.getTrackCount(); i++) {
            MediaFormat f = e.getTrackFormat(i);
            String mime = f.getString(MediaFormat.KEY_MIME);
            if (isPicture(mime)) {
                continue;
            }
            tracks++;
            if (f.containsKey(MediaFormat.KEY_DURATION)) {
                durationUs = Math.max(durationUs, f.getLong(MediaFormat.KEY_DURATION));
            }
            bitrate += f.getInteger(MediaFormat.KEY_BIT_RATE, 0);
            if (mime.startsWith("video/")) {
                if (m.put(METADATA_KEY_HAS_VIDEO, "yes") == null) {
                    m.put(METADATA_KEY_VIDEO_WIDTH,
                            Integer.toString(f.getInteger(MediaFormat.KEY_WIDTH)));
                    m.put(METADATA_KEY_VIDEO_HEIGHT,
                            Integer.toString(f.getInteger(MediaFormat.KEY_HEIGHT)));
                    // ponytail: the display-matrix rotation isn't read; add with side data.
                    m.put(METADATA_KEY_VIDEO_ROTATION, "0");
                    if (f.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                        m.put(METADATA_KEY_CAPTURE_FRAMERATE,
                                Integer.toString(f.getInteger(MediaFormat.KEY_FRAME_RATE)));
                    }
                }
            } else if (m.put(METADATA_KEY_HAS_AUDIO, "yes") == null) {
                m.put(METADATA_KEY_SAMPLERATE,
                        Integer.toString(f.getInteger(MediaFormat.KEY_SAMPLE_RATE)));
            }
        }
        if (tracks == 0) {
            throw new IllegalArgumentException("no audio or video tracks");
        }
        m.put(METADATA_KEY_NUM_TRACKS, Integer.toString(tracks));
        if (durationUs >= 0) {
            m.put(METADATA_KEY_DURATION, Long.toString(durationUs / 1000));
        }
        if (bitrate > 0) {
            m.put(METADATA_KEY_BITRATE, Long.toString(bitrate));
        }
        for (Object[] t : TAGS) {
            String v = e.metadata((String) t[1]);
            if (v != null && !v.isEmpty()) {
                m.put((Integer) t[0], v);
            }
        }
        String date = e.metadata("date");
        if (date != null && date.length() >= 4 && date.substring(0, 4).chars().allMatch(
                Character::isDigit)) {
            m.put(METADATA_KEY_YEAR, date.substring(0, 4));
        }
        String created = e.metadata("creation_time");
        if (created != null) {
            // ISO 8601 "2024-01-31T12:34:56.000000Z" -> Android's "20240131T123456.000Z".
            try {
                java.time.Instant t = java.time.Instant.parse(created);
                m.put(METADATA_KEY_DATE, java.time.format.DateTimeFormatter
                        .ofPattern("yyyyMMdd'T'HHmmss.SSS'Z'")
                        .withZone(java.time.ZoneOffset.UTC).format(t));
            } catch (java.time.format.DateTimeParseException ignored) {
                // Not a date Android would report either.
            }
        }
        return m;
    }

    /** Cover art: FFmpeg reports an attached picture as a one-packet image "video" stream. */
    private static boolean isPicture(String mime) {
        return mime.endsWith("-mjpeg") || mime.endsWith("-png") || mime.endsWith("-bmp")
                || mime.endsWith("-gif") || mime.endsWith("-webp");
    }

    private MediaExtractor extractor() {
        if (mMetadata == null) {
            throw new IllegalStateException("No data source set");
        }
        return mExtractor;
    }

    private int videoTrack(MediaExtractor e) {
        for (int i = 0; e != null && i < e.getTrackCount(); i++) {
            String mime = e.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
            if (mime.startsWith("video/") && !isPicture(mime)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Decodes video frames: the one at {@code timeUs} per {@code option} ({@code index} < 0),
     * else {@code count} frames from frame {@code index}. Fewer when the stream ends or has
     * no decoder.
     */
    private java.util.List<android.graphics.Bitmap> frames(long timeUs, int option, int index,
            int count, BitmapParams params) {
        java.util.List<android.graphics.Bitmap> out = new java.util.ArrayList<>();
        MediaExtractor e = extractor();
        int track = videoTrack(e);
        if (track < 0) {
            return out;
        }
        MediaFormat format = e.getTrackFormat(track);
        String mime = format.getString(MediaFormat.KEY_MIME);
        if (MediaCodecList.forType(mime) == null) {
            return out;
        }
        java.util.List<byte[]> csd = new java.util.ArrayList<>();
        for (int i = 0; format.containsKey("csd-" + i); i++) {
            java.nio.ByteBuffer b = format.getByteBuffer("csd-" + i);
            byte[] bytes = new byte[b.remaining()];
            b.duplicate().get(bytes);
            csd.add(bytes);
        }
        int width = format.getInteger(MediaFormat.KEY_WIDTH);
        int height = format.getInteger(MediaFormat.KEY_HEIGHT);
        long codec = NativeCodec.nCreate(mime, 0, 0, false, csd.toArray(new byte[0][]));
        for (int i = 0; i < e.getTrackCount(); i++) {
            e.unselectTrack(i);
        }
        e.selectTrack(track);
        try {
            boolean byTime = index < 0;
            boolean closest = byTime && option == OPTION_CLOSEST;
            if (byTime && timeUs >= 0) {
                e.seekTo(timeUs, closest ? MediaExtractor.SEEK_TO_PREVIOUS_SYNC : option);
            } else {
                e.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            }
            java.nio.ByteBuffer in = java.nio.ByteBuffer.allocateDirect(
                    Math.max(1 << 20, width * height));
            java.nio.ByteBuffer frame = null;
            long[] ev = new long[3];
            boolean inputDone = false;
            int seen = 0;
            for (int spins = 0; spins < 1_000_000; spins++) {
                int r = NativeCodec.nReceive(codec, ev);
                if (r == NativeCodec.FORMAT) {
                    if (ev[2] != 0) {
                        width = (int) ev[0];
                        height = (int) ev[1];
                    }
                    continue;
                }
                if (r == NativeCodec.END) {
                    break;
                }
                if (r == NativeCodec.FRAME) {
                    int n = seen++;
                    boolean want = byTime ? !closest || ev[0] >= timeUs
                            : n >= index && n < index + count;
                    // Copying releases the decoder's held frame. OPTION_CLOSEST keeps the
                    // last one before the target in case the stream ends there.
                    if (frame == null || frame.capacity() < ev[1]) {
                        frame = java.nio.ByteBuffer.allocateDirect((int) ev[1]);
                    }
                    NativeCodec.nCopy(codec, frame);
                    if (!want) {
                        continue;
                    }
                    out.add(bitmap(frame, width, height, params));
                    if (byTime || out.size() == count) {
                        return out;
                    }
                    continue;
                }
                // AGAIN: feed the next sample, or end the input.
                if (inputDone) {
                    continue;
                }
                int size = e.readSampleData(in, 0);
                if (size < 0) {
                    NativeCodec.nQueue(codec, in, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                    inputDone = true;
                } else if (NativeCodec.nQueue(codec, in, 0, size, e.getSampleTime(),
                        e.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC)) {
                    e.advance();
                }
            }
            if (closest && frame != null && out.isEmpty() && seen > 0) {
                out.add(bitmap(frame, width, height, params));
            }
            return out;
        } catch (RuntimeException ex) {
            // A decoder error: no frame, as on Android.
            return out;
        } finally {
            e.unselectTrack(track);
            NativeCodec.nFree(codec);
        }
    }

    private static android.graphics.Bitmap bitmap(java.nio.ByteBuffer i420, int width,
            int height, BitmapParams params) {
        int[] argb = new int[width * height];
        NativeCodec.nToArgb(i420, width, height, argb);
        android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(argb, width, height,
                android.graphics.Bitmap.Config.ARGB_8888);
        if (params != null) {
            if (params.inPreferredConfig == android.graphics.Bitmap.Config.RGB_565) {
                b = b.copy(android.graphics.Bitmap.Config.RGB_565, false);
            }
            params.outActualConfig = b.getConfig();
        }
        return b;
    }

    private android.graphics.Bitmap frameAt(long timeUs, int option, BitmapParams params) {
        if (option < OPTION_PREVIOUS_SYNC || option > OPTION_CLOSEST) {
            throw new IllegalArgumentException("Unsupported option: " + option);
        }
        java.util.List<android.graphics.Bitmap> f = frames(timeUs, option, -1, 1, params);
        return f.isEmpty() ? null : f.get(0);
    }

    private java.util.List<android.graphics.Bitmap> framesAt(int index, int count,
            BitmapParams params) {
        if (!"yes".equals(extractMetadata(METADATA_KEY_HAS_VIDEO))) {
            throw new IllegalStateException("Does not contain video or image sequences");
        }
        if (index < 0 || count < 1) {
            throw new IllegalArgumentException("Invalid frameIndex or numFrames: "
                    + index + ", " + count);
        }
        java.util.List<android.graphics.Bitmap> f = frames(-1, 0, index, count, params);
        if (f.size() < count) {
            throw new IllegalArgumentException("Invalid frameIndex or numFrames: "
                    + index + ", " + count);
        }
        return f;
    }

    private android.graphics.Bitmap scaled(long timeUs, int option, int dstWidth, int dstHeight,
            BitmapParams params) {
        if (option < OPTION_PREVIOUS_SYNC || option > OPTION_CLOSEST) {
            throw new IllegalArgumentException("Unsupported option: " + option);
        }
        if (dstWidth <= 0) {
            throw new IllegalArgumentException("Invalid width: " + dstWidth);
        }
        if (dstHeight <= 0) {
            throw new IllegalArgumentException("Invalid height: " + dstHeight);
        }
        android.graphics.Bitmap b = frameAt(timeUs, option, params);
        if (b == null) {
            return null;
        }
        // Same aspect ratio, fitting inside dstWidth x dstHeight.
        float scale = Math.min((float) dstWidth / b.getWidth(), (float) dstHeight / b.getHeight());
        if (scale >= 1) {
            return b;
        }
        return android.graphics.Bitmap.createScaledBitmap(b,
                Math.max(1, Math.round(b.getWidth() * scale)),
                Math.max(1, Math.round(b.getHeight() * scale)), true);
    }

    private void releaseSource() {
        mMetadata = null;
        if (mExtractor != null) {
            mExtractor.release();
            mExtractor = null;
        }
    }

    public MediaMetadataRetriever() {
    }
    public void close() throws java.io.IOException {
        release();
    }
    public String extractMetadata(int p0) {
        java.util.Map<Integer, String> m = mMetadata;
        if (m == null) {
            throw new IllegalStateException("No data source set");
        }
        return m.get(p0);
    }
    public byte[] getEmbeddedPicture() {
        MediaExtractor e = extractor();
        for (int i = 0; e != null && i < e.getTrackCount(); i++) {
            if (!isPicture(e.getTrackFormat(i).getString(MediaFormat.KEY_MIME))) {
                continue;
            }
            for (int j = 0; j < e.getTrackCount(); j++) {
                e.unselectTrack(j);
            }
            e.selectTrack(i);
            try {
                e.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                long size = e.getSampleSize();
                if (size <= 0) {
                    continue;
                }
                java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate((int) size);
                if (e.readSampleData(b, 0) <= 0) {
                    continue;
                }
                byte[] out = new byte[b.remaining()];
                b.get(out);
                return out;
            } finally {
                e.unselectTrack(i);
            }
        }
        return null;
    }
    public android.graphics.Bitmap getFrameAtIndex(int p0, android.media.MediaMetadataRetriever.BitmapParams p1) {
        return framesAt(p0, 1, java.util.Objects.requireNonNull(p1)).get(0);
    }
    public android.graphics.Bitmap getFrameAtIndex(int p0) {
        return framesAt(p0, 1, null).get(0);
    }
    public android.graphics.Bitmap getFrameAtTime(long p0, int p1) {
        return frameAt(p0, p1, null);
    }
    public android.graphics.Bitmap getFrameAtTime(long p0, int p1, android.media.MediaMetadataRetriever.BitmapParams p2) {
        return frameAt(p0, p1, java.util.Objects.requireNonNull(p2));
    }
    public android.graphics.Bitmap getFrameAtTime(long p0) {
        return getFrameAtTime(p0, OPTION_CLOSEST_SYNC);
    }
    public android.graphics.Bitmap getFrameAtTime() {
        return getFrameAtTime(-1, OPTION_CLOSEST_SYNC);
    }
    public java.util.List<android.graphics.Bitmap> getFramesAtIndex(int p0, int p1, android.media.MediaMetadataRetriever.BitmapParams p2) {
        return framesAt(p0, p1, java.util.Objects.requireNonNull(p2));
    }
    public java.util.List<android.graphics.Bitmap> getFramesAtIndex(int p0, int p1) {
        return framesAt(p0, p1, null);
    }
    public android.graphics.Bitmap getImageAtIndex(int p0, android.media.MediaMetadataRetriever.BitmapParams p1) {
        return getImageAtIndex(p0);
    }
    public android.graphics.Bitmap getImageAtIndex(int p0) {
        if (!"yes".equals(extractMetadata(METADATA_KEY_HAS_IMAGE))) {
            throw new IllegalStateException("Does not contain still images");
        }
        return null;
    }
    public android.graphics.Bitmap getPrimaryImage(android.media.MediaMetadataRetriever.BitmapParams p0) {
        return getImageAtIndex(-1);
    }
    public android.graphics.Bitmap getPrimaryImage() {
        return getImageAtIndex(-1);
    }
    public android.graphics.Bitmap getScaledFrameAtTime(long p0, int p1, int p2, int p3) {
        return scaled(p0, p1, p2, p3, null);
    }
    public android.graphics.Bitmap getScaledFrameAtTime(long p0, int p1, int p2, int p3, android.media.MediaMetadataRetriever.BitmapParams p4) {
        return scaled(p0, p1, p2, p3, java.util.Objects.requireNonNull(p4));
    }
    public void release() throws java.io.IOException {
        releaseSource();
        MediaDataSource ds = mDataSource;
        mDataSource = null;
        if (ds != null) {
            ds.close();
        }
    }
    public void setDataSource(String p0) throws java.lang.IllegalArgumentException {
        if (p0 == null) {
            throw new IllegalArgumentException("null path");
        }
        String scheme = android.net.Uri.parse(p0).getScheme();
        if (scheme != null && !"file".equals(scheme)) {
            setDataSource(p0, new java.util.HashMap<>());
            return;
        }
        String path = scheme != null ? android.net.Uri.parse(p0).getPath() : p0;
        if (!new java.io.File(path).exists()) {
            throw new IllegalArgumentException(path + " does not exist");
        }
        open(new Opener() {
            public void extractor(MediaExtractor e) throws java.io.IOException {
                e.setDataSource(path);
            }

            public long media() throws java.io.IOException {
                return NativeAudio.nMedia(path, null, 0, -1, null);
            }
        });
    }
    public void setDataSource(String p0, java.util.Map<java.lang.String, java.lang.String> p1) throws java.lang.IllegalArgumentException {
        if (!MediaHttp.isHttp(p0)) {
            throw new IllegalArgumentException("unsupported URI " + p0);
        }
        open(new Opener() {
            public void extractor(MediaExtractor e) throws java.io.IOException {
                e.setDataSource(p0, p1);
            }

            public long media() throws java.io.IOException {
                return MediaHttp.open(MediaHttp.request(p0, p1));
            }
        });
    }
    public void setDataSource(java.io.FileDescriptor p0, long p1, long p2) throws java.lang.IllegalArgumentException {
        if (p0 == null) {
            throw new IllegalArgumentException("null fd");
        }
        open(new Opener() {
            public void extractor(MediaExtractor e) throws java.io.IOException {
                e.setDataSource(p0, p1, p2);
            }

            public long media() throws java.io.IOException {
                return NativeAudio.nMedia(null, p0, p1, p2, null);
            }
        });
    }
    public void setDataSource(java.io.FileDescriptor p0) throws java.lang.IllegalArgumentException {
        setDataSource(p0, 0, -1);
    }
    public void setDataSource(android.content.Context p0, android.net.Uri p1) throws java.lang.IllegalArgumentException, java.lang.SecurityException {
        if (p1 == null) {
            throw new IllegalArgumentException("null uri");
        }
        String scheme = p1.getScheme();
        if (scheme == null || "file".equals(scheme)) {
            setDataSource(p1.getPath());
            return;
        }
        open(new Opener() {
            public void extractor(MediaExtractor e) throws java.io.IOException {
                e.setDataSource(p0, p1, null);
            }

            public long media() throws java.io.IOException {
                java.io.InputStream in = p0.getContentResolver().openInputStream(p1);
                if (in == null) {
                    throw new java.io.FileNotFoundException(p1.toString());
                }
                return NativeAudio.nMedia(null, null, 0, -1, in);
            }
        });
    }
    public void setDataSource(android.media.MediaDataSource p0) throws java.lang.IllegalArgumentException {
        if (p0 == null) {
            throw new IllegalArgumentException("null data source");
        }
        open(new Opener() {
            public void extractor(MediaExtractor e) throws java.io.IOException {
                e.setDataSource(p0);
            }

            public long media() throws java.io.IOException {
                return NativeAudio.nMedia(null, null, 0, -1, p0);
            }
        });
        mDataSource = p0;
    }
    public static final class BitmapParams {
        private android.graphics.Bitmap.Config inPreferredConfig =
                android.graphics.Bitmap.Config.ARGB_8888;
        private android.graphics.Bitmap.Config outActualConfig =
                android.graphics.Bitmap.Config.ARGB_8888;

        public BitmapParams() {
        }
        public android.graphics.Bitmap.Config getActualConfig() {
            return outActualConfig;
        }
        public android.graphics.Bitmap.Config getPreferredConfig() {
            return inPreferredConfig;
        }
        public void setPreferredConfig(android.graphics.Bitmap.Config p0) {
            if (p0 == null) {
                throw new IllegalArgumentException("preferred config can't be null");
            }
            inPreferredConfig = p0;
        }
    }
}
