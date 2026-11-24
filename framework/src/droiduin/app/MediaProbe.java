package droiduin.app;

import android.media.MediaMetadataRetriever;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;

/**
 * What the media index ({@link MediaIndex}) knows of one file, read as AOSP's
 * ModernMediaScanner does: the MIME type from the extension and the media type from that;
 * for images the stored size, EXIF orientation and date taken, parsed from the header
 * (JPEG, PNG, GIF, WebP, BMP) with a few small reads and no decoding; for audio and video
 * the duration, size, rotation and tags through {@link MediaMetadataRetriever}. Audio
 * defaults follow AOSP: title from the file name, album from the folder, artist
 * {@code <unknown>}. A missing date taken falls back to the modification time (AOSP leaves
 * it null), so host files with no EXIF date still sort by age in galleries.
 */
final class MediaProbe {
    // MediaStore.Files.FileColumns.MEDIA_TYPE_*.
    static final int TYPE_NONE = 0;
    static final int TYPE_IMAGE = 1;
    static final int TYPE_AUDIO = 2;
    static final int TYPE_VIDEO = 3;
    static final int TYPE_PLAYLIST = 4;
    static final int TYPE_SUBTITLE = 5;
    static final int TYPE_DOCUMENT = 6;

    /** One reusable header buffer per scanning thread (an EXIF segment is at most 64 KiB). */
    private static final ThreadLocal<byte[]> BUFFER = ThreadLocal.withInitial(() -> new byte[65536]);
    private static final DateTimeFormatter EXIF_DATE =
            DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss");
    private static final DateTimeFormatter RETRIEVER_DATE =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss[.SSS]'Z'");

    String mime;
    int mediaType;
    Integer width;
    Integer height;
    Integer orientation;
    Long dateTaken;
    Long duration;
    String title;
    String artist;
    String album;
    String albumArtist;
    String composer;
    String genre;
    String author;
    String writer;
    String track;
    String disc;
    Integer year;
    Integer numTracks;
    Integer bitrate;

    private MediaProbe() {}

    /** The MIME type of a file named {@code name}, from its extension; null when unknown. */
    static String mimeOf(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? null
                : MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(dot + 1));
    }

    /** {@code MEDIA_TYPE_*} of {@code mime}, as AOSP MimeUtils.resolveMediaType. */
    static int mediaTypeOf(String mime) {
        if (mime == null) {
            return TYPE_NONE;
        }
        String m = mime.toLowerCase(Locale.ROOT);
        switch (m) {
            case "audio/mpegurl", "audio/x-mpegurl", "application/vnd.apple.mpegurl",
                    "application/x-mpegurl", "audio/x-scpls", "application/vnd.ms-wpl" -> {
                return TYPE_PLAYLIST;
            }
            case "application/x-subrip", "text/vtt", "application/ttml+xml", "text/x-ssa" -> {
                return TYPE_SUBTITLE;
            }
            case "application/ogg" -> {
                return TYPE_AUDIO;
            }
            default -> {
            }
        }
        if (m.startsWith("image/")) {
            return TYPE_IMAGE;
        }
        if (m.startsWith("audio/")) {
            return TYPE_AUDIO;
        }
        if (m.startsWith("video/")) {
            return TYPE_VIDEO;
        }
        if (m.startsWith("text/") || m.equals("application/pdf") || m.equals("application/rtf")
                || m.equals("application/msword") || m.equals("application/epub+zip")
                || m.startsWith("application/vnd.ms-")
                || m.startsWith("application/vnd.openxmlformats-officedocument.")
                || m.startsWith("application/vnd.oasis.opendocument.")) {
            return TYPE_DOCUMENT;
        }
        return TYPE_NONE;
    }

    /**
     * Reads {@code file} (named {@code name}, inside folder {@code folder}, modified at
     * {@code modifiedSec}). Unreadable or unparsable files keep what the name tells.
     */
    static MediaProbe probe(File file, String name, String folder, long modifiedSec) {
        MediaProbe p = new MediaProbe();
        p.mime = mimeOf(name);
        p.mediaType = mediaTypeOf(p.mime);
        int dot = name.lastIndexOf('.');
        p.title = dot > 0 ? name.substring(0, dot) : name;
        switch (p.mediaType) {
            case TYPE_IMAGE -> p.image(file);
            case TYPE_AUDIO, TYPE_VIDEO -> {
                if (p.mediaType == TYPE_AUDIO) {
                    p.artist = android.provider.MediaStore.UNKNOWN_STRING;
                    p.album = folder;
                }
                p.media(file);
            }
            default -> {
            }
        }
        if (p.dateTaken == null && (p.mediaType == TYPE_IMAGE || p.mediaType == TYPE_VIDEO)) {
            p.dateTaken = modifiedSec * 1000;
        }
        return p;
    }

    private void image(File file) {
        byte[] b = BUFFER.get();
        try (RandomAccessFile f = new RandomAccessFile(file, "r")) {
            int n = f.read(b, 0, 32);
            if (n >= 4 && u8(b, 0) == 0xFF && u8(b, 1) == 0xD8) {
                jpeg(f, b);
            } else if (n >= 24 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
                width = be32(b, 16);
                height = be32(b, 20);
            } else if (n >= 10 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F') {
                width = le16(b, 6);
                height = le16(b, 8);
            } else if (n >= 30 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                    && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
                webp(b);
            } else if (n >= 26 && b[0] == 'B' && b[1] == 'M') {
                width = le32(b, 18);
                height = Math.abs(le32(b, 22));
            }
        } catch (IOException | RuntimeException e) {
            // Not an image we can read: no size.
        }
        if (orientation == null) {
            orientation = 0;
        }
    }

    /** JPEG markers up to the frame header: EXIF (APP1) and the size (SOFn). */
    private void jpeg(RandomAccessFile f, byte[] b) throws IOException {
        long pos = 2;
        long length = f.length();
        while (pos + 4 <= length) {
            f.seek(pos);
            if (f.read(b, 0, 4) < 4 || u8(b, 0) != 0xFF) {
                return;
            }
            int marker = u8(b, 1);
            if (marker == 0xFF) {
                pos++;
                continue;
            }
            if (marker == 0x01 || (marker >= 0xD0 && marker <= 0xD8)) {
                pos += 2;
                continue;
            }
            if (marker == 0xD9 || marker == 0xDA) {
                return;
            }
            int len = be16(b, 2);
            if (len < 2) {
                return;
            }
            if (marker == 0xE1 && orientation == null && len - 2 >= 14) {
                f.readFully(b, 0, len - 2);
                exif(b, len - 2);
            } else if (marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8
                    && marker != 0xCC) {
                if (f.read(b, 0, 5) == 5) {
                    height = be16(b, 1);
                    width = be16(b, 3);
                }
                return;
            }
            pos += 2 + len;
        }
    }

    /** An APP1 segment: TIFF orientation and the original date and offset. */
    private void exif(byte[] b, int len) {
        if (b[0] != 'E' || b[1] != 'x' || b[2] != 'i' || b[3] != 'f' || b[4] != 0 || b[5] != 0) {
            return;
        }
        final int t = 6;
        boolean le = b[t] == 'I';
        String date = null;
        String offset = null;
        int ifd = t + u32(b, t + 4, le);
        int exifIfd = -1;
        for (int pass = 0; pass < 2 && ifd > t && ifd + 2 <= len; pass++) {
            int count = u16(b, ifd, le);
            for (int i = 0; i < count; i++) {
                int e = ifd + 2 + i * 12;
                if (e + 12 > len) {
                    break;
                }
                int tag = u16(b, e, le);
                switch (tag) {
                    case 0x0112 -> orientation = degrees(u16(b, e + 8, le));
                    case 0x8769 -> exifIfd = t + u32(b, e + 8, le);
                    case 0x0132 -> date = date != null ? date : ascii(b, t, e, len, le);
                    case 0x9003 -> date = ascii(b, t, e, len, le);
                    case 0x9011 -> offset = ascii(b, t, e, len, le);
                    default -> {
                    }
                }
            }
            ifd = exifIfd;
            exifIfd = -1;
        }
        if (date != null) {
            try {
                LocalDateTime local = LocalDateTime.parse(date.trim(), EXIF_DATE);
                ZoneId zone = offset != null ? ZoneOffset.of(offset.trim()) : ZoneId.systemDefault();
                dateTaken = local.atZone(zone).toInstant().toEpochMilli();
            } catch (java.time.DateTimeException e) {
                // A malformed date: none.
            }
        }
    }

    /** An ASCII entry's value (inline up to 4 bytes, else at its offset). */
    private static String ascii(byte[] b, int t, int e, int len, boolean le) {
        int count = u32(b, e + 4, le);
        int at = count <= 4 ? e + 8 : t + u32(b, e + 8, le);
        if (count <= 0 || at < 0 || at + count > len) {
            return null;
        }
        int end = at;
        while (end < at + count && b[end] != 0) {
            end++;
        }
        return new String(b, at, end - at, java.nio.charset.StandardCharsets.US_ASCII);
    }

    /** EXIF orientation 1..8 to degrees, as AOSP ExifInterface.getRotationDegrees. */
    private static int degrees(int exif) {
        return switch (exif) {
            case 6, 7 -> 90;
            case 3, 4 -> 180;
            case 8, 5 -> 270;
            default -> 0;
        };
    }

    private void webp(byte[] b) {
        if (b[12] == 'V' && b[13] == 'P' && b[14] == '8' && b[15] == 'X') {
            width = 1 + (u8(b, 24) | u8(b, 25) << 8 | u8(b, 26) << 16);
            height = 1 + (u8(b, 27) | u8(b, 28) << 8 | u8(b, 29) << 16);
        } else if (b[12] == 'V' && b[13] == 'P' && b[14] == '8' && b[15] == 'L') {
            int bits = le32(b, 21);
            width = 1 + (bits & 0x3FFF);
            height = 1 + ((bits >> 14) & 0x3FFF);
        } else if (b[12] == 'V' && b[13] == 'P' && b[14] == '8' && b[15] == ' ') {
            width = le16(b, 26) & 0x3FFF;
            height = le16(b, 28) & 0x3FFF;
        }
    }

    /** Audio and video through MediaMetadataRetriever (FFmpeg's demuxer). */
    private void media(File file) {
        try (MediaMetadataRetriever r = new MediaMetadataRetriever()) {
            r.setDataSource(file.getPath());
            duration = longOf(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
            if ("yes".equals(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO))) {
                width = intOf(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
                height = intOf(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
                orientation = intOf(r.extractMetadata(
                        MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION));
            }
            title = tag(r, MediaMetadataRetriever.METADATA_KEY_TITLE, title);
            artist = tag(r, MediaMetadataRetriever.METADATA_KEY_ARTIST, artist);
            album = tag(r, MediaMetadataRetriever.METADATA_KEY_ALBUM, album);
            albumArtist = tag(r, MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST, null);
            composer = tag(r, MediaMetadataRetriever.METADATA_KEY_COMPOSER, null);
            genre = tag(r, MediaMetadataRetriever.METADATA_KEY_GENRE, null);
            author = tag(r, MediaMetadataRetriever.METADATA_KEY_AUTHOR, null);
            writer = tag(r, MediaMetadataRetriever.METADATA_KEY_WRITER, null);
            track = tag(r, MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER, null);
            disc = tag(r, MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER, null);
            year = intOf(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR));
            numTracks = intOf(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_NUM_TRACKS));
            Long rate = longOf(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE));
            bitrate = rate != null ? (int) Math.min(rate, Integer.MAX_VALUE) : null;
            String date = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE);
            if (date != null && mediaType == TYPE_VIDEO) {
                try {
                    dateTaken = LocalDateTime.parse(date, RETRIEVER_DATE)
                            .toInstant(ZoneOffset.UTC).toEpochMilli();
                } catch (DateTimeParseException e) {
                    // Not a date the scanner reads.
                }
            }
        } catch (IOException | RuntimeException e) {
            // Unreadable: what the name tells.
        }
    }

    private static String tag(MediaMetadataRetriever r, int key, String fallback) {
        String v = r.extractMetadata(key);
        return v != null && !v.isBlank() ? v.trim() : fallback;
    }

    private static Long longOf(String s) {
        try {
            return s != null ? Long.parseLong(s.trim()) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Integer intOf(String s) {
        Long v = longOf(s);
        return v != null && v >= Integer.MIN_VALUE && v <= Integer.MAX_VALUE ? (int) (long) v : null;
    }

    private static int u8(byte[] b, int i) {
        return b[i] & 0xFF;
    }

    private static int be16(byte[] b, int i) {
        return u8(b, i) << 8 | u8(b, i + 1);
    }

    private static int be32(byte[] b, int i) {
        return be16(b, i) << 16 | be16(b, i + 2);
    }

    private static int le16(byte[] b, int i) {
        return u8(b, i) | u8(b, i + 1) << 8;
    }

    private static int le32(byte[] b, int i) {
        return le16(b, i) | le16(b, i + 2) << 16;
    }

    private static int u16(byte[] b, int i, boolean le) {
        return i < 0 || i + 2 > b.length ? 0 : le ? le16(b, i) : be16(b, i);
    }

    private static int u32(byte[] b, int i, boolean le) {
        return i < 0 || i + 4 > b.length ? 0 : le ? le32(b, i) : be32(b, i);
    }
}
