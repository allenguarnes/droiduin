package com.example.codec;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.media.AudioFormat;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.os.Bundle;
import android.util.Log;
import android.view.Surface;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * Encoders and MediaMuxer: the encoder list (every listed encoder opens; hardware ones are
 * flagged as such and listed first), a video round trip (ByteBuffer and Image input,
 * request-sync, muxed to MP4 or WebM, read back with MediaExtractor and decoded) on the
 * software encoder and, for AVC, again on the hardware one when one is listed, AAC to MP4 (with
 * a camera app's recording keys: AACObjectMain, max-input-size and pcm-encoding) and
 * Opus to Ogg, an input Surface drawn with GL
 * (with eglPresentationTimeANDROID timestamps) and a persistent one drawn with Canvas, and
 * MediaMuxer with AVC and AAC tracks written from two threads, stop() racing a writer, a
 * timestamp jump FFmpeg can't store and a track left empty. Video uses AVC, or VP8 when the
 * system FFmpeg has no AVC encoder; "skip:" lines name what is missing. Logs {@code D/Codec}
 * lines and encode throughput as {@code D/CodecPerf}.
 */
final class Encoding {
    private static final String TAG = "Codec";
    private static final long TIMEOUT_US = 10_000;
    private static final int W = 320;
    private static final int H = 240;

    private final Context mContext;
    /** The software AVC round trip's and the AAC encode's outputs, for the muxer checks. */
    private Encoded mAvc;
    private Encoded mAac;

    Encoding(Context context) {
        mContext = context;
    }

    /** An encoder's outputs: format, codec-config buffers seen, and frames. */
    private static final class Encoded {
        MediaFormat format;
        int formats;
        int configs;
        final List<byte[]> data = new ArrayList<>();
        final List<MediaCodec.BufferInfo> infos = new ArrayList<>();
        boolean eos;

        int keys() {
            int n = 0;
            for (MediaCodec.BufferInfo i : infos) {
                n += (i.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0 ? 1 : 0;
            }
            return n;
        }
    }

    /** Collects output until none is ready (or until end of stream, waiting up to 5 s). */
    private static void drain(MediaCodec c, Encoded e, boolean untilEos) {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (!e.eos && System.nanoTime() < deadline) {
            int o = c.dequeueOutputBuffer(info, TIMEOUT_US);
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                e.format = c.getOutputFormat();
                e.formats++;
            } else if (o >= 0) {
                if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                    e.configs++;
                }
                if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    ByteBuffer b = c.getOutputBuffer(o);
                    byte[] bytes = new byte[info.size];
                    b.get(bytes);
                    MediaCodec.BufferInfo copy = new MediaCodec.BufferInfo();
                    copy.set(0, info.size, info.presentationTimeUs, info.flags);
                    e.data.add(bytes);
                    e.infos.add(copy);
                }
                e.eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                c.releaseOutputBuffer(o, false);
            } else if (!untilEos) {
                return;
            }
        }
    }

    /** Writes {@code e} as one track; returns the file. */
    private File mux(Encoded e, String name, int format, boolean viaFd) throws Exception {
        File out = new File(mContext.getCacheDir(), name);
        RandomAccessFile raf = null;
        MediaMuxer m;
        if (viaFd) {
            raf = new RandomAccessFile(out, "rw");
            raf.setLength(0);
            m = new MediaMuxer(raf.getFD(), format);
        } else {
            m = new MediaMuxer(out.getPath(), format);
        }
        if (format == MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4) {
            m.setOrientationHint(90);
            m.setLocation(37.422f, -122.0841f);
        }
        int t = m.addTrack(e.format);
        m.start();
        for (int i = 0; i < e.data.size(); i++) {
            m.writeSampleData(t, ByteBuffer.wrap(e.data.get(i)), e.infos.get(i));
        }
        m.stop();
        m.release();
        if (raf != null) {
            raf.close();
        }
        return out;
    }

    /** The video type to encode: AVC, else VP8, else null. */
    private static String videoType() {
        MediaCodecList list = new MediaCodecList(MediaCodecList.REGULAR_CODECS);
        for (String mime : new String[] {MediaFormat.MIMETYPE_VIDEO_AVC,
                MediaFormat.MIMETYPE_VIDEO_VP8}) {
            if (list.findEncoderForFormat(MediaFormat.createVideoFormat(mime, W, H)) != null) {
                return mime;
            }
        }
        return null;
    }

    /** The listed encoder of {@code mime} that is (or isn't) hardware, or null. */
    private static String encoder(String mime, boolean hardware) {
        for (MediaCodecInfo info : new MediaCodecList(MediaCodecList.ALL_CODECS).getCodecInfos()) {
            if (info.isEncoder() && info.getSupportedTypes()[0].equals(mime)
                    && info.isHardwareAccelerated() == hardware) {
                return info.getName();
            }
        }
        return null;
    }

    void run() throws Exception {
        list();
        for (String mime : new String[] {MediaFormat.MIMETYPE_VIDEO_AVC,
                MediaFormat.MIMETYPE_VIDEO_VP8}) {
            String sw = encoder(mime, false);
            if (sw != null) {
                roundTrip(mime, sw, "");
            } else {
                Log.d(TAG, "skip: no " + mime + " encoder");
            }
        }
        String hwAvc = encoder(MediaFormat.MIMETYPE_VIDEO_AVC, true);
        if (hwAvc != null) {
            roundTrip(MediaFormat.MIMETYPE_VIDEO_AVC, hwAvc, "hardware ");
        } else {
            Log.d(TAG, "skip: no hardware " + MediaFormat.MIMETYPE_VIDEO_AVC + " encoder");
        }
        String video = videoType();
        if (video != null) {
            glSurface(video);
            canvasSurface(video);
            recorder(video);
        }
        audio(MediaFormat.MIMETYPE_AUDIO_AAC, 44100, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
                "aac.m4a");
        audio(MediaFormat.MIMETYPE_AUDIO_OPUS, 48000, MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG,
                "opus.ogg");
        if (mAvc != null && mAac != null) {
            muxThreads();
        }
        if (video != null) {
            for (boolean hardware : new boolean[] {true, false}) {
                String name = encoder(video, hardware);
                if (name == null) {
                    continue;
                }
                for (int[] size : new int[][] {{1280, 720}, {1920, 1080}}) {
                    perf(video, name, size[0], size[1]);
                    perfSurface(video, name, size[0], size[1]);
                }
            }
        }
    }

    /** MediaRecorder with a Surface video source, drawn with Canvas. */
    private void recorder(String mime) throws Exception {
        boolean avc = mime.equals(MediaFormat.MIMETYPE_VIDEO_AVC);
        File file = new File(mContext.getCacheDir(), avc ? "rec.mp4" : "rec.webm");
        android.media.MediaRecorder r = new android.media.MediaRecorder(mContext);
        r.setVideoSource(android.media.MediaRecorder.VideoSource.SURFACE);
        r.setOutputFormat(avc ? android.media.MediaRecorder.OutputFormat.MPEG_4
                : android.media.MediaRecorder.OutputFormat.WEBM);
        r.setVideoEncoder(avc ? android.media.MediaRecorder.VideoEncoder.H264
                : android.media.MediaRecorder.VideoEncoder.VP8);
        r.setVideoSize(W, H);
        r.setVideoFrameRate(30);
        r.setVideoEncodingBitRate(1_000_000);
        r.setOutputFile(file);
        r.prepare();
        Surface s = r.getSurface();
        r.start();
        for (int i = 0; i < 10; i++) {
            Canvas c = s.lockCanvas(null);
            c.drawColor(Color.RED);
            s.unlockCanvasAndPost(c);
            Thread.sleep(33);
        }
        r.stop();
        r.release();
        MediaExtractor ex = new MediaExtractor();
        ex.setDataSource(file.getPath());
        MediaFormat f = ex.getTrackFormat(0);
        int tracks = ex.getTrackCount();
        ex.selectTrack(0);
        int samples = 0;
        do {
            samples++;
        } while (ex.advance());
        ex.release();
        Log.d(TAG, "recorder surface tracks=" + tracks + " sameMime="
                + mime.equals(f.getString(MediaFormat.KEY_MIME)) + " samples=" + samples
                + " red=" + decodeFirst(file, 82, 90, 240));
    }

    /**
     * Throughput of a {@code w} x {@code h} input Surface of encoder {@code codec}, drawn with GL
     * (read back and converted per frame).
     */
    private void perfSurface(String mime, String codec, int w, int h) throws Exception {
        MediaFormat fmt = MediaFormat.createVideoFormat(mime, w, h);
        fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, 4_000_000);
        fmt.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
        fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        MediaCodec enc = MediaCodec.createByCodecName(codec);
        enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        Surface input = enc.createInputSurface();
        enc.start();
        EGLDisplay dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] version = new int[2];
        EGL14.eglInitialize(dpy, version, 0, version, 1);
        int[] attribs = {EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_NONE};
        EGLConfig[] configs = new EGLConfig[1];
        EGL14.eglChooseConfig(dpy, attribs, 0, configs, 0, 1, new int[1], 0);
        EGLContext ctx = EGL14.eglCreateContext(dpy, configs[0], EGL14.EGL_NO_CONTEXT,
                new int[] {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        EGLSurface surface = EGL14.eglCreateWindowSurface(dpy, configs[0], input,
                new int[] {EGL14.EGL_NONE}, 0);
        EGL14.eglMakeCurrent(dpy, surface, surface, ctx);
        EGL14.eglSwapInterval(dpy, 0);
        Encoded e = new Encoded();
        int n = 60;
        long start = System.nanoTime();
        for (int i = 0; i < n; i++) {
            GLES20.glClearColor(i / (float) n, 0.5f, 1f - i / (float) n, 1f);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
            EGLExt.eglPresentationTimeANDROID(dpy, surface, i * 1_000_000_000L / 30);
            EGL14.eglSwapBuffers(dpy, surface);
            drain(enc, e, false);
        }
        enc.signalEndOfInputStream();
        drain(enc, e, true);
        long ns = System.nanoTime() - start;
        EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_CONTEXT);
        EGL14.eglDestroySurface(dpy, surface);
        EGL14.eglDestroyContext(dpy, ctx);
        String name = enc.getName();
        enc.release();
        input.release();
        Log.d("CodecPerf", "encode surface " + w + "x" + h + " " + name + " frames="
                + e.infos.size() + " fps=" + (n * 1_000_000_000L / ns));
    }

    /** Every listed encoder configures and starts; capabilities answer. */
    private void list() {
        MediaCodecInfo[] infos = new MediaCodecList(MediaCodecList.ALL_CODECS).getCodecInfos();
        // Hardware codecs (encoders, then the decoders HardwareActivity checks) are flagged
        // and come before every software one; hardware encoders claim no tiny frames.
        boolean hw = true;
        boolean softwareSeen = false;
        for (MediaCodecInfo info : infos) {
            boolean named = info.getName().matches("c2\\.droiduin\\.\\w+\\."
                    + "((nvenc|vulkan|vaapi|qsv)\\.encoder|(vaapi|nvdec)\\.decoder)");
            hw &= named == info.isHardwareAccelerated() && named == info.isVendor()
                    && named != info.isSoftwareOnly() && !(named && softwareSeen);
            softwareSeen |= !named;
            String mime = info.getSupportedTypes()[0];
            if (named && info.isEncoder() && mime.startsWith("video/")) {
                MediaCodecInfo.VideoCapabilities v =
                        info.getCapabilitiesForType(mime).getVideoCapabilities();
                hw &= v.getSupportedWidths().getLower() >= 160 && !v.isSizeSupported(64, 64)
                        && v.isSizeSupported(1920, 1080);
            }
        }
        int encoders = 0;
        List<String> failed = new ArrayList<>();
        StringBuilder names = new StringBuilder();
        boolean caps = true;
        for (MediaCodecInfo info : infos) {
            if (!info.isEncoder()) {
                continue;
            }
            encoders++;
            String mime = info.getSupportedTypes()[0];
            names.append(' ').append(info.getName());
            MediaCodecInfo.CodecCapabilities c = info.getCapabilitiesForType(mime);
            MediaFormat f;
            if (mime.startsWith("video/")) {
                f = MediaFormat.createVideoFormat(mime, W, H);
                f.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                        MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
                f.setInteger(MediaFormat.KEY_BIT_RATE, 500_000);
                f.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
                f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
                caps &= c.getEncoderCapabilities().isBitrateModeSupported(
                        MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR);
            } else {
                int rate = c.getAudioCapabilities().getSupportedSampleRates()[0];
                f = MediaFormat.createAudioFormat(mime, rate, 1);
                f.setInteger(MediaFormat.KEY_BIT_RATE, mime.equals("audio/3gpp") ? 12200 : 64000);
                caps &= c.getEncoderCapabilities().isBitrateModeSupported(
                        MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR);
            }
            caps &= c.isFormatSupported(f) && c.getEncoderCapabilities().getComplexityRange() != null;
            try {
                MediaCodec codec = MediaCodec.createByCodecName(info.getName());
                codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                codec.start();
                codec.release();
            } catch (Exception e) {
                failed.add(info.getName() + ": " + e);
            }
        }
        String unknown;
        try {
            MediaCodec.createEncoderByType("video/x-unknown");
            unknown = "created";
        } catch (IllegalArgumentException e) {
            unknown = "IAE";
        } catch (java.io.IOException e) {
            unknown = "IOException";
        }
        Log.d("CodecPerf", "encoders:" + names);
        if (!failed.isEmpty()) {
            Log.d(TAG, "encoders failing: " + failed);
        }
        Log.d(TAG, "encoders listed>0=" + (encoders > 0) + " allOpen=" + failed.isEmpty()
                + " caps=" + caps + " hardware=" + hw + " unknown=" + unknown);
    }

    /** Fills an I420 or NV12 Image (any strides) with one YUV colour. */
    private static void fill(Image img, int y, int u, int v) {
        Image.Plane[] p = img.getPlanes();
        int[] value = {y, u, v};
        for (int i = 0; i < 3; i++) {
            int w = i == 0 ? img.getWidth() : (img.getWidth() + 1) / 2;
            int h = i == 0 ? img.getHeight() : (img.getHeight() + 1) / 2;
            ByteBuffer b = p[i].getBuffer();
            for (int r = 0; r < h; r++) {
                for (int c = 0; c < w; c++) {
                    b.put(r * p[i].getRowStride() + c * p[i].getPixelStride(), (byte) value[i]);
                }
            }
        }
    }

    /** "yuv=ok" if the first decoded frame's center is near (y, u, v), else the values. */
    private String decodeFirst(File file, int y, int u, int v) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        ex.setDataSource(file.getPath());
        MediaFormat f = ex.getTrackFormat(0);
        ex.selectTrack(0);
        MediaCodec d = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
        d.configure(f, null, null, 0);
        d.start();
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        String result = "none";
        boolean inEos = false;
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (System.nanoTime() < deadline) {
            if (!inEos) {
                int i = d.dequeueInputBuffer(TIMEOUT_US);
                if (i >= 0) {
                    int n = ex.readSampleData(d.getInputBuffer(i), 0);
                    if (n < 0) {
                        d.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        inEos = true;
                    } else {
                        d.queueInputBuffer(i, 0, n, ex.getSampleTime(), 0);
                        ex.advance();
                    }
                }
            }
            int o = d.dequeueOutputBuffer(info, TIMEOUT_US);
            if (o >= 0) {
                if (info.size > 0) {
                    Image img = d.getOutputImage(o);
                    Image.Plane[] p = img.getPlanes();
                    int[] want = {y, u, v};
                    int[] got = new int[3];
                    boolean ok = true;
                    for (int i = 0; i < 3; i++) {
                        int div = i == 0 ? 1 : 2;
                        int at = img.getHeight() / div / 2 * p[i].getRowStride()
                                + img.getWidth() / div / 2 * p[i].getPixelStride();
                        got[i] = p[i].getBuffer().get(at) & 0xff;
                        ok &= Math.abs(got[i] - want[i]) <= 6;
                    }
                    result = ok ? "ok" : got[0] + "," + got[1] + "," + got[2];
                    d.releaseOutputBuffer(o, false);
                    break;
                }
                d.releaseOutputBuffer(o, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    break;
                }
            }
        }
        d.release();
        ex.release();
        return result;
    }

    /** Track count, type, size, duration and sync samples of a written file. */
    private static String probe(File file, String mime) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        ex.setDataSource(file.getPath());
        int tracks = ex.getTrackCount();
        MediaFormat f = ex.getTrackFormat(0);
        long duration = f.getLong(MediaFormat.KEY_DURATION);
        ex.selectTrack(0);
        int samples = 0;
        int syncs = 0;
        do {
            samples++;
            syncs += (ex.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0 ? 1 : 0;
        } while (ex.advance());
        ex.release();
        String size = f.containsKey(MediaFormat.KEY_WIDTH)
                ? " size=" + f.getInteger(MediaFormat.KEY_WIDTH) + "x"
                        + f.getInteger(MediaFormat.KEY_HEIGHT) : "";
        return "tracks=" + tracks + " sameMime=" + mime.equals(f.getString(MediaFormat.KEY_MIME))
                + size + " duration~1s=" + (Math.abs(duration - 1_000_000) < 100_000)
                + " samples=" + samples + " syncs=" + syncs;
    }

    /**
     * ByteBuffer and Image input (AVC: I420 through the flexible format; VP8: NV12 through
     * the semi-planar one), request-sync, muxed (MP4 through a descriptor, WebM), extracted
     * and decoded.
     */
    private void roundTrip(String mime, String codec, String label) throws Exception {
        boolean avc = mime.equals(MediaFormat.MIMETYPE_VIDEO_AVC);
        MediaFormat fmt = MediaFormat.createVideoFormat(mime, W, H);
        fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, avc
                ? MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
                : MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar);
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, 1_000_000);
        fmt.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
        fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 10);
        MediaCodec enc = MediaCodec.createByCodecName(codec);
        enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        enc.start();
        Encoded e = new Encoded();
        int frameSize = W * H * 3 / 2;
        for (int i = 0; i < 30; i++) {
            int idx;
            while ((idx = enc.dequeueInputBuffer(TIMEOUT_US)) < 0) {
                drain(enc, e, false);
            }
            if (i < 15) {
                // Solid red (BT.601 limited range), I420 or NV12.
                ByteBuffer b = enc.getInputBuffer(idx);
                for (int k = 0; k < W * H; k++) {
                    b.put((byte) 82);
                }
                for (int k = 0; k < W * H / 4; k++) {
                    b.put((byte) 90);
                    if (!avc) {
                        b.put((byte) 240);
                    }
                }
                for (int k = 0; avc && k < W * H / 4; k++) {
                    b.put((byte) 240);
                }
            } else {
                fill(enc.getInputImage(idx), 82, 90, 240);
            }
            if (i == 20) {
                Bundle sync = new Bundle();
                sync.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
                enc.setParameters(sync);
            }
            enc.queueInputBuffer(idx, 0, frameSize, i * 1_000_000L / 30,
                    i == 29 ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
            drain(enc, e, false);
        }
        drain(enc, e, true);
        enc.release();
        if (avc && label.isEmpty()) {
            mAvc = e;
        }
        boolean csd = !avc || (e.format.containsKey("csd-0") && e.format.containsKey("csd-1")
                && e.format.getByteBuffer("csd-0").get(4) == 0x67);
        File file = mux(e, (label.isEmpty() ? "rt" : "rt-hw") + (avc ? ".mp4" : ".webm"),
                avc ? MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
                : MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM, true);
        String location = "none";
        if (avc) {
            MediaMetadataRetriever r = new MediaMetadataRetriever();
            r.setDataSource(file.getPath());
            location = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION);
            r.release();
        }
        Log.d(TAG, "roundtrip " + label + mime + " " + probe(file, mime) + " formats=" + e.formats + " csd=" + csd
                + " config=" + (e.configs == (avc ? 1 : 0)) + " frames=" + e.infos.size()
                + " key0=" + ((e.infos.get(0).flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0)
                + " keys=" + e.keys() + " eos=" + e.eos + " red=" + decodeFirst(file, 82, 90, 240)
                + " location=" + location);
    }

    /** An input Surface drawn with GL ES 2, stamped with eglPresentationTimeANDROID. */
    private void glSurface(String mime) throws Exception {
        MediaFormat fmt = MediaFormat.createVideoFormat(mime, W, H);
        fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, 1_000_000);
        fmt.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
        fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        MediaCodec enc = MediaCodec.createEncoderByType(mime);
        enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        Surface input = enc.createInputSurface();
        enc.start();

        EGLDisplay dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] version = new int[2];
        EGL14.eglInitialize(dpy, version, 0, version, 1);
        int[] attribs = {EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGLExt.EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE};
        EGLConfig[] configs = new EGLConfig[1];
        int[] num = new int[1];
        EGL14.eglChooseConfig(dpy, attribs, 0, configs, 0, 1, num, 0);
        EGLContext ctx = EGL14.eglCreateContext(dpy, configs[0], EGL14.EGL_NO_CONTEXT,
                new int[] {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        EGLSurface surface = EGL14.eglCreateWindowSurface(dpy, configs[0], input,
                new int[] {EGL14.EGL_NONE}, 0);
        EGL14.eglMakeCurrent(dpy, surface, surface, ctx);
        Encoded e = new Encoded();
        for (int i = 0; i < 15; i++) {
            GLES20.glClearColor(0f, 0f, 1f, 1f);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
            EGLExt.eglPresentationTimeANDROID(dpy, surface, i * 1_000_000_000L / 15);
            EGL14.eglSwapBuffers(dpy, surface);
            drain(enc, e, false);
        }
        enc.signalEndOfInputStream();
        drain(enc, e, true);
        EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_CONTEXT);
        EGL14.eglDestroySurface(dpy, surface);
        EGL14.eglDestroyContext(dpy, ctx);
        enc.release();
        input.release();
        boolean avc = mime.equals(MediaFormat.MIMETYPE_VIDEO_AVC);
        File file = mux(e, avc ? "gl.mp4" : "gl.webm", avc ? MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
                : MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM, false);
        Log.d(TAG, "glsurface frames=" + e.infos.size() + " pts1=" + (e.infos.size() > 1
                ? e.infos.get(1).presentationTimeUs : -1) + " eos=" + e.eos + " "
                + probe(file, mime) + " blue=" + decodeFirst(file, 41, 240, 110));
    }

    /** A persistent input Surface drawn with Canvas. */
    private void canvasSurface(String mime) throws Exception {
        Surface persistent = MediaCodec.createPersistentInputSurface();
        MediaFormat fmt = MediaFormat.createVideoFormat(mime, W, H);
        fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, 1_000_000);
        fmt.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
        fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        MediaCodec enc = MediaCodec.createEncoderByType(mime);
        enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        enc.setInputSurface(persistent);
        enc.start();
        Encoded e = new Encoded();
        for (int i = 0; i < 5; i++) {
            Canvas c = persistent.lockCanvas(null);
            c.drawColor(Color.GREEN);
            persistent.unlockCanvasAndPost(c);
            drain(enc, e, false);
        }
        enc.signalEndOfInputStream();
        drain(enc, e, true);
        enc.release();
        String notPersistent;
        try {
            MediaCodec other = MediaCodec.createEncoderByType(mime);
            other.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            other.setInputSurface(new Surface(new android.graphics.SurfaceTexture(false)));
            notPersistent = "accepted";
            other.release();
        } catch (IllegalArgumentException ex) {
            notPersistent = "IAE";
        }
        persistent.release();
        Log.d(TAG, "canvassurface frames=" + e.infos.size() + " eos=" + e.eos + " key0="
                + (!e.infos.isEmpty() && (e.infos.get(0).flags
                        & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0) + " plainSurface=" + notPersistent);
    }

    /** 1 s of a 440 Hz sine (amplitude 0.5) encoded, muxed, extracted and decoded. */
    private void audio(String mime, int rate, int format, String name) throws Exception {
        MediaCodec enc;
        try {
            enc = MediaCodec.createEncoderByType(mime);
        } catch (IllegalArgumentException ex) {
            Log.d(TAG, "skip: no " + mime + " encoder");
            return;
        }
        MediaFormat fmt = MediaFormat.createAudioFormat(mime, rate, 1);
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, 96_000);
        if (mime.equals(MediaFormat.MIMETYPE_AUDIO_AAC)) {
            // Instagram's Reels recording: AAC Main, which Android's encoder takes (and
            // encodes as LC), a 4 KiB max-input-size and 16-bit PCM.
            fmt.setInteger(MediaFormat.KEY_AAC_PROFILE,
                    MediaCodecInfo.CodecProfileLevel.AACObjectMain);
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, 64_000);
            fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 4096);
            fmt.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT);
        }
        enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        enc.start();
        Encoded e = new Encoded();
        int frames = 0;
        while (frames < rate) {
            int idx;
            while ((idx = enc.dequeueInputBuffer(TIMEOUT_US)) < 0) {
                drain(enc, e, false);
            }
            ByteBuffer b = enc.getInputBuffer(idx).order(ByteOrder.LITTLE_ENDIAN);
            int n = Math.min(2048, rate - frames);
            for (int i = 0; i < n; i++) {
                double t = (frames + i) / (double) rate;
                b.putShort((short) Math.round(0.5 * Math.sin(2 * Math.PI * 440 * t) * 32767));
            }
            boolean last = frames + n >= rate;
            enc.queueInputBuffer(idx, 0, n * 2, frames * 1_000_000L / rate,
                    last ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
            frames += n;
            drain(enc, e, false);
        }
        drain(enc, e, true);
        enc.release();
        if (mime.equals(MediaFormat.MIMETYPE_AUDIO_AAC)) {
            mAac = e;
        }
        File file = mux(e, name, format, false);
        String csd = e.format.containsKey("csd-0")
                ? e.format.getByteBuffer("csd-0").remaining() + "B" : "none";
        // Decode it back: frames and RMS of the sine.
        MediaExtractor ex = new MediaExtractor();
        ex.setDataSource(file.getPath());
        MediaFormat f = ex.getTrackFormat(0);
        ex.selectTrack(0);
        MediaCodec d = MediaCodec.createDecoderByType(mime);
        d.configure(f, null, null, 0);
        d.start();
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long samples = 0;
        double sum = 0;
        boolean inEos = false;
        boolean outEos = false;
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (!outEos && System.nanoTime() < deadline) {
            if (!inEos) {
                int i = d.dequeueInputBuffer(TIMEOUT_US);
                if (i >= 0) {
                    int n = ex.readSampleData(d.getInputBuffer(i), 0);
                    if (n < 0) {
                        d.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        inEos = true;
                    } else {
                        d.queueInputBuffer(i, 0, n, ex.getSampleTime(), 0);
                        ex.advance();
                    }
                }
            }
            int o = d.dequeueOutputBuffer(info, TIMEOUT_US);
            if (o >= 0) {
                ByteBuffer b = d.getOutputBuffer(o).order(ByteOrder.LITTLE_ENDIAN);
                int ch = d.getOutputFormat().getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                for (int i = 0; i < info.size / 2 / ch; i++) {
                    double s = b.getShort(info.offset + 2 * i * ch) / 32768.0;
                    sum += s * s;
                }
                samples += info.size / 2 / ch;
                outEos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                d.releaseOutputBuffer(o, false);
            }
        }
        d.release();
        ex.release();
        double rms = Math.sqrt(sum / Math.max(1, samples));
        boolean sine = Math.abs(rms - 0.3536) < 0.03 && Math.abs(samples - rate) < 2400;
        Log.d(TAG, "audio " + name + " " + probe(file, mime).replaceAll(" samples=\\d+ syncs=\\d+", "")
                + " csd0=" + csd + " pts0=" + e.infos.get(0).presentationTimeUs + " sine=" + sine
                + (sine ? "" : " (samples=" + samples + " rms=" + rms + ")"));
    }

    /**
     * MediaMuxer used as camera apps do (Instagram's Reels): video and audio samples written
     * from their own threads, stop() while a writer still runs (it then gets
     * IllegalStateException), a sample 7 hours after the last (more than an MP4 sample
     * duration holds: refused, where FFmpeg would abort the process) and a track that never
     * gets a sample. Each file is read back: samples per track.
     */
    private void muxThreads() throws Exception {
        // Both tracks from one thread, then each from its own thread, ten times over: the
        // same samples each time.
        File one = new File(mContext.getCacheDir(), "sequential.mp4");
        MediaMuxer seq = new MediaMuxer(one.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        int sv = seq.addTrack(mAvc.format);
        int sa = seq.addTrack(mAac.format);
        seq.start();
        for (int i = 0; i < mAvc.data.size(); i++) {
            seq.writeSampleData(sv, ByteBuffer.wrap(mAvc.data.get(i)), mAvc.infos.get(i));
        }
        for (int i = 0; i < mAac.data.size(); i++) {
            seq.writeSampleData(sa, ByteBuffer.wrap(mAac.data.get(i)), mAac.infos.get(i));
        }
        seq.stop();
        seq.release();
        String whole = samples(one);
        String both = null;
        for (int round = 0; round < 10; round++) {
            File file = new File(mContext.getCacheDir(), "threads.mp4");
            MediaMuxer m = new MediaMuxer(file.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int v = m.addTrack(mAvc.format);
            int a = m.addTrack(mAac.format);
            m.start();
            Thread tv = writer(m, v, mAvc, 0);
            Thread ta = writer(m, a, mAac, 0);
            tv.join();
            ta.join();
            m.stop();
            m.release();
            String got = samples(file);
            if (both != null && !both.equals(got)) {
                both = "differs:" + both + "/" + got;
                break;
            }
            both = got;
        }
        // stop() while the audio writer loops: it ends on IllegalStateException.
        File racing = new File(mContext.getCacheDir(), "racing.mp4");
        MediaMuxer m = new MediaMuxer(racing.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        int v = m.addTrack(mAvc.format);
        int a = m.addTrack(mAac.format);
        m.start();
        for (int i = 0; i < mAvc.data.size(); i++) {
            m.writeSampleData(v, ByteBuffer.wrap(mAvc.data.get(i)), mAvc.infos.get(i));
        }
        Thread ta = writer(m, a, mAac, 1000);
        Thread.sleep(20);
        m.stop();
        ta.join();
        m.release();
        String raced = samples(racing).startsWith("video=" + mAvc.data.size() + " audio=") ? "ok"
                : samples(racing);
        // A 7 hour jump on the video track, then a track that never gets a sample.
        File empty = new File(mContext.getCacheDir(), "empty.mp4");
        m = new MediaMuxer(empty.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        v = m.addTrack(mAvc.format);
        m.addTrack(mAac.format);
        m.start();
        for (int i = 0; i < mAvc.data.size(); i++) {
            m.writeSampleData(v, ByteBuffer.wrap(mAvc.data.get(i)), mAvc.infos.get(i));
        }
        MediaCodec.BufferInfo late = new MediaCodec.BufferInfo();
        MediaCodec.BufferInfo last = mAvc.infos.get(mAvc.infos.size() - 1);
        late.set(0, mAvc.data.get(0).length, last.presentationTimeUs + 7 * 3600_000_000L,
                last.flags);
        String jump = "written";
        try {
            m.writeSampleData(v, ByteBuffer.wrap(mAvc.data.get(0)), late);
        } catch (IllegalStateException ex) {
            jump = "IllegalStateException";
        }
        m.stop();
        m.release();
        String emptied = samples(empty);
        Log.d(TAG, "muxer threads whole=" + (whole.equals(both) ? "true" : whole + "/" + both)
                + " videoAll=" + whole.startsWith("video=" + mAvc.data.size() + " ") + " raced="
                + raced + " jump=" + jump + " emptyTrack="
                + (emptied.equals("video=" + mAvc.data.size() + " audio=0") ? "true" : emptied));
    }

    /**
     * A thread writing {@code e}'s samples to track {@code t}, {@code rounds} times (later ones
     * shifted by its length; 0 writes once), until the muxer refuses one.
     */
    private static Thread writer(MediaMuxer m, int t, Encoded e, int rounds) {
        Thread th = new Thread(() -> {
            long span = e.infos.get(e.infos.size() - 1).presentationTimeUs + 30_000;
            try {
                for (int r = 0; r <= rounds; r++) {
                    for (int i = 0; i < e.data.size(); i++) {
                        MediaCodec.BufferInfo b = e.infos.get(i);
                        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                        info.set(b.offset, b.size, b.presentationTimeUs + r * span, b.flags);
                        m.writeSampleData(t, ByteBuffer.wrap(e.data.get(i)), info);
                    }
                }
            } catch (IllegalStateException stopped) {
                // stop() came first.
            }
        });
        th.start();
        return th;
    }

    /** Samples per track of an MP4, as "video=N audio=N" (by MIME type). */
    private static String samples(File file) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        ex.setDataSource(file.getPath());
        int video = 0;
        int audio = 0;
        for (int i = 0; i < ex.getTrackCount(); i++) {
            ex.selectTrack(i);
            ex.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC);
            int n = 0;
            while (ex.getSampleTrackIndex() == i) {
                n++;
                ex.advance();
            }
            ex.unselectTrack(i);
            if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME).startsWith("video/")) {
                video += n;
            } else {
                audio += n;
            }
        }
        ex.release();
        return "video=" + video + " audio=" + audio;
    }

    /** Encode throughput of {@code w} x {@code h} ByteBuffer input on encoder {@code codec}. */
    private void perf(String mime, String codec, int w, int h) throws Exception {
        MediaFormat fmt = MediaFormat.createVideoFormat(mime, w, h);
        fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, 4_000_000);
        fmt.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
        fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        MediaCodec enc = MediaCodec.createByCodecName(codec);
        enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        enc.start();
        // A moving gradient, so frames differ.
        byte[][] frames = new byte[8][w * h * 3 / 2];
        for (int f = 0; f < frames.length; f++) {
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    frames[f][y * w + x] = (byte) (x + y + f * 8);
                }
            }
            java.util.Arrays.fill(frames[f], w * h, frames[f].length, (byte) 128);
        }
        Encoded e = new Encoded();
        int n = 120;
        long start = System.nanoTime();
        for (int i = 0; i < n; i++) {
            int idx;
            while ((idx = enc.dequeueInputBuffer(TIMEOUT_US)) < 0) {
                drain(enc, e, false);
            }
            enc.getInputBuffer(idx).put(frames[i % frames.length]);
            enc.queueInputBuffer(idx, 0, w * h * 3 / 2, i * 1_000_000L / 30,
                    i == n - 1 ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
            drain(enc, e, false);
        }
        drain(enc, e, true);
        long ns = System.nanoTime() - start;
        String name = enc.getName();
        enc.release();
        Log.d("CodecPerf", "encode buffer " + w + "x" + h + " " + name + " frames="
                + e.infos.size() + " fps=" + (n * 1_000_000_000L / ns));
    }
}
