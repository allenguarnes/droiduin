package com.example.codec;

import android.app.Activity;
import android.content.res.AssetFileDescriptor;
import android.graphics.SurfaceTexture;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Exercises MediaCodecList, MediaCodec (sync and async), MediaExtractor and MediaPlayer over
 * the fixtures tests/framework/codec.sh generates (1 s of a 440 Hz sine at amplitude 0.5;
 * 10 frames of solid red H.264). Logs one {@code D/Codec} line per check and timings as
 * {@code D/CodecPerf}, then finishes. With the extra {@code encodersOnly}, it only logs the
 * encoders MediaCodecList lists, as {@code D/CodecPerf: encoders:}, the line the full run logs.
 */
public class MainActivity extends Activity {
    private static final String TAG = "Codec";
    private static final long TIMEOUT_US = 10_000;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (getIntent().getBooleanExtra("encodersOnly", false)) {
            StringBuilder names = new StringBuilder();
            for (MediaCodecInfo info : new MediaCodecList(MediaCodecList.ALL_CODECS)
                    .getCodecInfos()) {
                if (info.isEncoder()) {
                    names.append(' ').append(info.getName());
                }
            }
            Log.d("CodecPerf", "encoders:" + names);
            finish();
            return;
        }
        new Thread(() -> {
            try {
                run();
            } catch (Throwable t) {
                Log.e(TAG, "failed", t);
            }
            Log.d(TAG, "done");
            runOnUiThread(this::finish);
        }, "CodecTest").start();
    }

    private void run() throws Exception {
        list();
        for (String asset : new String[] {"sine.m4a", "sine.aac", "sine.opus.ogg"}) {
            audio(asset);
        }
        try {
            xhe();
        } catch (RuntimeException e) {
            Log.d(TAG, "xhe failed: " + e);
        }
        seek();
        flushBeforeFormat();
        video();
        buffers();
        async();
        player();
        retriever();
        thumbnails();
        new Remux(this).run();
        new Encoding(this).run();
        perf();
        surfacePerf();
    }

    private void list() {
        MediaCodecList list = new MediaCodecList(MediaCodecList.REGULAR_CODECS);
        String aac = list.findDecoderForFormat(
                MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 44100, 2));
        String found = list.findDecoderForFormat(
                MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 1280, 720));
        // The software decoder, on every machine (HardwareActivity checks what is listed
        // before it where the GPU decodes).
        String avc = null;
        boolean listed = false;
        for (MediaCodecInfo info : list.getCodecInfos()) {
            listed |= info.getName().equals(found) && !info.isEncoder();
            if (!info.isEncoder() && info.isSoftwareOnly()
                    && info.getSupportedTypes()[0].equals(MediaFormat.MIMETYPE_VIDEO_AVC)) {
                avc = info.getName();
            }
        }
        MediaCodecInfo.CodecCapabilities caps = null;
        try {
            caps = MediaCodec.createByCodecName(aac).getCodecInfo()
                    .getCapabilitiesForType(MediaFormat.MIMETYPE_AUDIO_AAC);
        } catch (Exception e) {
            Log.e(TAG, "caps", e);
        }
        String encoder;
        try {
            MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).release();
            encoder = "created";
        } catch (IllegalArgumentException | java.io.IOException e) {
            encoder = e.getClass().getSimpleName();
        }
        Log.d(TAG, "list aac=" + aac + " avc=" + avc + " listed=" + listed
                + " rate48k=" + (caps != null && caps.getAudioCapabilities()
                        .isSampleRateSupported(48000))
                + " encoder=" + encoder);
        MediaCodecInfo.VideoCapabilities v = null;
        for (MediaCodecInfo info : list.getCodecInfos()) {
            if (info.getName().equals(avc)) {
                v = info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
                        .getVideoCapabilities();
            }
        }
        MediaCodecInfo.VideoCapabilities.PerformancePoint pp =
                new MediaCodecInfo.VideoCapabilities.PerformancePoint(1920, 1080, 60);
        Log.d(TAG, "caps widths=" + v.getSupportedWidths() + " heightsFor640="
                + v.getSupportedHeightsFor(640) + " rates=" + v.getSupportedFrameRates()
                + " achievable=" + v.getAchievableFrameRatesFor(640, 480)
                + " aacBitrate=" + (caps == null ? null : caps.getAudioCapabilities().getBitrateRange())
                + " pp=" + pp.covers(MediaCodecInfo.VideoCapabilities.PerformancePoint.HD_30)
                + "," + MediaCodecInfo.VideoCapabilities.PerformancePoint.FHD_60.equals(pp)
                + "," + pp.covers(MediaCodecInfo.VideoCapabilities.PerformancePoint.UHD_30));
    }

    private MediaExtractor extractor(String asset) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        try (AssetFileDescriptor afd = getAssets().openFd(asset)) {
            ex.setDataSource(afd);
        }
        return ex;
    }

    private static int track(MediaExtractor ex, String prefix) {
        for (int i = 0; i < ex.getTrackCount(); i++) {
            if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME).startsWith(prefix)) {
                return i;
            }
        }
        return -1;
    }

    /** Decoded 16-bit PCM: frames, RMS of channel 0, format changes, end of stream seen. */
    private static final class Pcm {
        long frames;
        double sumSquares;
        int formats;
        int rate;
        int channels;
        boolean eos;

        void add(ByteBuffer b, MediaCodec.BufferInfo info) {
            b.order(ByteOrder.LITTLE_ENDIAN);
            int n = info.size / 2 / channels;
            for (int i = 0; i < n; i++) {
                double s = b.getShort(info.offset + 2 * i * channels) / 32768.0;
                sumSquares += s * s;
            }
            frames += n;
        }

        double rms() {
            return Math.sqrt(sumSquares / Math.max(1, frames));
        }

        boolean sine(int expectRate) {
            return rate == expectRate && Math.abs(rms() - 0.3536) < 0.03
                    && Math.abs(frames - expectRate) < 2400;
        }
    }

    /** Feeds one extractor sample to input buffer {@code i}; false at the end of stream. */
    private static boolean feed(MediaCodec c, MediaExtractor ex, int i) {
        ByteBuffer b = c.getInputBuffer(i);
        int n = ex.readSampleData(b, 0);
        if (n < 0) {
            c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            return false;
        }
        c.queueInputBuffer(i, 0, n, ex.getSampleTime(), 0);
        ex.advance();
        return true;
    }

    private Pcm decodeSync(String asset) throws Exception {
        MediaExtractor ex = extractor(asset);
        int t = track(ex, "audio/");
        MediaFormat f = ex.getTrackFormat(t);
        ex.selectTrack(t);
        MediaCodec c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
        c.configure(f, null, null, 0);
        c.start();
        Pcm pcm = new Pcm();
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean inEos = false;
        while (!pcm.eos) {
            if (!inEos) {
                int i = c.dequeueInputBuffer(TIMEOUT_US);
                if (i >= 0) {
                    inEos = !feed(c, ex, i);
                }
            }
            int o = c.dequeueOutputBuffer(info, TIMEOUT_US);
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                MediaFormat out = c.getOutputFormat();
                pcm.rate = out.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                pcm.channels = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                pcm.formats++;
            } else if (o >= 0) {
                if (info.size > 0) {
                    pcm.add(c.getOutputBuffer(o), info);
                }
                pcm.eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                c.releaseOutputBuffer(o, false);
            }
        }
        c.stop();
        c.release();
        ex.release();
        return pcm;
    }

    private void audio(String asset) throws Exception {
        MediaExtractor ex = extractor(asset);
        MediaFormat f = ex.getTrackFormat(0);
        String csd = f.containsKey("csd-0") ? f.getByteBuffer("csd-0").remaining() + "B" : "none";
        ex.release();
        int rate = asset.contains("opus") ? 48000 : 44100;
        Pcm pcm = decodeSync(asset);
        Log.d(TAG, "decode " + asset + " tracks=1 mime=" + f.getString(MediaFormat.KEY_MIME)
                + " csd0=" + csd + " rate=" + pcm.rate + " ch=" + pcm.channels + " formats="
                + pcm.formats + " sine=" + pcm.sine(rate) + " eos=" + pcm.eos);
        if (!pcm.sine(rate)) {
            Log.d(TAG, asset + " frames=" + pcm.frames + " rms=" + pcm.rms());
        }
    }

    /**
     * xHE-AAC (USAC) speech.xhe as ExoPlayer feeds it (csd-0 = the AudioSpecificConfig, one
     * access unit per buffer), stopped once before configure the way Instagram's codec
     * preallocator does: every access unit comes out as a 2048-sample frame, audible (FDK
     * decodes the speech-mode frames FFmpeg can't; without FDK those are silence), and the
     * decoder lists xHE-AAC only when FDK is there.
     */
    private void xhe() throws Exception {
        byte[] file;
        try (java.io.InputStream in = getAssets().open("speech.xhe")) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
            }
            file = out.toByteArray();
        }
        ByteBuffer src = ByteBuffer.wrap(file);
        src.position(4);
        byte[] asc = new byte[src.getShort() & 0xffff];
        src.get(asc);
        MediaFormat f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 44100, 1);
        f.setString(MediaFormat.KEY_CODECS_STRING, "mp4a.40.42");
        f.setByteBuffer("csd-0", ByteBuffer.wrap(asc));
        MediaCodec c = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        boolean xheListed = false;
        for (MediaCodecInfo.CodecProfileLevel pl : c.getCodecInfo()
                .getCapabilitiesForType(MediaFormat.MIMETYPE_AUDIO_AAC).profileLevels) {
            xheListed |= pl.profile == MediaCodecInfo.CodecProfileLevel.AACObjectXHE;
        }
        String stopped = "ok";
        try {
            c.stop();
        } catch (IllegalStateException e) {
            stopped = "ISE";
        }
        c.configure(f, null, null, 0);
        c.start();
        Pcm pcm = new Pcm();
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        int units = 0;
        int outFrames = 0;
        boolean inEos = false;
        long pts = 0;
        while (!pcm.eos) {
            if (!inEos) {
                int i = c.dequeueInputBuffer(TIMEOUT_US);
                if (i >= 0) {
                    if (src.remaining() >= 2) {
                        int n = src.getShort() & 0xffff;
                        ByteBuffer b = c.getInputBuffer(i);
                        b.put(file, src.position(), n);
                        src.position(src.position() + n);
                        c.queueInputBuffer(i, 0, n, pts, 0);
                        pts += 2048 * 1_000_000L / 44100;
                        units++;
                    } else {
                        c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        inEos = true;
                    }
                }
            }
            int o = c.dequeueOutputBuffer(info, TIMEOUT_US);
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                MediaFormat out = c.getOutputFormat();
                pcm.rate = out.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                pcm.channels = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                pcm.formats++;
            } else if (o >= 0) {
                if (info.size > 0) {
                    pcm.add(c.getOutputBuffer(o), info);
                    outFrames++;
                }
                pcm.eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                c.releaseOutputBuffer(o, false);
            }
        }
        c.stop();
        c.release();
        Log.d(TAG, "xhe listed=" + xheListed + " stopBeforeConfigure=" + stopped + " units="
                + units + " frames=" + outFrames + " samples=" + (pcm.frames == 2048L * units)
                + " rate=" + pcm.rate + " ch=" + pcm.channels + " formats=" + pcm.formats
                + " audible=" + (pcm.rms() > 0.05) + " eos=" + pcm.eos);
        Log.d("CodecPerf", "xhe rms=" + String.format(java.util.Locale.ROOT, "%.3f", pcm.rms()));
    }

    private void seek() throws Exception {
        MediaExtractor ex = extractor("sine.m4a");
        ex.selectTrack(0);
        ex.seekTo(500_000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        long t = ex.getSampleTime();
        int flags = ex.getSampleFlags();
        ex.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        long t0 = ex.getSampleTime();
        int samples = 0;
        while (ex.advance()) {
            samples++;
        }
        long end = ex.getSampleTime();
        ex.release();
        Log.d(TAG, "seek half=" + (t > 400_000 && t <= 500_000) + " sync="
                + ((flags & MediaExtractor.SAMPLE_FLAG_SYNC) != 0) + " start=" + t0
                + " samples>40=" + (samples > 40) + " end=" + end);
    }

    /**
     * A flush before the app dequeued the output format (ExoPlayer seeking right after
     * prepare): the format is still reported before the first output buffer after the flush,
     * as Android reports it with the first buffer whose format the app hasn't seen.
     */
    private void flushBeforeFormat() throws Exception {
        MediaExtractor ex = extractor("sine.m4a");
        MediaFormat f = ex.getTrackFormat(0);
        ex.selectTrack(0);
        MediaCodec c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
        c.configure(f, null, null, 0);
        c.start();
        // Decode a few frames without dequeuing any output, then flush and start over.
        for (int n = 0; n < 8; n++) {
            int i = c.dequeueInputBuffer(TIMEOUT_US);
            if (i >= 0) {
                feed(c, ex, i);
            }
        }
        c.flush();
        ex.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        Pcm pcm = new Pcm();
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean inEos = false;
        boolean formatFirst = false;
        while (!pcm.eos) {
            if (!inEos) {
                int i = c.dequeueInputBuffer(TIMEOUT_US);
                if (i >= 0) {
                    inEos = !feed(c, ex, i);
                }
            }
            int o = c.dequeueOutputBuffer(info, TIMEOUT_US);
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                MediaFormat out = c.getOutputFormat();
                pcm.rate = out.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                pcm.channels = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                formatFirst |= pcm.formats == 0 && pcm.frames == 0;
                pcm.formats++;
            } else if (o >= 0) {
                if (info.size > 0 && pcm.channels > 0) {
                    pcm.add(c.getOutputBuffer(o), info);
                }
                pcm.eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                c.releaseOutputBuffer(o, false);
            }
        }
        c.stop();
        c.release();
        ex.release();
        Log.d(TAG, "flush beforeFormat formatFirst=" + formatFirst + " formats=" + pcm.formats
                + " sine=" + pcm.sine(44100) + " eos=" + pcm.eos);
    }

    private void video() throws Exception {
        MediaExtractor ex = extractor("red.mp4");
        int t = track(ex, "video/");
        MediaFormat f = ex.getTrackFormat(t);
        ex.selectTrack(t);
        HandlerThread ht = new HandlerThread("frames");
        ht.start();
        SurfaceTexture st = new SurfaceTexture(false);
        AtomicInteger shown = new AtomicInteger();
        st.setOnFrameAvailableListener(s -> shown.incrementAndGet(), new Handler(ht.getLooper()));
        Surface surface = new Surface(st);
        MediaCodec c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
        c.configure(f, surface, null, 0);
        c.start();
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean inEos = false;
        boolean outEos = false;
        int frames = 0;
        String size = "?";
        String planes = "?";
        while (!outEos) {
            if (!inEos) {
                int i = c.dequeueInputBuffer(TIMEOUT_US);
                if (i >= 0) {
                    inEos = !feed(c, ex, i);
                }
            }
            int o = c.dequeueOutputBuffer(info, TIMEOUT_US);
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                MediaFormat out = c.getOutputFormat();
                size = out.getInteger(MediaFormat.KEY_WIDTH) + "x"
                        + out.getInteger(MediaFormat.KEY_HEIGHT);
            } else if (o >= 0) {
                if (info.size > 0) {
                    if (frames++ == 0) {
                        planes = planes(c.getOutputImage(o));
                    }
                }
                outEos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                c.releaseOutputBuffer(o, info.size > 0);
            }
        }
        // A player looping or replaying: flush after the end of stream, seek to 0, decode
        // the whole clip again.
        c.flush();
        ex.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        int replayed = 0;
        inEos = false;
        outEos = false;
        long deadline = System.currentTimeMillis() + 10_000;
        while (!outEos && System.currentTimeMillis() < deadline) {
            if (!inEos) {
                int i = c.dequeueInputBuffer(TIMEOUT_US);
                if (i >= 0) {
                    inEos = !feed(c, ex, i);
                }
            }
            int o = c.dequeueOutputBuffer(info, TIMEOUT_US);
            if (o >= 0) {
                replayed += info.size > 0 ? 1 : 0;
                outEos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                c.releaseOutputBuffer(o, false);
            }
        }
        c.release();
        ex.release();
        Thread.sleep(200);
        Log.d(TAG, "video mime=" + f.getString(MediaFormat.KEY_MIME) + " csd="
                + f.containsKey("csd-0") + "," + f.containsKey("csd-1") + " size=" + size
                + " frames=" + frames + " " + planes + " surfaceFrames>0=" + (shown.get() > 0)
                + " replayed=" + replayed);
        surface.release();
        st.release();
        ht.quit();
    }

    private static boolean zero(ByteBuffer buffer) {
        ByteBuffer b = buffer.duplicate();
        b.clear();
        for (int i = 0; i < b.capacity(); i++) {
            if (b.get(i) != 0) {
                return false;
            }
        }
        return true;
    }

    /**
     * A codec's buffers: outputs are read-only and exactly one frame, and the memory of an
     * input and an output the app still holds is given back when the codec is released (they
     * read as zeros), after which reading and writing them, from natives too, is harmless.
     */
    private void buffers() throws Exception {
        MediaExtractor ex = extractor("red.mp4");
        int t = track(ex, "video/");
        MediaFormat f = ex.getTrackFormat(t);
        ex.selectTrack(t);
        // An understated max-input-size: the decoder still gives inputs a frame fits in.
        f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1024);
        MediaCodec c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
        c.configure(f, null, null, 0);
        c.start();
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        ByteBuffer in = null;
        ByteBuffer out = null;
        boolean inEos = false;
        long deadline = System.currentTimeMillis() + 10_000;
        while (out == null && System.currentTimeMillis() < deadline) {
            if (!inEos) {
                int i = c.dequeueInputBuffer(TIMEOUT_US);
                if (i >= 0) {
                    in = c.getInputBuffer(i);
                    inEos = !feed(c, ex, i);
                }
            }
            int o = c.dequeueOutputBuffer(info, TIMEOUT_US);
            if (o >= 0 && info.size > 0) {
                out = c.getOutputBuffer(o);
            } else if (o >= 0) {
                c.releaseOutputBuffer(o, false);
            }
        }
        if (in == null || out == null) {
            Log.d(TAG, "buffers none");
            return;
        }
        String shape = "roomy=" + (in.capacity() >= 320 * 240 * 3 / 4)
                + " readOnly=" + out.isReadOnly() + " exact="
                + (out.capacity() == 320 * 240 * 3 / 2) + " held=" + (!zero(in) && !zero(out));
        c.release();
        boolean freed = zero(in) && zero(out);
        // What an app might still do with them: read, write, hand them to an extractor.
        in.put(0, (byte) 1);
        ex.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        int n = ex.readSampleData(in, 0);
        ex.release();
        Log.d(TAG, "buffers " + shape + " freedOnRelease=" + freed + " staleUse="
                + (n > 0 && !zero(in) && zero(out)));
    }

    /** "planes=Y,U,V" at the frame center if each is near solid red's BT.601 value. */
    private static String planes(Image img) {
        Image.Plane[] p = img.getPlanes();
        int[] want = {81, 90, 240};
        StringBuilder sb = new StringBuilder("planes=");
        for (int i = 0; i < 3; i++) {
            int div = i == 0 ? 1 : 2;
            int x = img.getWidth() / div / 2;
            int y = img.getHeight() / div / 2;
            int v = p[i].getBuffer().get(y * p[i].getRowStride() + x * p[i].getPixelStride())
                    & 0xff;
            sb.append(i == 0 ? "" : ",").append(Math.abs(v - want[i]) <= 4 ? "ok" : "" + v);
        }
        return sb.append(" stride=").append(p[0].getRowStride()).append("/")
                .append(p[1].getRowStride()).toString();
    }

    private void async() throws Exception {
        Pcm sync = decodeSync("sine.m4a");
        MediaExtractor ex = extractor("sine.m4a");
        MediaFormat f = ex.getTrackFormat(0);
        ex.selectTrack(0);
        HandlerThread ht = new HandlerThread("callbacks");
        ht.start();
        Pcm pcm = new Pcm();
        CountDownLatch done = new CountDownLatch(1);
        boolean[] onThread = {true};
        MediaCodec c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
        c.setCallback(new MediaCodec.Callback() {
            boolean inEos;

            @Override
            public void onInputBufferAvailable(MediaCodec codec, int index) {
                onThread[0] &= Thread.currentThread() == ht;
                if (!inEos) {
                    inEos = !feed(codec, ex, index);
                }
            }

            @Override
            public void onOutputBufferAvailable(MediaCodec codec, int index,
                    MediaCodec.BufferInfo info) {
                if (info.size > 0) {
                    pcm.add(codec.getOutputBuffer(index), info);
                }
                codec.releaseOutputBuffer(index, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    pcm.eos = true;
                    done.countDown();
                }
            }

            @Override
            public void onOutputFormatChanged(MediaCodec codec, MediaFormat format) {
                pcm.rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                pcm.channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                pcm.formats++;
            }

            @Override
            public void onError(MediaCodec codec, MediaCodec.CodecException e) {
                Log.e(TAG, "async", e);
                done.countDown();
            }
        }, new Handler(ht.getLooper()));
        c.configure(f, null, null, 0);
        c.start();
        boolean finished = done.await(5, TimeUnit.SECONDS);
        c.release();
        ex.release();
        ht.quit();
        Log.d(TAG, "async finished=" + finished + " sameFrames=" + (pcm.frames == sync.frames)
                + " formats=" + pcm.formats + " sine=" + pcm.sine(44100) + " onHandler="
                + onThread[0]);
    }

    private void player() throws Exception {
        MediaPlayer mp = new MediaPlayer();
        try (AssetFileDescriptor afd = getAssets().openFd("sine.m4a")) {
            mp.setDataSource(afd);
        }
        CountDownLatch completed = new CountDownLatch(1);
        mp.setOnCompletionListener(p -> completed.countDown());
        mp.prepare();
        int duration = mp.getDuration();
        long start = System.nanoTime();
        mp.start();
        boolean done = completed.await(5, TimeUnit.SECONDS);
        long ms = (System.nanoTime() - start) / 1_000_000;
        mp.release();
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try (AssetFileDescriptor afd = getAssets().openFd("sine.opus.ogg")) {
            r.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
        }
        String opus = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
        r.release();
        Log.d(TAG, "mediaplayer m4a duration~1s=" + (Math.abs(duration - 1000) < 60)
                + " completed=" + done + " paced=" + (ms > 800) + " opusRetriever~1s="
                + (opus != null && Math.abs(Integer.parseInt(opus) - 1000) < 60));
    }

    /** MediaMetadataRetriever over the FFmpeg demuxer: video metadata, frames, tags, cover. */
    private void retriever() throws Exception {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try (AssetFileDescriptor afd = getAssets().openFd("red.mp4")) {
            r.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
        }
        String video = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) + " "
                + r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH) + "x"
                + r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
        int ms = Integer.parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
        android.graphics.Bitmap frame = r.getFrameAtTime(500_000,
                MediaMetadataRetriever.OPTION_CLOSEST);
        int px = frame.getPixel(160, 120);
        boolean red = android.graphics.Color.red(px) > 200 && android.graphics.Color.green(px) < 60;
        android.graphics.Bitmap scaled = r.getScaledFrameAtTime(0,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 160);
        int frames = r.getFramesAtIndex(2, 3).size();
        byte[] noCover = r.getEmbeddedPicture();
        r.release();

        byte[] bytes;
        try (java.io.InputStream in = getAssets().open("cover.m4a")) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
            }
            bytes = out.toByteArray();
        }
        r = new MediaMetadataRetriever();
        r.setDataSource(new android.media.MediaDataSource() {
            @Override
            public int readAt(long position, byte[] buffer, int offset, int size) {
                if (position >= bytes.length) {
                    return -1;
                }
                int n = (int) Math.min(size, bytes.length - position);
                System.arraycopy(bytes, (int) position, buffer, offset, n);
                return n;
            }

            @Override
            public long getSize() {
                return bytes.length;
            }

            @Override
            public void close() {
            }
        });
        int coverMs = Integer.parseInt(
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
        byte[] cover = r.getEmbeddedPicture();
        String tags = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE) + "/"
                + r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST) + "/"
                + r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO);
        r.release();
        Log.d(TAG, "retriever video=" + video + " duration~1s=" + (Math.abs(ms - 1000) < 60)
                + " frame=" + frame.getWidth() + "x" + frame.getHeight() + " red=" + red
                + " scaled=" + scaled.getWidth() + "x" + scaled.getHeight() + " frames=" + frames
                + " noCover=" + (noCover == null) + " dataSource~1s="
                + (Math.abs(coverMs - 1000) < 60) + " tags=" + tags + " cover=" + (cover != null
                        && (cover[0] & 0xff) == 0xff && (cover[1] & 0xff) == 0xd8));
    }

    /** ThumbnailUtils over the retriever and ExifInterface over a JPEG it writes. */
    private void thumbnails() throws Exception {
        java.io.File mp4 = new java.io.File(getCacheDir(), "red.mp4");
        try (java.io.InputStream in = getAssets().open("red.mp4");
                java.io.OutputStream out = new java.io.FileOutputStream(mp4)) {
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
            }
        }
        android.graphics.Bitmap video = android.media.ThumbnailUtils.createVideoThumbnail(mp4,
                new android.util.Size(160, 160), null);
        java.io.File jpg = new java.io.File(getCacheDir(), "photo.jpg");
        android.graphics.Bitmap photo = android.graphics.Bitmap.createBitmap(80, 40,
                android.graphics.Bitmap.Config.ARGB_8888);
        photo.eraseColor(android.graphics.Color.GREEN);
        try (java.io.OutputStream out = new java.io.FileOutputStream(jpg)) {
            photo.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, out);
        }
        android.media.ExifInterface exif = new android.media.ExifInterface(jpg.getPath());
        exif.setAttribute(android.media.ExifInterface.TAG_ORIENTATION,
                Integer.toString(android.media.ExifInterface.ORIENTATION_ROTATE_90));
        exif.setAttribute(android.media.ExifInterface.TAG_MAKE, "Droiduin");
        exif.saveAttributes();
        exif = new android.media.ExifInterface(jpg.getPath());
        android.graphics.Bitmap thumb = android.media.ThumbnailUtils.createImageThumbnail(jpg,
                new android.util.Size(40, 40), null);
        android.graphics.Bitmap center = android.media.ThumbnailUtils.extractThumbnail(photo,
                20, 20);
        Log.d(TAG, "thumbnails video=" + video.getWidth() + "x" + video.getHeight()
                + " exif=" + exif.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 0)
                + "," + exif.getAttribute(android.media.ExifInterface.TAG_MAKE) + " image40="
                + (Math.max(thumb.getWidth(), thumb.getHeight()) == 40) + " extract=" + center.getWidth()
                + "x" + center.getHeight());
    }

    /**
     * Decode to a Surface, as ExoPlayer plays video into a TextureView's SurfaceTexture: per
     * fixture (H.264, HEVC, VP9, AV1 at 720x1280 and 1080x1920, generated by codec.sh), µs per
     * frame decoding only, then decoding and rendering each frame (releaseOutputBuffer with
     * render) into a SurfaceTexture of the video's size, and the frames that reached it; over
     * each clip's first {@link #SURFACE_PERF_FRAMES} frames.
     */
    private void surfacePerf() throws Exception {
        for (String asset : getAssets().list("")) {
            if (!asset.startsWith("surf-")) {
                continue;
            }
            long decode = decodeTo(asset, false);
            long render = decodeTo(asset, true);
            Log.d("CodecPerf", "surface " + asset + " " + (decode & 0xffff) + " frames: decode "
                    + (decode >> 16) + " us/frame, decode+render " + (render >> 16)
                    + " us/frame (render " + ((render >> 16) - (decode >> 16))
                    + "), shown " + mShown.get());
        }
    }

    private static final int SURFACE_PERF_FRAMES = 30;
    private final AtomicInteger mShown = new AtomicInteger();

    /** Decodes {@code asset}'s video, rendering to a SurfaceTexture if {@code render}: µs per frame << 16 | frames. */
    private long decodeTo(String asset, boolean render) throws Exception {
        MediaExtractor ex = extractor(asset);
        int t = track(ex, "video/");
        MediaFormat f = ex.getTrackFormat(t);
        ex.selectTrack(t);
        SurfaceTexture st = null;
        Surface surface = null;
        mShown.set(0);
        if (render) {
            st = new SurfaceTexture(false);
            st.setDefaultBufferSize(f.getInteger(MediaFormat.KEY_WIDTH),
                    f.getInteger(MediaFormat.KEY_HEIGHT));
            st.setOnFrameAvailableListener(s -> mShown.incrementAndGet(), null);
            surface = new Surface(st);
        }
        MediaCodec c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
        c.configure(f, surface, null, 0);
        c.start();
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean inEos = false;
        boolean outEos = false;
        int frames = 0;
        int fed = 0;
        long start = System.nanoTime();
        while (!outEos) {
            if (!inEos) {
                int i = c.dequeueInputBuffer(TIMEOUT_US);
                if (i >= 0 && fed++ == SURFACE_PERF_FRAMES) {
                    c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                    inEos = true;
                } else if (i >= 0) {
                    inEos = !feed(c, ex, i);
                }
            }
            int o = c.dequeueOutputBuffer(info, TIMEOUT_US);
            if (o >= 0) {
                frames += info.size > 0 ? 1 : 0;
                outEos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                c.releaseOutputBuffer(o, render && info.size > 0);
            }
        }
        long us = (System.nanoTime() - start) / 1000;
        c.release();
        ex.release();
        if (surface != null) {
            surface.release();
            st.release();
        }
        return us / Math.max(1, frames) << 16 | frames;
    }

    /** µs per decoded frame over the perf fixtures, decode only (no rendering). */
    private void perf() throws Exception {
        for (String asset : new String[] {"perf.m4a", "perf720.mp4"}) {
            MediaExtractor ex = extractor(asset);
            int t = track(ex, asset.endsWith("mp4") ? "video/" : "audio/");
            MediaFormat f = ex.getTrackFormat(t);
            ex.selectTrack(t);
            MediaCodec c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
            c.configure(f, null, null, 0);
            c.start();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inEos = false;
            boolean outEos = false;
            int frames = 0;
            long start = System.nanoTime();
            while (!outEos) {
                if (!inEos) {
                    int i = c.dequeueInputBuffer(TIMEOUT_US);
                    if (i >= 0) {
                        inEos = !feed(c, ex, i);
                    }
                }
                int o = c.dequeueOutputBuffer(info, TIMEOUT_US);
                if (o >= 0) {
                    frames += info.size > 0 ? 1 : 0;
                    outEos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    c.releaseOutputBuffer(o, false);
                }
            }
            long us = (System.nanoTime() - start) / 1000;
            c.release();
            ex.release();
            Log.d("CodecPerf", asset + " frames=" + frames + " us/frame=" + us / Math.max(1, frames));
        }
    }
}
