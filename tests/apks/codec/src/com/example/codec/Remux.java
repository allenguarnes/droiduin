package com.example.codec;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * MediaMuxer and MediaExtractor over samples copied from the fixtures, so no encoder is
 * needed: a file muxed at {@code System.nanoTime}-like times (15 hours in) starts at 0 with
 * the audio track 36 ms after the video, as on Android, and every sample reads back (the last
 * of each track too); and the profile, level and color keys
 * MediaExtractor reports for H.264 and HEVC, which a remux through MediaMuxer keeps, with the
 * same csd and samples.
 */
final class Remux {
    private static final String TAG = "Codec";
    private static final long START_US = 54_088_223_144L;

    private final Context mContext;

    Remux(Context context) {
        mContext = context;
    }

    void run() throws Exception {
        startTime();
        keys("red.mp4");
        try {
            keys("hevc.mp4");
        } catch (IOException missing) {
            Log.d(TAG, "skip: no hevc.mp4");
        }
    }

    /** A track's samples, times from its first. */
    private static final class Samples {
        MediaFormat format;
        final List<byte[]> data = new ArrayList<>();
        final List<MediaCodec.BufferInfo> infos = new ArrayList<>();

        void write(MediaMuxer m, int track, long at, int i) {
            MediaCodec.BufferInfo b = infos.get(i);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            info.set(0, b.size, at + b.presentationTimeUs, b.flags);
            m.writeSampleData(track, ByteBuffer.wrap(data.get(i)), info);
        }
    }

    private MediaExtractor open(String asset) throws IOException {
        MediaExtractor ex = new MediaExtractor();
        try (AssetFileDescriptor afd = mContext.getAssets().openFd(asset)) {
            ex.setDataSource(afd);
        }
        return ex;
    }

    private MediaExtractor open(File file) throws IOException {
        MediaExtractor ex = new MediaExtractor();
        ex.setDataSource(file.getPath());
        return ex;
    }

    /** The first track of {@code ex} whose MIME type starts with {@code prefix}; releases it. */
    private static Samples read(MediaExtractor ex, String prefix) {
        Samples s = new Samples();
        for (int i = 0; i < ex.getTrackCount() && s.format == null; i++) {
            if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME).startsWith(prefix)) {
                s.format = ex.getTrackFormat(i);
                ex.selectTrack(i);
            }
        }
        ByteBuffer buf = ByteBuffer.allocate(1 << 20);
        long first = Long.MIN_VALUE;
        int n;
        while ((n = ex.readSampleData(buf, 0)) >= 0) {
            if (first == Long.MIN_VALUE) {
                first = ex.getSampleTime();
            }
            byte[] d = new byte[n];
            buf.get(d, 0, n);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            info.set(0, n, ex.getSampleTime() - first,
                    (ex.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                            ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
            s.data.add(d);
            s.infos.add(info);
            ex.advance();
        }
        ex.release();
        return s;
    }

    /** The first sample time of each track of {@code file}, video first. */
    private long[] firstTimes(File file) throws IOException {
        MediaExtractor ex = open(file);
        long[] t = new long[2];
        for (int i = 0; i < ex.getTrackCount(); i++) {
            boolean video = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)
                    .startsWith("video/");
            ex.selectTrack(i);
            ex.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            t[video ? 0 : 1] = ex.getSampleTime();
            ex.unselectTrack(i);
        }
        ex.release();
        return t;
    }

    /**
     * Video at {@link #START_US} and audio 36 ms later, the audio written first: the earliest
     * track, not the first to arrive, becomes time 0.
     */
    private void startTime() throws IOException {
        Samples video = read(open("red.mp4"), "video/");
        Samples audio = read(open("sine.m4a"), "audio/");
        File file = new File(mContext.getCacheDir(), "start.mp4");
        MediaMuxer m = new MediaMuxer(file.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        int v = m.addTrack(video.format);
        int a = m.addTrack(audio.format);
        m.start();
        for (int i = 0; i < audio.data.size(); i++) {
            audio.write(m, a, START_US + 36_000, i);
        }
        for (int i = 0; i < video.data.size(); i++) {
            video.write(m, v, START_US, i);
        }
        m.stop();
        m.release();
        long[] t = firstTimes(file);
        // Every sample plays, the last of each track too (it lasts as long as the one before).
        int videoBack = read(open(file), "video/").data.size();
        int audioBack = read(open(file), "audio/").data.size();
        Log.d(TAG, "muxer start video0=" + t[0] + " audio0~36ms=" + (Math.abs(t[1] - 36_000) <= 1000
                ? "true" : t[1]) + " all=" + (videoBack == video.data.size()
                && audioBack == audio.data.size() ? "true" : videoBack + "/" + video.data.size()
                + "," + audioBack + "/" + audio.data.size()));
    }

    /**
     * The profile, level and color keys of {@code asset}'s video track, and whether a remux
     * through MediaMuxer reads back with the same keys, csd and samples.
     */
    private void keys(String asset) throws IOException {
        Samples s = read(open(asset), "video/");
        File file = new File(mContext.getCacheDir(), "remux-" + asset);
        MediaMuxer m = new MediaMuxer(file.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        int t = m.addTrack(s.format);
        m.start();
        for (int i = 0; i < s.data.size(); i++) {
            s.write(m, t, 0, i);
        }
        m.stop();
        m.release();
        Samples remuxed = read(open(file), "video/");
        MediaFormat back = remuxed.format;
        String diff = "";
        for (String key : new String[] {"csd-0", "csd-1"}) {
            if (!sameBuffer(s.format.getByteBuffer(key), back.getByteBuffer(key))) {
                diff += " " + key;
            }
        }
        for (String key : new String[] {MediaFormat.KEY_PROFILE, MediaFormat.KEY_LEVEL,
                MediaFormat.KEY_COLOR_STANDARD, MediaFormat.KEY_COLOR_RANGE,
                MediaFormat.KEY_COLOR_TRANSFER}) {
            if (s.format.containsKey(key) != back.containsKey(key) || (back.containsKey(key)
                    && s.format.getInteger(key) != back.getInteger(key))) {
                diff += " " + key;
            }
        }
        boolean same = remuxed.data.size() == s.data.size();
        for (int i = 0; same && i < s.data.size(); i++) {
            same = Arrays.equals(s.data.get(i), remuxed.data.get(i));
        }
        if (!same) {
            diff += " samples";
        }
        Log.d(TAG, "keys " + asset + " " + s.format.getString(MediaFormat.KEY_MIME)
                + " profile=" + get(s.format, MediaFormat.KEY_PROFILE)
                + " level=" + get(s.format, MediaFormat.KEY_LEVEL)
                + " color=" + get(s.format, MediaFormat.KEY_COLOR_STANDARD) + ","
                + get(s.format, MediaFormat.KEY_COLOR_RANGE) + ","
                + get(s.format, MediaFormat.KEY_COLOR_TRANSFER)
                + " remux=" + (diff.isEmpty() ? "same" : "differs:" + diff.trim()));
    }

    private static String get(MediaFormat f, String key) {
        return f.containsKey(key) ? "0x" + Integer.toHexString(f.getInteger(key)) : "none";
    }

    private static boolean sameBuffer(ByteBuffer a, ByteBuffer b) {
        return a == null ? b == null : b != null && a.duplicate().equals(b.duplicate());
    }
}
