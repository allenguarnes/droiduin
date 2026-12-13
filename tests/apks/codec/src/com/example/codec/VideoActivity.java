package com.example.codec;

import android.app.Activity;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;
import android.view.PixelCopy;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.widget.LinearLayout;
import android.widget.VideoView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * MediaPlayer video output over the fixtures tests/framework/codec.sh generates: colors.mp4
 * (4 s at 10 fps, 320x240, a key frame every 2 s, red/green/blue/white for one second each,
 * with a sine soundtrack) and colors-v.mp4 (the same picture, no audio). Pixels are read back
 * with PixelCopy. Logs one {@code D/Video} line per check, decode-and-show timings as
 * {@code D/CodecPerf}, then finishes. With {@code -Dvideo.hidden=1} (live, in a compositor) it
 * only compares decode-and-show rates with the SurfaceView shown and scrolled out of view
 * (its surface alive, but no longer on screen, so the compositor sends it no frame callbacks).
 * With {@code -Dvideo.stop=1} (live, the test hides the window) it plays colors.mp4 looping
 * into a SurfaceView: while it plays, the hidden window's Activity keeps running and its
 * surface stays; paused while hidden, the Activity stops and the surface is destroyed after
 * the grace. It sets the display again and plays on when the surface comes back, and checks
 * the position moved on and the picture shows again. With {@code -Dvideo.scale=1} (live, the
 * test reads the screen) it shows edge.mp4, 32x24 with the left half black and the right half
 * white, in the 320x240 SurfaceView for the test to check how it was scaled up.
 */
public class VideoActivity extends Activity {
    private static final String TAG = "Video";
    private static final int W = 320;
    private static final int H = 240;

    private SurfaceView mSurfaceA;
    private SurfaceView mSurfaceB;
    private VideoView mVideoView;
    private Handler mCallbacks;
    /** onStop ran (the hidden window's Activity stopped). */
    private volatile boolean mStopped;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        mSurfaceA = new SurfaceView(this);
        mSurfaceB = new SurfaceView(this);
        mVideoView = new VideoView(this);
        root.addView(mSurfaceA, new LinearLayout.LayoutParams(W, H));
        root.addView(mSurfaceB, new LinearLayout.LayoutParams(W, H));
        root.addView(mVideoView, new LinearLayout.LayoutParams(W, H));
        setContentView(root);
        HandlerThread ht = new HandlerThread("callbacks");
        ht.start();
        mCallbacks = new Handler(ht.getLooper());
        boolean hidden = "1".equals(System.getProperty("video.hidden"));
        boolean stop = "1".equals(System.getProperty("video.stop"));
        boolean scale = "1".equals(System.getProperty("video.scale"));
        new Thread(() -> {
            try {
                if (hidden) {
                    hidden(root);
                } else if (stop) {
                    stopped();
                } else if (scale) {
                    scaled();
                } else {
                    surfaces();
                    videoView();
                    perf();
                }
            } catch (Throwable t) {
                Log.e(TAG, "failed", t);
            }
            Log.d(TAG, "done");
            runOnUiThread(this::finish);
        }, "VideoTest").start();
    }

    /** MediaPlayer on a SurfaceView with audio: frames, seeks, a Surface switch, looping. */
    private void surfaces() throws Exception {
        awaitSurface(mSurfaceA);
        awaitSurface(mSurfaceB);
        CountDownLatch prepared = new CountDownLatch(1);
        AtomicReference<String> sizes = new AtomicReference<>("none");
        AtomicInteger rendering = new AtomicInteger();
        AtomicInteger completions = new AtomicInteger();
        MediaPlayer[] holder = new MediaPlayer[1];
        // A player made on a Looper thread reports there.
        runOnUiThread(() -> {
            MediaPlayer mp = new MediaPlayer();
            holder[0] = mp;
            mp.setOnVideoSizeChangedListener((p, w, h) -> sizes.set(w + "x" + h));
            mp.setOnPreparedListener(p -> prepared.countDown());
            mp.setOnInfoListener((p, what, extra) -> {
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                    rendering.incrementAndGet();
                }
                return true;
            });
            mp.setOnCompletionListener(p -> completions.incrementAndGet());
            try (AssetFileDescriptor afd = getAssets().openFd("colors.mp4")) {
                mp.setDataSource(afd);
                mp.setDisplay(mSurfaceA.getHolder());
                mp.prepareAsync();
            } catch (Exception e) {
                Log.e(TAG, "setDataSource", e);
            }
        });
        boolean ok = prepared.await(10, TimeUnit.SECONDS);
        MediaPlayer mp = holder[0];
        // The first frame comes without start(); the first hardware decoder of a process
        // opens the GPU's decoding device first (about half a second on some drivers).
        long shownBy = SystemClock.uptimeMillis() + 3000;
        while (rendering.get() == 0 && SystemClock.uptimeMillis() < shownBy) {
            SystemClock.sleep(20);
        }
        SystemClock.sleep(100);
        Log.d(TAG, "prepared=" + ok + " size=" + mp.getVideoWidth() + "x" + mp.getVideoHeight()
                + " sizeChanged=" + sizes.get() + " duration~4s="
                + (Math.abs(mp.getDuration() - 4000) < 100) + " first=" + color(mSurfaceA)
                + " renderingStart=" + rendering.get());

        mp.start();
        waitPosition(mp, 1500);
        String playing = color(mSurfaceA);
        waitPosition(mp, 2500);
        String later = color(mSurfaceA);
        Log.d(TAG, "play 1.5s=" + playing + " 2.5s=" + later + " playing=" + mp.isPlaying());

        mp.pause();
        int paused = mp.getCurrentPosition();
        SystemClock.sleep(300);
        boolean held = Math.abs(mp.getCurrentPosition() - paused) < 20;
        String seek1 = seekColor(mp, 3500, mSurfaceA);
        String seek2 = seekColor(mp, 500, mSurfaceA);
        // Not a key frame: decoded forward from the one at 0.
        String seek3 = seekColor(mp, 1900, mSurfaceA);
        Log.d(TAG, "paused held=" + held + " seek 3.5s=" + seek1 + " 0.5s=" + seek2
                + " 1.9s=" + seek3 + " playing=" + mp.isPlaying());

        // Switch to another Surface while playing, then clear it.
        mp.seekTo(1000);
        SystemClock.sleep(200);
        mp.start();
        waitPosition(mp, 1200);
        mp.setDisplay(mSurfaceB.getHolder());
        waitPosition(mp, 2500);
        String switched = color(mSurfaceB);
        String old = color(mSurfaceA);
        mp.setSurface(null);
        waitPosition(mp, 3500);
        String cleared = color(mSurfaceB);
        mp.setDisplay(mSurfaceA.getHolder());
        Log.d(TAG, "switch new@2.5s=" + switched + " old=" + old + " cleared@3.5s=" + cleared);

        // Looping wraps the picture with the sound; no completion.
        mp.setLooping(true);
        mp.seekTo(3700);
        SystemClock.sleep(200);
        long t0 = SystemClock.uptimeMillis();
        while (SystemClock.uptimeMillis() - t0 < 5000
                && (mp.getCurrentPosition() < 300 || mp.getCurrentPosition() > 800)) {
            SystemClock.sleep(10);
        }
        int wrapped = mp.getCurrentPosition();
        String loop = color(mSurfaceA);
        mp.setLooping(false);
        waitPosition(mp, 3900);
        t0 = SystemClock.uptimeMillis();
        while (completions.get() == 0 && SystemClock.uptimeMillis() - t0 < 3000) {
            SystemClock.sleep(20);
        }
        Log.d(TAG, "loop wrapped=" + (wrapped >= 300 && wrapped <= 800) + " color=" + loop
                + " completions=" + completions.get() + " last=" + color(mSurfaceA)
                + " playing=" + mp.isPlaying());
        mp.release();
    }

    /** VideoView over a file path to a video without audio (the wall clock). */
    private void videoView() throws Exception {
        File file = new File(getFilesDir(), "colors-v.mp4");
        try (InputStream in = getAssets().open("colors-v.mp4");
                OutputStream out = new FileOutputStream(file)) {
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
            }
        }
        CountDownLatch prepared = new CountDownLatch(1);
        CountDownLatch completed = new CountDownLatch(1);
        AtomicReference<MediaPlayer> player = new AtomicReference<>();
        runOnUiThread(() -> {
            mVideoView.setOnPreparedListener(p -> {
                player.set(p);
                prepared.countDown();
            });
            mVideoView.setOnCompletionListener(p -> completed.countDown());
            mVideoView.setVideoPath(file.getPath());
            mVideoView.start();
        });
        boolean ok = prepared.await(10, TimeUnit.SECONDS);
        MediaPlayer mp = player.get();
        waitPosition(mp, 1500);
        String playing = color(mVideoView);
        CountDownLatch sought = new CountDownLatch(1);
        mp.setOnSeekCompleteListener(p -> sought.countDown());
        runOnUiThread(() -> mVideoView.seekTo(2500));
        boolean seekDone = sought.await(5, TimeUnit.SECONDS);
        String seek = color(mVideoView);
        boolean done = completed.await(5, TimeUnit.SECONDS);
        Log.d(TAG, "videoview prepared=" + ok + " size=" + mp.getVideoWidth() + "x"
                + mp.getVideoHeight() + " 1.5s=" + playing + " seek 2.5s=" + seekDone + ","
                + seek + " completed=" + done + " last=" + color(mVideoView));
        runOnUiThread(() -> mVideoView.stopPlayback());
    }

    /** Decode-and-show speed through MediaCodec's Surface output, as the player uses it. */
    private void perf() throws Exception {
        for (String asset : new String[] {"perf720.mp4", "perf1080.mp4"}) {
            show(asset, "show ");
        }
    }

    /**
     * Decode-and-show rates with the SurfaceView on screen and scrolled out of view: a surface
     * nobody sees must not hold the decoder back (Android drops frames there, never waits).
     * Shown and hidden alternate for three rounds and each side keeps its best rate, so a
     * busy machine (other tests, the JIT warming up in the first round) slowing one decode
     * doesn't decide the comparison; a decoder held back by the hidden surface is slow in
     * every hidden round.
     */
    private void hidden(LinearLayout root) throws Exception {
        awaitSurface(mSurfaceB);
        long shown = 0;
        long hidden = 0;
        for (int round = 0; round < 3; round++) {
            scrollTo(root, 0);
            shown = Math.max(shown, show("perf720.mp4", "show visible "));
            scrollTo(root, 10 * H);
            hidden = Math.max(hidden, show("perf720.mp4", "show hidden "));
        }
        Log.d(TAG, "hidden valid=" + mSurfaceB.getHolder().getSurface().isValid()
                + " fullRate=" + (hidden * 10 >= shown * 7));
    }

    /**
     * A video smaller than its SurfaceView: the buffers are the video's size and the compositor
     * scales them to the view, filtered, as SurfaceFlinger does. Stays up for the test's pixels.
     */
    private void scaled() throws Exception {
        awaitSurface(mSurfaceA);
        CountDownLatch prepared = new CountDownLatch(1);
        MediaPlayer mp = new MediaPlayer();
        mp.setLooping(true);
        mp.setOnPreparedListener(p -> prepared.countDown());
        try (AssetFileDescriptor afd = getAssets().openFd("edge.mp4")) {
            mp.setDataSource(afd);
        }
        mp.setDisplay(mSurfaceA.getHolder());
        mp.prepareAsync();
        prepared.await(10, TimeUnit.SECONDS);
        mp.start();
        waitPosition(mp, 300);
        Log.d(TAG, "scale shown " + mp.getVideoWidth() + "x" + mp.getVideoHeight());
        SystemClock.sleep(3000);
        mp.release();
    }

    @Override
    protected void onStop() {
        super.onStop();
        mStopped = true;
    }

    /**
     * A playing video in a hidden window (the test turns the output off after "stop playing"):
     * the Activity keeps running and the surface stays while it plays. Paused, the Activity
     * stops and the surface is destroyed once the grace is over; shown again, the display is
     * set to the new surface and playback goes on.
     */
    private void stopped() throws Exception {
        awaitSurface(mSurfaceA);
        CountDownLatch prepared = new CountDownLatch(1);
        CountDownLatch back = new CountDownLatch(1);
        MediaPlayer[] player = new MediaPlayer[1];
        int[] gone = {-1};
        long[] pausedAt = {0};
        SurfaceHolder.Callback[] callback = new SurfaceHolder.Callback[1];
        runOnUiThread(() -> {
            MediaPlayer mp = new MediaPlayer();
            player[0] = mp;
            mp.setLooping(true);
            mp.setOnPreparedListener(p -> prepared.countDown());
            callback[0] = new SurfaceHolder.Callback() {
                @Override
                public void surfaceCreated(SurfaceHolder holder) {
                    mp.setDisplay(holder);
                    Log.d(TAG, "stop surfaceCreated again");
                    back.countDown();
                }

                @Override
                public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) {
                }

                @Override
                public void surfaceDestroyed(SurfaceHolder holder) {
                    gone[0] = mp.getCurrentPosition();
                    long after = SystemClock.uptimeMillis() - pausedAt[0];
                    Log.d(TAG, "stop surfaceDestroyed after " + after + " ms");
                    Log.d(TAG, "stop surfaceDestroyed playing=" + mp.isPlaying()
                            + " paused=" + (pausedAt[0] > 0) + " graced=" + (after >= 3000));
                }
            };
            mSurfaceA.getHolder().addCallback(callback[0]);
            try (AssetFileDescriptor afd = getAssets().openFd("colors.mp4")) {
                mp.setDataSource(afd);
                mp.setDisplay(mSurfaceA.getHolder());
                mp.prepareAsync();
            } catch (Exception e) {
                Log.e(TAG, "setDataSource", e);
            }
        });
        prepared.await(10, TimeUnit.SECONDS);
        MediaPlayer mp = player[0];
        mp.start();
        waitPosition(mp, 500);
        Log.d(TAG, "stop playing " + probe(mSurfaceA));
        // Hidden meanwhile: the audio clock (the position) runs, the Activity and surface stay.
        long played = 0;
        int last = mp.getCurrentPosition();
        for (int i = 0; i < 40; i++) {
            SystemClock.sleep(100);
            int now = mp.getCurrentPosition();
            played += now >= last ? now - last : now; // looping 4 s: wrapped
            last = now;
        }
        Log.d(TAG, "stop hidden kept=" + !mStopped + " surface=" + (gone[0] < 0)
                + " playing=" + mp.isPlaying() + " moved=" + (played >= 3000));
        runOnUiThread(() -> {
            mp.pause();
            pausedAt[0] = SystemClock.uptimeMillis();
            Log.d(TAG, "stop paused");
        });
        boolean shown = back.await(30, TimeUnit.SECONDS);
        boolean stopped = mStopped;
        runOnUiThread(mp::start);
        SystemClock.sleep(1200);
        // Looping 4 s: count the time played since the surface went, wrapped.
        int now = mp.getCurrentPosition();
        String c = probe(mSurfaceA);
        boolean picture = c.equals("red") || c.equals("green") || c.equals("blue")
                || c.equals("white");
        Log.d(TAG, "stop resumed shown=" + shown + " stopped=" + stopped + " playing="
                + mp.isPlaying() + " moved=" + (gone[0] >= 0 && now != gone[0]) + " picture="
                + picture + (picture ? "" : " (" + c + ")"));
        runOnUiThread(() -> {
            mSurfaceA.getHolder().removeCallback(callback[0]);
            mp.release();
        });
    }

    private void scrollTo(LinearLayout root, int y) throws InterruptedException {
        CountDownLatch scrolled = new CountDownLatch(1);
        runOnUiThread(() -> {
            root.scrollTo(0, y);
            scrolled.countDown();
        });
        scrolled.await();
        SystemClock.sleep(300); // the next frame places the surface
    }

    /** Frames {@link #show} decodes: the first 2 s of the 30 fps clips. */
    private static final int SHOW_FRAMES = 60;

    /**
     * Decodes {@code asset}'s first {@link #SHOW_FRAMES} frames into {@code mSurfaceB}, rendering
     * every frame; returns the fps.
     */
    private long show(String asset, String label) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        try (AssetFileDescriptor afd = getAssets().openFd(asset)) {
            ex.setDataSource(afd);
        }
        int track = 0;
        MediaFormat f = ex.getTrackFormat(track);
        ex.selectTrack(track);
        int w = f.getInteger(MediaFormat.KEY_WIDTH);
        int h = f.getInteger(MediaFormat.KEY_HEIGHT);
        CountDownLatch sized = new CountDownLatch(1);
        runOnUiThread(() -> {
            mSurfaceB.getHolder().setFixedSize(w, h);
            sized.countDown();
        });
        sized.await();
        SystemClock.sleep(200);
        MediaCodec c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
        c.configure(f, mSurfaceB.getHolder().getSurface(), null, 0);
        c.start();
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean inEos = false;
        int frames = 0;
        int fed = 0;
        long start = System.nanoTime();
        while (true) {
            if (!inEos) {
                int i = c.dequeueInputBuffer(0);
                if (i >= 0) {
                    int n = fed++ < SHOW_FRAMES ? ex.readSampleData(c.getInputBuffer(i), 0) : -1;
                    if (n < 0) {
                        c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        inEos = true;
                    } else {
                        c.queueInputBuffer(i, 0, n, ex.getSampleTime(), 0);
                        ex.advance();
                    }
                }
            }
            int o = c.dequeueOutputBuffer(info, 10_000);
            if (o >= 0) {
                boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                if (info.size > 0) {
                    frames++;
                }
                c.releaseOutputBuffer(o, info.size > 0);
                if (eos) {
                    break;
                }
            }
        }
        long ns = System.nanoTime() - start;
        c.release();
        ex.release();
        long fps = frames * 1_000_000_000L / Math.max(1, ns);
        Log.d("CodecPerf", label + w + "x" + h + " frames=" + frames + " fps=" + fps);
        return fps;
    }

    private void awaitSurface(SurfaceView view) throws InterruptedException {
        long t0 = SystemClock.uptimeMillis();
        while (!view.getHolder().getSurface().isValid()
                && SystemClock.uptimeMillis() - t0 < 5000) {
            SystemClock.sleep(20);
        }
    }

    private static void waitPosition(MediaPlayer mp, int ms) {
        long t0 = SystemClock.uptimeMillis();
        while (mp.getCurrentPosition() < ms && SystemClock.uptimeMillis() - t0 < 6000) {
            SystemClock.sleep(5);
        }
    }

    /** Seeks (paused) and returns the color shown once the seek completed. */
    private String seekColor(MediaPlayer mp, int ms, SurfaceView view) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        mp.setOnSeekCompleteListener(p -> done.countDown());
        mp.seekTo(ms);
        if (!done.await(5, TimeUnit.SECONDS)) {
            return "timeout";
        }
        return color(view) + "@" + mp.getCurrentPosition();
    }

    /** The color at the view's center, read with PixelCopy. */
    /**
     * The color of the center of the surface's last frame, read through droiduin's
     * SurfaceView self-test hook: PixelCopy has no frames of a live (not headless) surface.
     */
    private static String probe(SurfaceView view) {
        try {
            int c = (Integer) SurfaceView.class.getMethod("probeCenterPixel").invoke(view);
            return name(c);
        } catch (ReflectiveOperationException e) {
            return "n/a";
        }
    }

    private String color(SurfaceView view) throws InterruptedException {
        Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        CountDownLatch done = new CountDownLatch(1);
        int[] status = {-1};
        try {
            PixelCopy.request(view, b, s -> {
                status[0] = s;
                done.countDown();
            }, mCallbacks);
        } catch (IllegalArgumentException e) {
            return "invalid";
        }
        done.await(2, TimeUnit.SECONDS);
        if (status[0] != PixelCopy.SUCCESS) {
            return "copy" + status[0];
        }
        return name(b.getPixel(W / 2, H / 2));
    }

    /** One of the fixture's colors, black, or the pixel as #rrggbb. */
    private static String name(int c) {
        int r = Color.red(c);
        int g = Color.green(c);
        int bl = Color.blue(c);
        if (r > 200 && g > 200 && bl > 200) {
            return "white";
        }
        if (r > 200 && g < 60 && bl < 60) {
            return "red";
        }
        if (g > 200 && r < 60 && bl < 60) {
            return "green";
        }
        if (bl > 200 && r < 60 && g < 60) {
            return "blue";
        }
        if (r < 30 && g < 30 && bl < 30) {
            return "black";
        }
        return String.format("#%06x", c & 0xffffff);
    }
}
