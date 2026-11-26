package com.example.codec;

import android.app.Activity;
import android.content.res.AssetFileDescriptor;
import android.graphics.SurfaceTexture;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;

import java.io.BufferedReader;
import java.io.FileReader;
import java.nio.ByteBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Plays a portrait video (surf-avc-1080x1920.mp4, 2 s at 30 fps, looped by a flush and a seek
 * as players loop) in real time through MediaCodec into a TextureView (the default) or, with
 * {@code -Dplayback.view=surface}, a SurfaceView, as ExoPlayer plays a feed video, for
 * {@code -Dplayback.seconds} (default 20). Each second it logs the native memory of the process
 * ({@code [heap]} resident, RSS), the frames released to the surface, the frames that reached
 * the view, frames dropped for lateness, and the mean time from releasing a frame to the view
 * having it ({@code D/Playback}); then a summary line and {@code D/Playback: done}.
 */
public class PlaybackActivity extends Activity {
    private static final String TAG = "Playback";
    private static final String ASSET = "surf-avc-1080x1920.mp4";
    private static final long TIMEOUT_US = 10_000;

    private final AtomicInteger mShown = new AtomicInteger();
    /** Release time (ns) of the newest frame not yet shown, 0 if none. */
    private final AtomicLong mReleased = new AtomicLong();
    private final AtomicLong mLatencyNs = new AtomicLong();
    private final AtomicInteger mLatencies = new AtomicInteger();
    private final CountDownLatch mSurfaceReady = new CountDownLatch(1);
    private volatile Surface mSurface;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        boolean surfaceView = "surface".equals(System.getProperty("playback.view"));
        View view;
        if (surfaceView) {
            SurfaceView sv = new SurfaceView(this);
            sv.getHolder().addCallback(new SurfaceHolder.Callback() {
                @Override
                public void surfaceCreated(SurfaceHolder holder) {
                    mSurface = holder.getSurface();
                    mSurfaceReady.countDown();
                }

                @Override
                public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) {
                }

                @Override
                public void surfaceDestroyed(SurfaceHolder holder) {
                }
            });
            view = sv;
        } else {
            TextureView tv = new TextureView(this);
            tv.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
                @Override
                public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
                    mSurface = new Surface(st);
                    mSurfaceReady.countDown();
                }

                @Override
                public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
                }

                @Override
                public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                    return true;
                }

                @Override
                public void onSurfaceTextureUpdated(SurfaceTexture st) {
                    shown();
                }
            });
            view = tv;
        }
        setContentView(view);
        int seconds = Integer.getInteger("playback.seconds", 20);
        new Thread(() -> {
            try {
                play(seconds, surfaceView);
            } catch (Throwable t) {
                Log.e(TAG, "failed", t);
            }
            Log.d(TAG, "done");
            runOnUiThread(this::finish);
        }, "PlaybackTest").start();
    }

    private void shown() {
        mShown.incrementAndGet();
        long released = mReleased.getAndSet(0);
        if (released != 0) {
            mLatencyNs.addAndGet(System.nanoTime() - released);
            mLatencies.incrementAndGet();
        }
    }

    private void play(int seconds, boolean surfaceView) throws Exception {
        if (!mSurfaceReady.await(10, TimeUnit.SECONDS)) {
            throw new IllegalStateException("no surface");
        }
        MediaExtractor ex = new MediaExtractor();
        try (AssetFileDescriptor afd = getAssets().openFd(ASSET)) {
            ex.setDataSource(afd);
        }
        int track = -1;
        for (int i = 0; i < ex.getTrackCount() && track < 0; i++) {
            if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME).startsWith("video/")) {
                track = i;
            }
        }
        MediaFormat f = ex.getTrackFormat(track);
        ex.selectTrack(track);
        MediaCodec c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
        c.configure(f, mSurface, null, 0);
        c.start();
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long start = SystemClock.uptimeMillis();
        long end = start + seconds * 1000L;
        long nextLog = start + 1000;
        long loopOffsetUs = 0;
        long lastPtsUs = 0;
        boolean inEos = false;
        int released = 0;
        int dropped = 0;
        long maxHeap = 0;
        long maxRss = 0;
        long sumHeap = 0;
        long sumRss = 0;
        long sumLatencyNs = 0;
        int latencies = 0;
        int samples = 0;
        long cpu0 = cpuTicks();
        while (SystemClock.uptimeMillis() < end) {
            if (!inEos) {
                int i = c.dequeueInputBuffer(TIMEOUT_US);
                if (i >= 0) {
                    ByteBuffer b = c.getInputBuffer(i);
                    int n = ex.readSampleData(b, 0);
                    if (n < 0) {
                        c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        inEos = true;
                    } else {
                        c.queueInputBuffer(i, 0, n, ex.getSampleTime(), 0);
                        ex.advance();
                    }
                }
            }
            int o = c.dequeueOutputBuffer(info, TIMEOUT_US);
            if (o >= 0) {
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    c.releaseOutputBuffer(o, false);
                    // Loop: as a player does, flush and start over from the first sample.
                    c.flush();
                    ex.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                    loopOffsetUs += lastPtsUs + 33_333;
                    inEos = false;
                    continue;
                }
                lastPtsUs = info.presentationTimeUs;
                long due = start + (loopOffsetUs + info.presentationTimeUs) / 1000;
                long now = SystemClock.uptimeMillis();
                if (now > due + 30) {
                    dropped++;
                    c.releaseOutputBuffer(o, false);
                } else {
                    if (due > now) {
                        SystemClock.sleep(due - now);
                    }
                    if (surfaceView) {
                        mShown.incrementAndGet();
                    }
                    mReleased.compareAndSet(0, System.nanoTime());
                    c.releaseOutputBuffer(o, true);
                    released++;
                }
            }
            long now = SystemClock.uptimeMillis();
            if (now >= nextLog) {
                nextLog += 1000;
                long heap = smapsHeapKb();
                long rss = statusKb("VmRSS:");
                maxHeap = Math.max(maxHeap, heap);
                maxRss = Math.max(maxRss, rss);
                sumHeap += heap;
                sumRss += rss;
                samples++;
                int n = mLatencies.getAndSet(0);
                long lat = mLatencyNs.getAndSet(0);
                sumLatencyNs += lat;
                latencies += n;
                Log.d(TAG, "t=" + (now - start) / 1000 + "s heapKb=" + heap + " rssKb=" + rss
                        + " released=" + released + " shown=" + mShown.get() + " dropped="
                        + dropped + " latencyUs=" + (n == 0 ? -1 : lat / n / 1000));
            }
        }
        c.stop();
        c.release();
        ex.release();
        Log.d(TAG, "summary view=" + (surfaceView ? "surface" : "texture") + " seconds="
                + seconds + " released=" + released + " shown=" + mShown.get() + " dropped="
                + dropped + " heapMaxKb=" + maxHeap + " heapMeanKb="
                + sumHeap / Math.max(1, samples) + " rssMaxKb=" + maxRss + " rssMeanKb="
                + sumRss / Math.max(1, samples) + " cpuPct="
                + (cpuTicks() - cpu0) / Math.max(1, seconds) + " latencyMeanUs="
                + sumLatencyNs / Math.max(1, latencies) / 1000);
    }

    /** Resident kB of the {@code [heap]} mapping (glibc's main arena). */
    private static long smapsHeapKb() {
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/self/smaps"))) {
            boolean inHeap = false;
            for (String line; (line = r.readLine()) != null; ) {
                if (line.endsWith("[heap]")) {
                    inHeap = true;
                } else if (inHeap && line.startsWith("Rss:")) {
                    return Long.parseLong(line.replaceAll("[^0-9]", ""));
                }
            }
        } catch (Exception e) {
            return -1;
        }
        return 0;
    }

    /** User and system CPU time of the process, in clock ticks (1/100 s). */
    private static long cpuTicks() {
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/self/stat"))) {
            String line = r.readLine();
            String[] f = line.substring(line.lastIndexOf(')') + 2).split(" ");
            return Long.parseLong(f[11]) + Long.parseLong(f[12]);
        } catch (Exception e) {
            return -1;
        }
    }

    private static long statusKb(String key) {
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/self/status"))) {
            for (String line; (line = r.readLine()) != null; ) {
                if (line.startsWith(key)) {
                    return Long.parseLong(line.replaceAll("[^0-9]", ""));
                }
            }
        } catch (Exception e) {
            return -1;
        }
        return -1;
    }
}
