package com.example.codec;

import android.app.Activity;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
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
 * the view, frames dropped for lateness, the mean time from releasing a frame to the view
 * having it and the CPU time of that second ({@code D/Playback}); then a summary line and {@code D/Playback: done}. The
 * summary also counts the passes through the video that ended and whether each gave as many
 * frames as it was given samples ({@code passes= complete=}).
 *
 * <p>{@code -Dplayback.asset=NAME} plays another of the assets.
 *
 * <p>With {@code -Dplayback.lead=MS}, the decoder is made that long after the view's surface
 * came, as a player's is once it has opened its media (a GPU decoder for a view is only
 * used once its device is open, which starts when the view first draws).
 *
 * <p>With {@code -Dplayback.preloads=N}, N more decoders stay alive beside it as a feed's
 * preloaded players do: every {@code -Dplayback.swipe} ms (default 1000) the oldest is released
 * and a new one decodes the first half second of the next of the {@code surf-*} assets. The
 * summary then counts the decoders made ({@code preloaded=}).
 *
 * <p>With {@code -Dplayback.churn=N}, N more threads allocate and free native memory as a
 * feed app's image code does ({@link #churn}); the summary counts their bitmaps
 * ({@code churned=}).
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
    private volatile boolean mPlaying = true;
    private final AtomicInteger mPreloaded = new AtomicInteger();
    private final AtomicLong mChurned = new AtomicLong();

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
        int preloads = Integer.getInteger("playback.preloads", 0);
        if (preloads > 0) {
            new Thread(() -> {
                try {
                    preload(preloads, Integer.getInteger("playback.swipe", 1000));
                } catch (Throwable t) {
                    Log.e(TAG, "preload failed", t);
                }
            }, "PreloadTest").start();
        }
        int churn = Integer.getInteger("playback.churn", 0);
        if (churn > 0) {
            byte[] photo = photo();
            for (int i = 0; i < churn; i++) {
                int id = i;
                new Thread(() -> {
                    try {
                        churn(id, churn, photo);
                    } catch (Throwable t) {
                        Log.e(TAG, "churn failed", t);
                    }
                }, "ChurnTest-" + i).start();
            }
        }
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
        // What a player spends on its media before it makes a decoder.
        SystemClock.sleep(Integer.getInteger("playback.lead", 0));
        MediaExtractor ex = new MediaExtractor();
        try (AssetFileDescriptor afd = getAssets().openFd(
                System.getProperty("playback.asset", ASSET))) {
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
        int passes = 0;
        int incomplete = 0;
        int passIn = 0;
        int passOut = 0;
        long maxHeap = 0;
        long maxRss = 0;
        long sumHeap = 0;
        long sumRss = 0;
        long sumLatencyNs = 0;
        int latencies = 0;
        int samples = 0;
        long cpu0 = cpuTicks();
        long cpuLast = cpu0;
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
                        // The sync flag is the key frame flag, as players pass it on.
                        c.queueInputBuffer(i, 0, n, ex.getSampleTime(), ex.getSampleFlags());
                        ex.advance();
                        passIn++;
                    }
                }
            }
            int o = c.dequeueOutputBuffer(info, TIMEOUT_US);
            if (o >= 0) {
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    c.releaseOutputBuffer(o, false);
                    passes++;
                    if (passOut != passIn) {
                        incomplete++;
                        Log.d(TAG, "pass " + passes + " frames=" + passOut + " samples=" + passIn);
                    }
                    passIn = 0;
                    passOut = 0;
                    // Loop: as a player does, flush and start over from the first sample.
                    c.flush();
                    ex.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                    loopOffsetUs += lastPtsUs + 33_333;
                    inEos = false;
                    continue;
                }
                passOut++;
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
                long cpu = cpuTicks();
                int n = mLatencies.getAndSet(0);
                long lat = mLatencyNs.getAndSet(0);
                sumLatencyNs += lat;
                latencies += n;
                Log.d(TAG, "t=" + (now - start) / 1000 + "s heapKb=" + heap + " rssKb=" + rss
                        + " released=" + released + " shown=" + mShown.get() + " dropped="
                        + dropped + " latencyUs=" + (n == 0 ? -1 : lat / n / 1000) + " cpuPct="
                        + (cpu - cpuLast));
                cpuLast = cpu;
            }
        }
        c.stop();
        c.release();
        ex.release();
        mPlaying = false;
        Log.d(TAG, "summary view=" + (surfaceView ? "surface" : "texture") + " seconds="
                + seconds + " released=" + released + " shown=" + mShown.get() + " dropped="
                + dropped + " passes=" + passes + " complete=" + (incomplete == 0)
                + " preloaded=" + mPreloaded.get() + " churned=" + mChurned.get()
                + " heapMaxKb=" + maxHeap + " heapMeanKb="
                + sumHeap / Math.max(1, samples) + " rssMaxKb=" + maxRss + " rssMeanKb="
                + sumRss / Math.max(1, samples) + " cpuPct="
                + (cpuTicks() - cpu0) / Math.max(1, seconds) + " latencyMeanUs="
                + sumLatencyNs / Math.max(1, latencies) / 1000);
    }

    /** Keeps {@code alive} decoders that each decoded the start of a video; see the class. */
    private void preload(int alive, int swipeMs) throws Exception {
        java.util.ArrayList<String> assets = new java.util.ArrayList<>();
        for (String name : getAssets().list("")) {
            if (name.startsWith("surf-")) {
                assets.add(name);
            }
        }
        java.util.ArrayDeque<MediaCodec> codecs = new java.util.ArrayDeque<>();
        while (mPlaying) {
            if (codecs.size() == alive) {
                MediaCodec old = codecs.removeFirst();
                old.stop();
                old.release();
            }
            codecs.addLast(preloadOne(assets.get(mPreloaded.getAndIncrement() % assets.size())));
            SystemClock.sleep(codecs.size() < alive ? 50 : swipeMs);
        }
        for (MediaCodec c : codecs) {
            c.release();
        }
    }

    /** A started decoder that has decoded the first 15 frames of {@code asset}. */
    private MediaCodec preloadOne(String asset) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        try (AssetFileDescriptor afd = getAssets().openFd(asset)) {
            ex.setDataSource(afd);
        }
        MediaFormat f = ex.getTrackFormat(0);
        ex.selectTrack(0);
        MediaCodec c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
        c.configure(f, null, null, 0);
        c.start();
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long give = SystemClock.uptimeMillis() + 5000;
        for (int frames = 0, fed = 0; frames < 15 && SystemClock.uptimeMillis() < give; ) {
            int i = fed < 40 ? c.dequeueInputBuffer(TIMEOUT_US) : -1;
            if (i >= 0) {
                int n = ex.readSampleData(c.getInputBuffer(i), 0);
                if (n < 0) {
                    fed = 40;
                    c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                } else {
                    fed++;
                    c.queueInputBuffer(i, 0, n, ex.getSampleTime(), ex.getSampleFlags());
                    ex.advance();
                }
            }
            int o = c.dequeueOutputBuffer(info, TIMEOUT_US);
            if (o >= 0) {
                c.releaseOutputBuffer(o, false);
                frames++;
            }
        }
        ex.release();
        return c;
    }

    /** A 1080x1920 JPEG with detail in it (a feed's photo). */
    private static byte[] photo() {
        int w = 1080, h = 1920;
        int[] px = new int[w * h];
        java.util.Random r = new java.util.Random(1);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                px[y * w + x] = 0xff000000 | (x * 255 / w) << 16 | (y * 255 / h) << 8
                        | r.nextInt(64);
            }
        }
        Bitmap b = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, 80, out);
        b.recycle();
        return out.toByteArray();
    }

    /**
     * One of {@code threads} threads that allocate and free native memory as a feed app's
     * image code does while the video plays: bitmaps of thumbnail size (4 KB to 250 KB, most
     * recycled soon, one in 16 kept much longer, as avatars and cached thumbnails are), of
     * screen-part size (0.4 to 2 MB) and decoded photos ({@code photo} at sample size 1, 2 or
     * 4: 8 MB, 2 MB, 0.5 MB), plus, now and then, direct buffers of 1 to 64 KB that the collector frees. The
     * threads' live bitmaps together swing between 15 and 75 MB every 8 s.
     */
    private void churn(int id, int threads, byte[] photo) {
        java.util.Random r = new java.util.Random(id);
        java.util.ArrayList<Bitmap> live = new java.util.ArrayList<>();
        java.util.ArrayDeque<Bitmap> kept = new java.util.ArrayDeque<>();
        ByteBuffer[] buffers = new ByteBuffer[64];
        long liveBytes = 0;
        while (mPlaying) {
            long phase = (SystemClock.uptimeMillis() / 1000 + id) % 8;
            long cap = (phase < 4 ? 75L << 20 : 15L << 20) / threads;
            int kind = r.nextInt(100);
            Bitmap b;
            if (kind < 60) {
                b = Bitmap.createBitmap(32 + r.nextInt(220), 32 + r.nextInt(220),
                        Bitmap.Config.ARGB_8888);
                b.eraseColor(0xff000000 | r.nextInt());
                if (r.nextInt(16) == 0) {
                    kept.addLast(b);
                    if (kept.size() > 40) {
                        kept.removeFirst().recycle();
                    }
                    b = null;
                }
            } else if (kind < 85) {
                b = Bitmap.createBitmap(320 + r.nextInt(400), 320 + r.nextInt(400),
                        Bitmap.Config.ARGB_8888);
                b.eraseColor(0xff000000 | r.nextInt());
            } else {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inSampleSize = 1 << r.nextInt(3);
                b = BitmapFactory.decodeByteArray(photo, 0, photo.length, o);
            }
            if (b != null) {
                live.add(b);
                liveBytes += b.getAllocationByteCount();
            }
            while (liveBytes > cap && !live.isEmpty()) {
                int i = r.nextInt(live.size());
                Bitmap old = live.set(i, live.get(live.size() - 1));
                live.remove(live.size() - 1);
                liveBytes -= old.getAllocationByteCount();
                old.recycle();
            }
            if (r.nextInt(8) == 0) {
                ByteBuffer direct = ByteBuffer.allocateDirect(1024 + r.nextInt(63 << 10));
                direct.put(0, (byte) 1);
                buffers[r.nextInt(buffers.length)] = direct;
            }
            mChurned.incrementAndGet();
            SystemClock.sleep(1 + r.nextInt(3));
        }
        for (Bitmap b : live) {
            b.recycle();
        }
        for (Bitmap b : kept) {
            b.recycle();
        }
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
