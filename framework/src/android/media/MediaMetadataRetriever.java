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
    // Droiduin: audio metadata only (duration, title, MIME type, sample rate, bitrate-free
    // basics) read with the playback decoders; images, frames and http sources are not
    // supported.
    private java.util.Map<Integer, String> mMetadata;

    private void load(long media) {
        long decoder;
        try {
            decoder = NativeAudio.nOpen(media);
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException(e.getMessage(), e);
        }
        try {
            long[] info = new long[3];
            NativeAudio.nInfo(decoder, info);
            java.util.Map<Integer, String> m = new java.util.HashMap<>();
            m.put(METADATA_KEY_HAS_AUDIO, "yes");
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

    private void load(String path, java.io.FileDescriptor fd, long offset, long length,
            java.io.InputStream in) {
        try {
            load(NativeAudio.nMedia(path, fd, offset, length, in));
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException(e.getMessage(), e);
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
        throw new droiduin.NotImplemented("android.media.MediaMetadataRetriever#getEmbeddedPicture()");
    }
    public android.graphics.Bitmap getFrameAtIndex(int p0, android.media.MediaMetadataRetriever.BitmapParams p1) {
        throw new droiduin.NotImplemented("android.media.MediaMetadataRetriever#getFrameAtIndex(int,android.media.MediaMetadataRetriever.BitmapParams)");
    }
    public android.graphics.Bitmap getFrameAtIndex(int p0) {
        throw new droiduin.NotImplemented("android.media.MediaMetadataRetriever#getFrameAtIndex(int)");
    }
    public android.graphics.Bitmap getFrameAtTime(long p0, int p1) {
        throw new droiduin.NotImplemented("android.media.MediaMetadataRetriever#getFrameAtTime(long,int)");
    }
    public android.graphics.Bitmap getFrameAtTime(long p0, int p1, android.media.MediaMetadataRetriever.BitmapParams p2) {
        throw new droiduin.NotImplemented("android.media.MediaMetadataRetriever#getFrameAtTime(long,int,android.media.MediaMetadataRetriever.BitmapParams)");
    }
    public android.graphics.Bitmap getFrameAtTime(long p0) {
        throw new droiduin.NotImplemented("android.media.MediaMetadataRetriever#getFrameAtTime(long)");
    }
    public android.graphics.Bitmap getFrameAtTime() {
        throw new droiduin.NotImplemented("android.media.MediaMetadataRetriever#getFrameAtTime()");
    }
    public java.util.List<android.graphics.Bitmap> getFramesAtIndex(int p0, int p1, android.media.MediaMetadataRetriever.BitmapParams p2) {
        throw new droiduin.NotImplemented("android.media.MediaMetadataRetriever#getFramesAtIndex(int,int,android.media.MediaMetadataRetriever.BitmapParams)");
    }
    public java.util.List<android.graphics.Bitmap> getFramesAtIndex(int p0, int p1) {
        throw new droiduin.NotImplemented("android.media.MediaMetadataRetriever#getFramesAtIndex(int,int)");
    }
    public android.graphics.Bitmap getImageAtIndex(int p0, android.media.MediaMetadataRetriever.BitmapParams p1) {
        throw new droiduin.NotImplemented("android.media.MediaMetadataRetriever#getImageAtIndex(int,android.media.MediaMetadataRetriever.BitmapParams)");
    }
    public android.graphics.Bitmap getImageAtIndex(int p0) {
        throw new droiduin.NotImplemented("android.media.MediaMetadataRetriever#getImageAtIndex(int)");
    }
    public android.graphics.Bitmap getPrimaryImage(android.media.MediaMetadataRetriever.BitmapParams p0) {
        throw new droiduin.NotImplemented("android.media.MediaMetadataRetriever#getPrimaryImage(android.media.MediaMetadataRetriever.BitmapParams)");
    }
    public android.graphics.Bitmap getPrimaryImage() {
        throw new droiduin.NotImplemented("android.media.MediaMetadataRetriever#getPrimaryImage()");
    }
    public android.graphics.Bitmap getScaledFrameAtTime(long p0, int p1, int p2, int p3) {
        throw new droiduin.NotImplemented("android.media.MediaMetadataRetriever#getScaledFrameAtTime(long,int,int,int)");
    }
    public android.graphics.Bitmap getScaledFrameAtTime(long p0, int p1, int p2, int p3, android.media.MediaMetadataRetriever.BitmapParams p4) {
        throw new droiduin.NotImplemented("android.media.MediaMetadataRetriever#getScaledFrameAtTime(long,int,int,int,android.media.MediaMetadataRetriever.BitmapParams)");
    }
    public void release() throws java.io.IOException {
        mMetadata = null;
    }
    public void setDataSource(String p0) throws java.lang.IllegalArgumentException {
        if (p0 == null) {
            throw new IllegalArgumentException("null path");
        }
        load(p0.startsWith("file://") ? android.net.Uri.parse(p0).getPath() : p0, null, 0, -1,
                null);
    }
    public void setDataSource(String p0, java.util.Map<java.lang.String, java.lang.String> p1) throws java.lang.IllegalArgumentException {
        throw new droiduin.NotImplemented("android.media.MediaMetadataRetriever#setDataSource(java.lang.String,java.util.Map)");
    }
    public void setDataSource(java.io.FileDescriptor p0, long p1, long p2) throws java.lang.IllegalArgumentException {
        if (p0 == null) {
            throw new IllegalArgumentException("null fd");
        }
        load(null, p0, p1, p2, null);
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
        try (java.io.InputStream in = p0.getContentResolver().openInputStream(p1)) {
            load(null, null, 0, -1, in);
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException(e.getMessage(), e);
        }
    }
    public void setDataSource(android.media.MediaDataSource p0) throws java.lang.IllegalArgumentException {
        throw new droiduin.NotImplemented("android.media.MediaMetadataRetriever#setDataSource(android.media.MediaDataSource)");
    }
    public static final class BitmapParams {
        public BitmapParams() {
            throw new droiduin.NotImplemented("android.media.MediaMetadataRetriever.BitmapParams#<init>()");
        }
        public android.graphics.Bitmap.Config getActualConfig() {
            throw new droiduin.NotImplemented("android.media.MediaMetadataRetriever.BitmapParams#getActualConfig()");
        }
        public android.graphics.Bitmap.Config getPreferredConfig() {
            throw new droiduin.NotImplemented("android.media.MediaMetadataRetriever.BitmapParams#getPreferredConfig()");
        }
        public void setPreferredConfig(android.graphics.Bitmap.Config p0) {
            throw new droiduin.NotImplemented("android.media.MediaMetadataRetriever.BitmapParams#setPreferredConfig(android.graphics.Bitmap.Config)");
        }
    }
}
