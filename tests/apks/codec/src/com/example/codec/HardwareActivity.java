package com.example.codec;

import android.app.Activity;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.util.Range;
import android.view.Surface;
import android.view.SurfaceView;
import android.view.TextureView;
import android.widget.LinearLayout;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Video decoders as an app sees them, hardware or software, over the {@code hw-*} fixtures
 * tests/framework/codec.sh generates (each one second of red, green, blue and white at
 * 10 fps, a key frame every 2 s). Run live in a compositor: the test reads the screen.
 * Logs one {@code D/Hw} line per check (the same whichever decoder runs), the decoders'
 * names and measurements as {@code D/HwInfo}, then finishes:
 * the first decoder MediaCodecList gives for each type and whether its flags, sizes, rates
 * and performance points agree with its kind; each fixture decoded to ByteBuffers, the
 * centre of a red and a blue frame read from the Image's planes; a decoder fed a 640x480
 * stream and then a 1280x720 one (adaptive playback); each fixture decoded to the
 * SurfaceView, held on a red frame, on a blue one, and on the first frame again after a flush
 * and a seek, for the test to check the screen.
 *
 * <p>With {@code -Dhw.perf=1} it times the {@code bench-*} assets instead (none in the
 * test's fixtures; 1080p clips put there by hand) and logs {@code D/CodecPerf} lines: each
 * decoded and shown on a SurfaceView as fast as it goes (frames per second, process CPU time
 * per frame, resident memory), decoded to ByteBuffers with every Image read, and three
 * decoders at once paced at 30 fps on three SurfaceViews (process CPU use).
 */
public class HardwareActivity extends Activity {
    private static final String TAG = "Hw";
    private static final long TIMEOUT_US = 10_000;
    /** How long a frame stays up for the test to read the screen. */
    private static final long HOLD_MS = 900;

    private static final int GL_TEXTURE_EXTERNAL_OES = 0x8D65;

    private SurfaceView mView;
    private LinearLayout mRoot;
    /** Under {@link #mView}, from {@link #addTexture}. */
    private TextureView mTexture;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        mView = new SurfaceView(this);
        root.addView(mView, new LinearLayout.LayoutParams(320, 240));
        boolean perf = "1".equals(System.getProperty("hw.perf"));
        SurfaceView[] more = {new SurfaceView(this), new SurfaceView(this)};
        if (perf) {
            for (SurfaceView v : more) {
                root.addView(v, new LinearLayout.LayoutParams(320, 240));
            }
        }
        mRoot = root;
        setContentView(root);
        new Thread(() -> {
            try {
                if (perf) {
                    perf(new SurfaceView[] {mView, more[0], more[1]});
                    return;
                }
                list(MediaFormat.MIMETYPE_VIDEO_AVC);
                list(MediaFormat.MIMETYPE_VIDEO_HEVC);
                String[] assets = getAssets().list("");
                for (String asset : assets) {
                    if (asset.startsWith("hw-")) {
                        buffers(asset);
                    }
                }
                adaptive();
                longRun("hw-sd-avc.mp4");
                awaitSurface(mView);
                for (String asset : assets) {
                    if (asset.startsWith("hw-")) {
                        surface(asset);
                    }
                }
                swap("hw-sd-avc.mp4");
                addTexture();
                for (String asset : assets) {
                    if (asset.startsWith("hw-") || asset.startsWith("tx-")) {
                        texture(asset);
                    }
                }
                textureSwap("hw-hd-avc.mp4");
                for (String asset : assets) {
                    if (asset.endsWith("-avc.mp4") || asset.startsWith("tx-")) {
                        gl(asset);
                    }
                }
            } catch (Throwable t) {
                Log.e(TAG, "failed", t);
            } finally {
                Log.d(TAG, "done");
                runOnUiThread(this::finish);
            }
        }, "HwTest").start();
    }

    private static void awaitSurface(SurfaceView view) {
        long t0 = SystemClock.uptimeMillis();
        while (!view.getHolder().getSurface().isValid()
                && SystemClock.uptimeMillis() - t0 < 5000) {
            SystemClock.sleep(20);
        }
    }

    private static long rssKb(String key) {
        try (java.io.BufferedReader r = new java.io.BufferedReader(
                new java.io.FileReader("/proc/self/status"))) {
            for (String line = r.readLine(); line != null; line = r.readLine()) {
                if (line.startsWith(key)) {
                    return Long.parseLong(line.replaceAll("[^0-9]", ""));
                }
            }
        } catch (java.io.IOException | NumberFormatException e) {
            // Not readable here: reported as 0.
        }
        return 0;
    }

    /** The timings of {@code -Dhw.perf=1}; printed, compared by nobody. */
    private void perf(SurfaceView[] views) throws Exception {
        for (SurfaceView v : views) {
            awaitSurface(v);
        }
        for (String asset : getAssets().list("")) {
            if (!asset.startsWith("bench-")) {
                continue;
            }
            for (boolean shown : new boolean[] {true, false}) {
                // Once to open the device and fill the caches, then the measured passes.
                play(asset, shown ? views[0] : null, 30, 0);
                long cpu0 = android.os.Process.getElapsedCpuTime();
                long t0 = System.nanoTime();
                int frames = 0;
                String codec = "";
                for (int pass = 0; pass < 3; pass++) {
                    frames += play(asset, shown ? views[0] : null, Integer.MAX_VALUE, 0);
                }
                double ms = (System.nanoTime() - t0) / 1e6;
                long cpu = android.os.Process.getElapsedCpuTime() - cpu0;
                Log.d("CodecPerf", String.format(java.util.Locale.ROOT,
                        "%s %s: %d frames, %.0f fps, cpu %.3f ms/frame, rss %d MB (peak %d MB)",
                        shown ? "show" : "read", asset, frames, frames * 1000 / ms,
                        cpu / (double) Math.max(1, frames), rssKb("VmRSS:") / 1024,
                        rssKb("VmHWM:") / 1024));
            }
            long cpu0 = android.os.Process.getElapsedCpuTime();
            long t0 = System.nanoTime();
            int[] frames = new int[views.length];
            Thread[] threads = new Thread[views.length];
            for (int i = 0; i < views.length; i++) {
                int at = i;
                threads[i] = new Thread(() -> {
                    try {
                        frames[at] = play(asset, views[at], 150, 33_333);
                    } catch (Exception e) {
                        Log.e(TAG, "three", e);
                    }
                }, "HwPerf" + i);
                threads[i].start();
            }
            int total = 0;
            for (int i = 0; i < views.length; i++) {
                threads[i].join();
                total += frames[i];
            }
            double ms = (System.nanoTime() - t0) / 1e6;
            long cpu = android.os.Process.getElapsedCpuTime() - cpu0;
            Log.d("CodecPerf", String.format(java.util.Locale.ROOT,
                    "three %s at 30 fps: %d frames in %.1f s, cpu %.1f%% of a core, rss %d MB",
                    asset, total, ms / 1000, cpu * 100 / ms, rssKb("VmRSS:") / 1024));
        }
    }

    /**
     * Decodes up to {@code count} frames of {@code asset}: shown on {@code view}, or with no
     * view to ByteBuffers, a byte of each plane read. {@code periodUs} paces the frames
     * (0: as fast as they come). The frames that came out.
     */
    private int play(String asset, SurfaceView view, int count, long periodUs) throws Exception {
        MediaExtractor ex = extractor(asset);
        MediaFormat f = format(ex);
        MediaCodec c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
        c.configure(f, view != null ? view.getHolder().getSurface() : null, null, 0);
        c.start();
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean inEos = false;
        int frames = 0;
        int sum = 0;
        long start = System.nanoTime();
        while (frames < count) {
            if (!inEos) {
                int i = c.dequeueInputBuffer(periodUs > 0 ? 1000 : TIMEOUT_US);
                if (i >= 0) {
                    inEos = !feed(c, ex, i);
                }
            }
            int o = c.dequeueOutputBuffer(info, periodUs > 0 ? 1000 : TIMEOUT_US);
            if (o >= 0) {
                boolean frame = info.size > 0;
                if (frame && periodUs > 0) {
                    long due = start + frames * periodUs * 1000;
                    long wait = (due - System.nanoTime()) / 1_000_000;
                    if (wait > 0) {
                        SystemClock.sleep(wait);
                    }
                }
                if (frame && view == null) {
                    Image img = c.getOutputImage(o);
                    for (Image.Plane p : img.getPlanes()) {
                        sum += p.getBuffer().get(0);
                    }
                }
                c.releaseOutputBuffer(o, frame && view != null);
                frames += frame ? 1 : 0;
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    break;
                }
            }
        }
        if (frames == 0 || sum == Integer.MIN_VALUE) {
            Log.d(TAG, "play " + asset + " gave no frame");
        }
        Log.d("HwInfo", "play " + asset + " codec=" + c.getName());
        c.release();
        ex.release();
        return frames;
    }

    /** The first decoder listed for {@code mime}: its kind, and whether what it claims fits. */
    private void list(String mime) {
        MediaCodecInfo first = null;
        boolean softwareAfter = false;
        String software = "c2.droiduin." + mime.substring(mime.indexOf('/') + 1) + ".decoder";
        for (MediaCodecInfo info : new MediaCodecList(MediaCodecList.ALL_CODECS).getCodecInfos()) {
            if (info.isEncoder() || !info.getSupportedTypes()[0].equals(mime)) {
                continue;
            }
            if (first == null) {
                first = info;
            } else if (!info.isHardwareAccelerated() && info.isSoftwareOnly()) {
                softwareAfter = true;
            }
        }
        if (first == null) {
            Log.d(TAG, "list " + mime + " none");
            return;
        }
        MediaCodecInfo.VideoCapabilities v = first.getCapabilitiesForType(mime)
                .getVideoCapabilities();
        List<MediaCodecInfo.VideoCapabilities.PerformancePoint> points =
                v.getSupportedPerformancePoints();
        Range<Double> achievable = v.getAchievableFrameRatesFor(1280, 720);
        boolean hardware = first.isHardwareAccelerated();
        boolean fits;
        if (hardware) {
            // A hardware decoder: vendor, not software-only, the software one listed after
            // it, with measurements; what it lists it also accepts.
            fits = first.isVendor() && !first.isSoftwareOnly() && softwareAfter
                    && !first.getName().equals(software) && points != null && !points.isEmpty()
                    && achievable != null && achievable.getLower() > 0
                    && achievable.getUpper() >= achievable.getLower();
            int w = v.getSupportedWidths().getUpper();
            fits &= !v.isSizeSupported(w + 2, 2) && v.isSizeSupported(1920, 1080);
            for (MediaCodecInfo.VideoCapabilities.PerformancePoint p : points) {
                fits &= !p.covers(new MediaCodecInfo.VideoCapabilities.PerformancePoint(
                        w * 2, w * 2, 1));
            }
            double top = v.getSupportedFrameRatesFor(1920, 1080).getUpper();
            fits &= top > 0 && v.areSizeAndRateSupported(1920, 1080, top)
                    && !v.areSizeAndRateSupported(1920, 1080, top + 1)
                    && top <= v.getSupportedFrameRates().getUpper();
        } else {
            fits = first.isSoftwareOnly() && !first.isVendor() && !softwareAfter
                    && first.getName().equals(software) && points == null && achievable == null;
        }
        String found = new MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(
                MediaFormat.createVideoFormat(mime, 1280, 720));
        // A picture larger than any decoder was measured at still finds the software one.
        String huge = new MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(
                MediaFormat.createVideoFormat(mime, 8192, 8192));
        Log.d(TAG, "list " + mime + " fits=" + fits + " found=" + first.getName().equals(found)
                + " huge=" + software.equals(huge));
        Log.d("HwInfo", mime + " first=" + first.getName() + " hardware=" + hardware
                + " widths=" + v.getSupportedWidths() + " heights=" + v.getSupportedHeights()
                + " rates=" + v.getSupportedFrameRates() + " rates1080="
                + v.getSupportedFrameRatesFor(1920, 1080) + " achievable720=" + achievable
                + " points=" + points);
    }

    private MediaExtractor extractor(String asset) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        try (AssetFileDescriptor afd = getAssets().openFd(asset)) {
            ex.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
        }
        for (int i = 0; i < ex.getTrackCount(); i++) {
            if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME).startsWith("video/")) {
                ex.selectTrack(i);
                return ex;
            }
        }
        throw new IllegalStateException("no video in " + asset);
    }

    private static MediaFormat format(MediaExtractor ex) {
        return ex.getTrackFormat(ex.getSampleTrackIndex());
    }

    /** Queues the extractor's sample (or the end of stream); false at the end. */
    private static boolean feed(MediaCodec c, MediaExtractor ex, int i) {
        ByteBuffer in = c.getInputBuffer(i);
        int n = ex.readSampleData(in, 0);
        if (n < 0) {
            c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            return false;
        }
        // The sync flag is the key frame flag, as players pass it on.
        c.queueInputBuffer(i, 0, n, ex.getSampleTime(), ex.getSampleFlags());
        ex.advance();
        return true;
    }

    /**
     * The colour at the centre of a decoded 4:2:0 Image, converted with the matrix its
     * format states (BT.601 limited range when it states none, as Android assumes).
     */
    private static String color(Image img, MediaFormat f) {
        int w = img.getWidth();
        int h = img.getHeight();
        Image.Plane[] p = img.getPlanes();
        int y = sample(p[0], w / 2, h / 2);
        int u = sample(p[1], w / 4, h / 4);
        int v = sample(p[2], w / 4, h / 4);
        boolean bt709 = f.getInteger(MediaFormat.KEY_COLOR_STANDARD, 0)
                == MediaFormat.COLOR_STANDARD_BT709;
        double kr = bt709 ? 0.2126 : 0.299;
        double kb = bt709 ? 0.0722 : 0.114;
        double kg = 1 - kr - kb;
        double luma = (y - 16) * 255.0 / 219;
        double cb = (u - 128) * 255.0 / 224;
        double cr = (v - 128) * 255.0 / 224;
        double r = luma + 2 * (1 - kr) * cr;
        double b = luma + 2 * (1 - kb) * cb;
        double g = (luma - kr * r - kb * b) / kg;
        return name(r, g, b);
    }

    private static int sample(Image.Plane plane, int x, int y) {
        return plane.getBuffer().get(y * plane.getRowStride() + x * plane.getPixelStride()) & 0xff;
    }

    private static String name(double r, double g, double b) {
        String[] names = {"red", "green", "blue", "white", "black"};
        int[][] rgb = {{255, 0, 0}, {0, 255, 0}, {0, 0, 255}, {255, 255, 255}, {0, 0, 0}};
        for (int i = 0; i < names.length; i++) {
            if (Math.abs(r - rgb[i][0]) < 24 && Math.abs(g - rgb[i][1]) < 24
                    && Math.abs(b - rgb[i][2]) < 24) {
                return names[i];
            }
        }
        return "?" + Math.round(r) + "," + Math.round(g) + "," + Math.round(b);
    }

    /** Decodes {@code asset} to ByteBuffers: its frames, and the colour of two of them. */
    private void buffers(String asset) throws Exception {
        MediaExtractor ex = extractor(asset);
        MediaFormat f = format(ex);
        MediaCodec c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
        c.configure(f, null, null, 0);
        c.start();
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        MediaFormat out = c.getOutputFormat();
        boolean inEos = false;
        boolean outEos = false;
        int frames = 0;
        String first = "?";
        String at25 = "?";
        long deadline = SystemClock.uptimeMillis() + 20_000;
        while (!outEos && SystemClock.uptimeMillis() < deadline) {
            if (!inEos) {
                int i = c.dequeueInputBuffer(TIMEOUT_US);
                if (i >= 0) {
                    inEos = !feed(c, ex, i);
                }
            }
            int o = c.dequeueOutputBuffer(info, TIMEOUT_US);
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                out = c.getOutputFormat();
            } else if (o >= 0) {
                if (info.size > 0) {
                    if (frames == 0 || frames == 25) {
                        String color = color(c.getOutputImage(o), out);
                        if (frames == 0) {
                            first = color;
                        } else {
                            at25 = color;
                        }
                    }
                    frames++;
                }
                outEos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                c.releaseOutputBuffer(o, false);
            }
        }
        Log.d(TAG, "buffer " + asset + " size=" + out.getInteger(MediaFormat.KEY_WIDTH) + "x"
                + out.getInteger(MediaFormat.KEY_HEIGHT) + " frames=" + frames + " first="
                + first + " at25=" + at25 + " eos=" + outEos);
        Log.d("HwInfo", "buffer " + asset + " codec=" + c.getName());
        c.release();
        ex.release();
    }

    /**
     * Decodes {@code asset} to ByteBuffers five times over with one decoder, as a transcode
     * of a long video does (a decoder that reads frames back moves to the GPU only once it
     * has decoded for a while, where the machine reads back faster than software decodes):
     * its frames, and the colours of the last pass.
     */
    private void longRun(String asset) throws Exception {
        MediaExtractor ex = extractor(asset);
        MediaFormat f = format(ex);
        MediaCodec c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
        c.configure(f, null, null, 0);
        c.start();
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        MediaFormat out = c.getOutputFormat();
        final int passes = 5;
        int pass = 1;
        long offsetUs = 0;
        long lastUs = 0;
        boolean inEos = false;
        boolean outEos = false;
        int frames = 0;
        String first = "?";
        String at25 = "?";
        long deadline = SystemClock.uptimeMillis() + 30_000;
        while (!outEos && SystemClock.uptimeMillis() < deadline) {
            int i = inEos ? -1 : c.dequeueInputBuffer(TIMEOUT_US);
            if (i >= 0) {
                ByteBuffer in = c.getInputBuffer(i);
                int n = ex.readSampleData(in, 0);
                if (n < 0 && pass < passes) {
                    pass++;
                    offsetUs = lastUs + 100_000;
                    ex.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                    n = ex.readSampleData(in, 0);
                }
                if (n < 0) {
                    c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                    inEos = true;
                } else {
                    lastUs = offsetUs + ex.getSampleTime();
                    c.queueInputBuffer(i, 0, n, lastUs, ex.getSampleFlags());
                    ex.advance();
                }
            }
            int o = c.dequeueOutputBuffer(info, TIMEOUT_US);
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                out = c.getOutputFormat();
            } else if (o >= 0) {
                if (info.size > 0) {
                    int inPass = frames % 40;
                    if (frames >= 160 && (inPass == 0 || inPass == 25)) {
                        String color = color(c.getOutputImage(o), out);
                        if (inPass == 0) {
                            first = color;
                        } else {
                            at25 = color;
                        }
                    }
                    frames++;
                }
                outEos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                c.releaseOutputBuffer(o, false);
            }
        }
        Log.d(TAG, "long " + asset + " frames=" + frames + " last pass first=" + first
                + " at25=" + at25 + " eos=" + outEos);
        c.release();
        ex.release();
    }

    /**
     * One decoder, two streams: the first two seconds of the 640x480 fixture, then the
     * 1280x720 one from its codec config on, as a player switching quality does.
     */
    private void adaptive() throws Exception {
        MediaExtractor small = extractor("hw-sd-avc.mp4");
        MediaExtractor large = extractor("hw-hd-avc.mp4");
        MediaFormat f = format(small);
        MediaFormat next = format(large);
        MediaCodec c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
        c.configure(f, null, null, 0);
        c.start();
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        MediaFormat out = c.getOutputFormat();
        StringBuilder sizes = new StringBuilder();
        int sent = 0;
        int config = 0;
        boolean inEos = false;
        boolean outEos = false;
        int frames = 0;
        String last = "?";
        long deadline = SystemClock.uptimeMillis() + 20_000;
        while (!outEos && SystemClock.uptimeMillis() < deadline) {
            if (!inEos) {
                int i = c.dequeueInputBuffer(TIMEOUT_US);
                if (i >= 0) {
                    if (sent < 20) {
                        feed(c, small, i);
                        sent++;
                    } else if (config < 2 && next.containsKey("csd-" + config)) {
                        ByteBuffer csd = next.getByteBuffer("csd-" + config).duplicate();
                        int n = csd.remaining();
                        c.getInputBuffer(i).put(csd);
                        c.queueInputBuffer(i, 0, n, 0, MediaCodec.BUFFER_FLAG_CODEC_CONFIG);
                        config++;
                    } else {
                        config = 2;
                        inEos = !feed(c, large, i);
                    }
                }
            }
            int o = c.dequeueOutputBuffer(info, TIMEOUT_US);
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                out = c.getOutputFormat();
                sizes.append(sizes.length() > 0 ? "," : "")
                        .append(out.getInteger(MediaFormat.KEY_WIDTH)).append('x')
                        .append(out.getInteger(MediaFormat.KEY_HEIGHT));
            } else if (o >= 0) {
                if (info.size > 0) {
                    frames++;
                    last = color(c.getOutputImage(o), out);
                }
                outEos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                c.releaseOutputBuffer(o, false);
            }
        }
        Log.d(TAG, "adaptive sizes=" + sizes + " frames=" + frames + " last=" + last
                + " eos=" + outEos);
        c.release();
        small.release();
        large.release();
    }

    /**
     * Decodes {@code asset} to the SurfaceView and holds a red frame, a blue frame, and after
     * a flush and a seek to the start a red one again, each for the test to read the screen.
     */
    private void surface(String asset) throws Exception {
        MediaExtractor ex = extractor(asset);
        MediaFormat f = format(ex);
        Surface surface = mView.getHolder().getSurface();
        MediaCodec c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
        c.configure(f, surface, null, 0);
        c.start();
        int shown = show(c, ex, 5);
        Log.d(TAG, "surface " + asset + " shown=red frames=" + shown);
        SystemClock.sleep(HOLD_MS);
        shown += show(c, ex, 20);
        Log.d(TAG, "surface " + asset + " shown=blue frames=" + shown);
        SystemClock.sleep(HOLD_MS);
        c.flush();
        ex.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        shown = show(c, ex, 3);
        Log.d(TAG, "surface " + asset + " replay=red frames=" + shown);
        SystemClock.sleep(HOLD_MS);
        Log.d("HwInfo", "surface " + asset + " codec=" + c.getName());
        c.release();
        ex.release();
    }

    /**
     * Decodes {@code asset} to the SurfaceView, then with setOutputSurface to a
     * SurfaceTexture, whose consumer reads pixels (a decoder on the GPU hands over to software
     * at a key frame there), then to the SurfaceView again: frames keep arriving at each.
     */
    private void swap(String asset) throws Exception {
        MediaExtractor ex = extractor(asset);
        MediaFormat f = format(ex);
        MediaCodec c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
        c.configure(f, mView.getHolder().getSurface(), null, 0);
        c.start();
        int view = show(c, ex, 5);
        SurfaceTexture texture = new SurfaceTexture(0);
        AtomicInteger arrived = new AtomicInteger();
        texture.setOnFrameAvailableListener(t -> arrived.incrementAndGet());
        Surface other = new Surface(texture);
        c.setOutputSurface(other);
        int read = show(c, ex, 25);
        SystemClock.sleep(HOLD_MS);
        c.setOutputSurface(mView.getHolder().getSurface());
        int back = show(c, ex, 5);
        Log.d(TAG, "swap " + asset + " view=" + view + " texture=" + read + " arrived="
                + (arrived.get() > 0) + " back=" + back);
        c.release();
        ex.release();
        other.release();
        texture.release();
    }

    /**
     * Adds a TextureView under the SurfaceView and waits for its SurfaceTexture, then long
     * enough for the GPU decoder's device, which a view's first draw starts opening, to be
     * open: a decoder made for the view before that decodes in software.
     */
    private void addTexture() throws Exception {
        CountDownLatch ready = new CountDownLatch(1);
        runOnUiThread(() -> {
            mTexture = new TextureView(this);
            mTexture.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
                @Override
                public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
                    ready.countDown();
                }

                @Override
                public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                    return true;
                }

                @Override
                public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
                }

                @Override
                public void onSurfaceTextureUpdated(SurfaceTexture st) {
                }
            });
            mRoot.addView(mTexture, new LinearLayout.LayoutParams(320, 240));
        });
        if (!ready.await(10, TimeUnit.SECONDS)) {
            throw new IllegalStateException("no SurfaceTexture");
        }
        SystemClock.sleep(2000);
    }

    /** The colour at the centre of the TextureView's frame, from {@code getBitmap}. */
    private String bitmapColor() throws Exception {
        Bitmap[] out = new Bitmap[1];
        CountDownLatch done = new CountDownLatch(1);
        runOnUiThread(() -> {
            out[0] = mTexture.getBitmap(32, 24);
            done.countDown();
        });
        if (!done.await(10, TimeUnit.SECONDS) || out[0] == null) {
            return "none";
        }
        int p = out[0].getPixel(16, 12);
        return name((p >> 16) & 0xff, (p >> 8) & 0xff, p & 0xff);
    }

    /**
     * Decodes {@code asset} to the TextureView and holds a red frame, a green one, a blue one
     * and, after a flush and a seek to the start, a red one again, each for the test to read
     * the screen; {@code getBitmap} gives each one's colour too.
     */
    private void texture(String asset) throws Exception {
        MediaExtractor ex = extractor(asset);
        MediaFormat f = format(ex);
        Surface surface = new Surface(mTexture.getSurfaceTexture());
        MediaCodec c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
        c.configure(f, surface, null, 0);
        c.start();
        int shown = 0;
        String[] colors = {"red", "green", "blue"};
        for (int i = 0; i < colors.length; i++) {
            shown += show(c, ex, i == 0 ? 5 : 10);
            Log.d(TAG, "texture " + asset + " shown=" + colors[i] + " frames=" + shown
                    + " bitmap=" + bitmapColor());
            SystemClock.sleep(HOLD_MS);
        }
        c.flush();
        ex.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        shown = show(c, ex, 3);
        Log.d(TAG, "texture " + asset + " replay=red frames=" + shown + " bitmap="
                + bitmapColor());
        SystemClock.sleep(HOLD_MS);
        Log.d("HwInfo", "texture " + asset + " codec=" + c.getName());
        c.release();
        ex.release();
        surface.release();
    }

    /**
     * Decodes {@code asset} to the TextureView, then with setOutputSurface to the SurfaceView
     * and to the TextureView again, which then holds a blue frame for the test to read.
     */
    private void textureSwap(String asset) throws Exception {
        MediaExtractor ex = extractor(asset);
        MediaFormat f = format(ex);
        Surface surface = new Surface(mTexture.getSurfaceTexture());
        MediaCodec c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
        c.configure(f, surface, null, 0);
        c.start();
        int texture = show(c, ex, 5);
        c.setOutputSurface(mView.getHolder().getSurface());
        int view = show(c, ex, 10);
        c.setOutputSurface(surface);
        int back = show(c, ex, 10);
        Log.d(TAG, "texswap " + asset + " texture=" + texture + " view=" + view + " back=" + back
                + " bitmap=" + bitmapColor());
        SystemClock.sleep(HOLD_MS);
        c.release();
        ex.release();
        surface.release();
    }

    /**
     * Decodes {@code asset} to a SurfaceTexture that the app's own GL samples: an external
     * texture in a pbuffer context, drawn and read back after {@code updateTexImage} for a
     * red frame and a blue one, each within 10 of the pure colour; then
     * {@code releaseTexImage}, after which the next frame still arrives.
     */
    private void gl(String asset) throws Exception {
        final int w = 64;
        final int h = 48;
        EGLDisplay display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] version = new int[2];
        int[] attrs = {EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_NONE};
        EGLConfig[] configs = new EGLConfig[1];
        int[] n = new int[1];
        if (!EGL14.eglInitialize(display, version, 0, version, 1)
                || !EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, n, 0) || n[0] == 0) {
            Log.d(TAG, "gl " + asset + " no EGL config");
            return;
        }
        EGLContext context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
                new int[] {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        EGLSurface pbuffer = EGL14.eglCreatePbufferSurface(display, configs[0],
                new int[] {EGL14.EGL_WIDTH, w, EGL14.EGL_HEIGHT, h, EGL14.EGL_NONE}, 0);
        if (!EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context)) {
            Log.d(TAG, "gl " + asset + " no EGL context");
            return;
        }
        int[] tex = new int[1];
        GLES20.glGenTextures(1, tex, 0);
        GLES20.glBindTexture(GL_TEXTURE_EXTERNAL_OES, tex[0]);
        GLES20.glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER,
                GLES20.GL_NEAREST);
        GLES20.glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER,
                GLES20.GL_NEAREST);
        int program = GLES20.glCreateProgram();
        String[] src = {
            "attribute vec2 p; uniform mat4 m; varying vec2 t;"
                    + "void main() { t = (m * vec4((p + 1.0) * 0.5, 0.0, 1.0)).xy;"
                    + " gl_Position = vec4(p, 0.0, 1.0); }",
            "#extension GL_OES_EGL_image_external : require\n"
                    + "precision mediump float; varying vec2 t; uniform samplerExternalOES s;"
                    + "void main() { gl_FragColor = texture2D(s, t); }"};
        for (int i = 0; i < 2; i++) {
            int sh = GLES20.glCreateShader(i == 0 ? GLES20.GL_VERTEX_SHADER
                    : GLES20.GL_FRAGMENT_SHADER);
            GLES20.glShaderSource(sh, src[i]);
            GLES20.glCompileShader(sh);
            GLES20.glAttachShader(program, sh);
        }
        GLES20.glBindAttribLocation(program, 0, "p");
        GLES20.glLinkProgram(program);
        SurfaceTexture st = new SurfaceTexture(tex[0]);
        AtomicInteger arrived = new AtomicInteger();
        st.setOnFrameAvailableListener(t -> arrived.incrementAndGet(),
                new android.os.Handler(getMainLooper()));
        Surface surface = new Surface(st);
        MediaExtractor ex = extractor(asset);
        MediaFormat f = format(ex);
        MediaCodec c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
        c.configure(f, surface, null, 0);
        c.start();
        ByteBuffer quad = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder());
        quad.asFloatBuffer().put(new float[] {-1, -1, 1, -1, -1, 1, 1, 1});
        ByteBuffer px = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
        String[] seen = new String[2];
        int[][] pure = {{255, 0, 0}, {0, 0, 255}};
        int off = 0;
        boolean stamped = true;
        for (int i = 0; i < 2; i++) {
            show(c, ex, i == 0 ? 5 : 20);
            st.updateTexImage();
            stamped &= st.getTimestamp() > 0;
            float[] m = new float[16];
            st.getTransformMatrix(m);
            GLES20.glViewport(0, 0, w, h);
            GLES20.glUseProgram(program);
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "m"), 1, false, m, 0);
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "s"), 0);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GL_TEXTURE_EXTERNAL_OES, tex[0]);
            GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, quad);
            GLES20.glEnableVertexAttribArray(0);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
            GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, px);
            int at = ((h / 2) * w + w / 2) * 4;
            seen[i] = name(px.get(at) & 0xff, px.get(at + 1) & 0xff, px.get(at + 2) & 0xff);
            for (int ch = 0; ch < 3; ch++) {
                off = Math.max(off, Math.abs((px.get(at + ch) & 0xff) - pure[i][ch]));
            }
        }
        st.releaseTexImage();
        int after = show(c, ex, 3);
        st.updateTexImage();
        Log.d(TAG, "gl " + asset + " first=" + seen[0] + " at25=" + seen[1] + " pure="
                + (off <= 10) + " timestamp=" + stamped + " arrived=" + (arrived.get() > 0) + " afterRelease=" + after
                + " err=" + GLES20.glGetError());
        Log.d("HwInfo", "gl " + asset + " off=" + off + " codec=" + c.getName());
        c.release();
        ex.release();
        surface.release();
        st.release();
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_CONTEXT);
        EGL14.eglDestroySurface(display, pbuffer);
        EGL14.eglDestroyContext(display, context);
    }

    /** Decodes and renders the next {@code count} frames; how many came out. */
    private static int show(MediaCodec c, MediaExtractor ex, int count) {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean inEos = false;
        int frames = 0;
        long deadline = SystemClock.uptimeMillis() + 10_000;
        while (frames < count && SystemClock.uptimeMillis() < deadline) {
            if (!inEos) {
                int i = c.dequeueInputBuffer(TIMEOUT_US);
                if (i >= 0) {
                    inEos = !feed(c, ex, i);
                }
            }
            int o = c.dequeueOutputBuffer(info, TIMEOUT_US);
            if (o >= 0) {
                boolean frame = info.size > 0;
                c.releaseOutputBuffer(o, frame);
                frames += frame ? 1 : 0;
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    break;
                }
            }
        }
        return frames;
    }
}
