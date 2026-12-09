package com.example.audio;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTimestamp;
import android.media.AudioTrack;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.media.SoundPool;
import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Exercises android.media on a background thread (callbacks arrive on the main Looper) and
 * logs one {@code D/Audio} line per check, with timings as {@code D/AudioPerf}. Finishes when
 * done. Run with the null sink, which consumes audio at real-time rate.
 */
public class MainActivity extends Activity {
    private static final String TAG = "Audio";
    private static final int RATE = 22050;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        new Thread(() -> {
            try {
                run();
            } catch (Throwable t) {
                Log.e(TAG, "failed", t);
            }
            Log.d(TAG, "done");
            runOnUiThread(this::finish);
        }, "AudioTest").start();
    }

    private void run() throws Exception {
        if ("1".equals(System.getProperty("audio.bench"))) {
            bench();
            return;
        }
        if ("1".equals(System.getProperty("audio.reconnect"))) {
            Reconnect.run();
            return;
        }
        // -J-Daudio.record=denied|live|camcorder: only that AudioRecord check.
        String record = System.getProperty("audio.record");
        if ("denied".equals(record)) {
            recordDenied();
            return;
        }
        if ("live".equals(record)) {
            recordLive();
            return;
        }
        if ("camcorder".equals(record)) {
            recordCamcorder();
            return;
        }
        streamTrack();
        floatTrack();
        staticTrack();
        pacing();
        soundPool();
        File wav = writeWav();
        mediaPlayer("wav", null, wav.getPath(), 0);
        mediaPlayer("ogg", "sine.ogg", null, 0);
        mediaPlayer("mp3", "sine.mp3", null, 0);
        mediaPlayer("flac", "sine.flac", null, 0);
        mediaPlayer("ogg seek", "sine.ogg", null, 250);
        videoView(wav);
        aac();
        retriever(wav);
        volume();
        platform();
        record();
    }

    // ---- bench (-J-Daudio.bench=1): latency and audio-thread CPU, logged as D/AudioBench ----

    /** Runtime in ns of this process's audio threads (Rust output and PipeWire data loops). */
    private static java.util.Map<String, Long> audioThreadNanos() throws IOException {
        java.util.Map<String, Long> out = new java.util.TreeMap<>();
        File[] tasks = new File("/proc/self/task").listFiles();
        if (tasks == null) {
            return out;
        }
        for (File task : tasks) {
            String comm;
            String sched;
            try {
                comm = new String(java.nio.file.Files.readAllBytes(
                        new File(task, "comm").toPath())).trim();
                sched = new String(java.nio.file.Files.readAllBytes(
                        new File(task, "schedstat").toPath())).trim();
            } catch (IOException e) {
                continue;
            }
            if (comm.startsWith("droiduin-audio") || comm.startsWith("data-loop")
                    || comm.startsWith("pw-")) {
                out.merge(comm, Long.parseLong(sched.split(" ")[0]), Long::sum);
            }
        }
        return out;
    }

    private static void logCpu(String what, long ms, java.util.Map<String, Long> before)
            throws IOException {
        java.util.Map<String, Long> after = audioThreadNanos();
        StringBuilder sb = new StringBuilder("cpu " + what + ":");
        for (java.util.Map.Entry<String, Long> e : after.entrySet()) {
            long used = e.getValue() - before.getOrDefault(e.getKey(), 0L);
            sb.append(String.format(java.util.Locale.ROOT, " %s %.2f%%", e.getKey(),
                    used / 1e4 / ms));
        }
        Log.d("AudioBench", sb.toString());
    }

    private void bench() throws Exception {
        // Write-to-presentation queue: frames written but not yet played, while streaming.
        int rate = 48000;
        int min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT);
        AudioTrack t = new AudioTrack(AudioManager.STREAM_MUSIC, rate,
                AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT, min,
                AudioTrack.MODE_STREAM);
        short[] chunk = new short[480 * 2];
        t.play();
        long written = 0;
        long queuedSum = 0;
        int samples = 0;
        long start = SystemClock.elapsedRealtime();
        while (SystemClock.elapsedRealtime() - start < 2000) {
            written += t.write(chunk, 0, chunk.length) / 2;
            if (SystemClock.elapsedRealtime() - start > 500) {
                queuedSum += written - (t.getPlaybackHeadPosition() & 0xffffffffL);
                samples++;
            }
        }
        Log.d("AudioBench", String.format(java.util.Locale.ROOT,
                "track buffer %.1f ms, mean write-to-play %.1f ms, underruns %d",
                min / 4 * 1000.0 / rate, queuedSum * 1000.0 / Math.max(1, samples) / rate,
                t.getUnderrunCount()));
        t.release();

        SoundPool pool = new SoundPool.Builder().setMaxStreams(8).build();
        CountDownLatch loaded = new CountDownLatch(1);
        pool.setOnLoadCompleteListener((p, id, status) -> loaded.countDown());
        int beep = pool.load(this, R.raw.beep, 1);
        loaded.await(5, TimeUnit.SECONDS);
        java.util.Map<String, Long> before = audioThreadNanos();
        Thread.sleep(1000);
        logCpu("idle, sounds loaded (1 s)", 1000, before);
        before = audioThreadNanos();
        int[] ids = new int[8];
        for (int i = 0; i < 8; i++) {
            ids[i] = pool.play(beep, 0.1f, 0.1f, 1, -1, 0.6f + i * 0.1f);
        }
        Thread.sleep(3000);
        logCpu("8 SoundPool voices (3 s)", 3000, before);
        for (int id : ids) {
            pool.stop(id);
        }
        Thread.sleep(500);
        before = audioThreadNanos();
        Thread.sleep(3000);
        logCpu("idle after stop (3 s)", 3000, before);
        pool.release();
    }

    private static short[] sine(int frames, int rate) {
        short[] pcm = new short[frames];
        for (int i = 0; i < frames; i++) {
            pcm[i] = (short) (Math.sin(i * 2 * Math.PI * 440 / rate) * 12000);
        }
        return pcm;
    }

    private static boolean near(double value, double expect, double tolerance) {
        return Math.abs(value - expect) <= expect * tolerance;
    }

    // ---- AudioTrack ----

    /** Waits up to 2 s for the head to reach {@code frames}. */
    private static void waitHead(AudioTrack track, int frames) throws InterruptedException {
        long start = SystemClock.elapsedRealtime();
        while (track.getPlaybackHeadPosition() < frames
                && SystemClock.elapsedRealtime() - start < 2000) {
            Thread.sleep(5);
        }
    }

    private void streamTrack() throws Exception {
        int min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT);
        Log.d(TAG, "minBuffer ok=" + (min > 0) + " bad="
                + AudioTrack.getMinBufferSize(1, AudioFormat.CHANNEL_OUT_MONO,
                        AudioFormat.ENCODING_PCM_16BIT)
                + " nativeRate=" + AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC));
        AudioTrack track = new AudioTrack(AudioManager.STREAM_MUSIC, RATE,
                AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 2,
                AudioTrack.MODE_STREAM);
        AtomicInteger periods = new AtomicInteger();
        CountDownLatch marker = new CountDownLatch(1);
        track.setPlaybackPositionUpdateListener(new AudioTrack.OnPlaybackPositionUpdateListener() {
            @Override
            public void onMarkerReached(AudioTrack t) {
                marker.countDown();
            }

            @Override
            public void onPeriodicNotification(AudioTrack t) {
                periods.incrementAndGet();
            }
        });
        track.setNotificationMarkerPosition(RATE / 4);
        track.setPositionNotificationPeriod(RATE / 10);
        Log.d(TAG, "track state=" + track.getState() + " play=" + track.getPlayState()
                + " rate=" + track.getSampleRate() + " channels=" + track.getChannelCount()
                + " format=" + track.getAudioFormat() + " stream=" + track.getStreamType()
                + " head=" + track.getPlaybackHeadPosition()
                + " short=" + track.write(new float[4], 0, 4, AudioTrack.WRITE_BLOCKING));
        short[] pcm = sine(RATE, RATE);
        track.play();
        long start = SystemClock.elapsedRealtime();
        int written = 0;
        while (written < pcm.length) {
            int n = track.write(pcm, written, Math.min(1000, pcm.length - written));
            if (n <= 0) {
                break;
            }
            written += n;
        }
        long elapsed = SystemClock.elapsedRealtime() - start;
        int head = track.getPlaybackHeadPosition();
        double rate = head * 1000.0 / Math.max(1, elapsed);
        AudioTimestamp ts = new AudioTimestamp();
        boolean gotTs = track.getTimestamp(ts);
        long age = (System.nanoTime() - ts.nanoTime) / 1_000_000;
        int underruns = track.getUnderrunCount();
        boolean markerHit = marker.await(2, TimeUnit.SECONDS);
        Log.d(TAG, "stream written=" + written + " blockedPaced=" + (elapsed > 700)
                + " headRate=" + near(rate, RATE, 0.15) + " timestamp=" + gotTs
                + " tsFresh=" + (age >= 0 && age < 200) + " tsFrames=" + (ts.framePosition > 0)
                + " underruns=" + underruns + " marker=" + markerHit
                + " periods>=8=" + (periods.get() >= 8));
        Log.d("AudioPerf", "stream write " + elapsed + " ms, head " + head + " (" + (int) rate
                + " frames/s), ts age " + age + " ms, periods " + periods.get());
        track.pause();
        track.flush();
        int nb = track.write(pcm, 0, pcm.length, AudioTrack.WRITE_NON_BLOCKING);
        Log.d(TAG, "nonblocking partial=" + (nb > 0 && nb < pcm.length) + " playState="
                + track.getPlayState() + " headAfterFlush=" + track.getPlaybackHeadPosition());
        track.play();
        track.stop();
        long drainStart = SystemClock.elapsedRealtime();
        Log.d(TAG, "stop playState=" + track.getPlayState());
        while (track.getPlaybackHeadPosition() != 0
                && SystemClock.elapsedRealtime() - drainStart < 3000) {
            Thread.sleep(10);
        }
        Log.d(TAG, "stopped head=" + track.getPlaybackHeadPosition());
        // A player's seek (Instagram's editor loops this way): stop() and flush() while
        // playing drop the undrained data and rewind the head at once; playing the new data
        // counts from 0 again.
        track.write(pcm, 0, pcm.length / 2, AudioTrack.WRITE_NON_BLOCKING);
        track.play();
        waitHead(track, RATE / 20);
        track.stop();
        int stopHead = track.getPlaybackHeadPosition();
        track.flush();
        int flushHead = track.getPlaybackHeadPosition();
        track.write(pcm, 0, RATE / 10, AudioTrack.WRITE_NON_BLOCKING);
        track.play();
        long seekStart = SystemClock.elapsedRealtime();
        waitHead(track, RATE / 20);
        int seekHead = track.getPlaybackHeadPosition();
        Log.d(TAG, "seek stopHead=" + stopHead + " flushHead=" + flushHead + " replays="
                + (seekHead > 0 && seekHead <= RATE / 10) + " fresh="
                + (SystemClock.elapsedRealtime() - seekStart < 1000));
        track.pause();
        track.flush();
        track.release();
        Log.d(TAG, "released state=" + track.getState() + " write="
                + track.write(pcm, 0, 10));
    }

    private void floatTrack() throws Exception {
        AudioTrack track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .setSampleRate(48000)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
        float[] pcm = new float[4800 * 2];
        ByteBuffer direct = ByteBuffer.allocateDirect(4800 * 8).order(ByteOrder.LITTLE_ENDIAN);
        track.play();
        int floats = track.write(pcm, 0, pcm.length, AudioTrack.WRITE_BLOCKING);
        int bytes = track.write(direct, direct.remaining(), AudioTrack.WRITE_BLOCKING);
        Log.d(TAG, "float frameSize=" + track.getFormat().getFrameSizeInBytes()
                + " capacity>0=" + (track.getBufferCapacityInFrames() > 0)
                + " floats=" + floats + " direct=" + bytes + " pos=" + direct.position()
                + " shorts=" + track.write(new short[4], 0, 4)
                + " volume=" + track.setVolume(0.5f)
                + " stream=" + track.getStreamType());
        track.release();
        try {
            new AudioTrack.Builder().setAudioFormat(new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_AC3).build()).build();
            Log.d(TAG, "ac3 built");
        } catch (UnsupportedOperationException e) {
            Log.d(TAG, "ac3 rejected");
        }
    }

    private void staticTrack() throws Exception {
        int frames = RATE / 10;
        short[] pcm = sine(frames, RATE);
        AudioTrack track = new AudioTrack(AudioManager.STREAM_MUSIC, RATE,
                AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT, frames * 2,
                AudioTrack.MODE_STATIC);
        int before = track.getState();
        int w = track.write(pcm, 0, frames);
        int loop = track.setLoopPoints(0, frames, 2);
        int bad = track.setLoopPoints(10, frames * 4, 1);
        track.play();
        long start = SystemClock.elapsedRealtime();
        int head = 0;
        while (SystemClock.elapsedRealtime() - start < 2000) {
            head = track.getPlaybackHeadPosition();
            if (head >= frames * 3) {
                break;
            }
            Thread.sleep(10);
        }
        long elapsed = SystemClock.elapsedRealtime() - start;
        Thread.sleep(100);
        int after = track.getPlaybackHeadPosition();
        Log.d(TAG, "static state=" + before + "->" + track.getState() + " write=" + w
                + " loop=" + loop + " badLoop=" + bad + " head=" + after
                + " paced=" + (elapsed >= 250) + " playing=" + track.getPlayState()
                + " setHeadWhilePlaying=" + track.setPlaybackHeadPosition(0));
        Log.d("AudioPerf", "static 3 x " + frames + " frames in " + elapsed + " ms");
        track.stop();
        Log.d(TAG, "static stopped head=" + track.getPlaybackHeadPosition()
                + " reload=" + track.reloadStaticData()
                + " setHead=" + track.setPlaybackHeadPosition(frames / 2));
        track.release();
    }

    /** The null sink consumes in real time: the head after 500 ms is about rate / 2. */
    private void pacing() throws Exception {
        AudioTrack track = new AudioTrack(AudioManager.STREAM_MUSIC, RATE,
                AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT, RATE * 4,
                AudioTrack.MODE_STREAM);
        track.write(sine(RATE * 2, RATE), 0, RATE * 2);
        track.play();
        long start = System.nanoTime();
        Thread.sleep(500);
        int head = track.getPlaybackHeadPosition();
        double expect = (System.nanoTime() - start) / 1e9 * RATE;
        Log.d(TAG, "pacing headNearHalfRate=" + near(head, expect, 0.1));
        Log.d("AudioPerf", "pacing head " + head + " expected " + (int) expect);
        track.release();
    }

    // ---- SoundPool ----

    private void soundPool() throws Exception {
        SoundPool pool = new SoundPool.Builder().setMaxStreams(2)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME).build())
                .build();
        CountDownLatch loaded = new CountDownLatch(4);
        StringBuffer events = new StringBuffer();
        pool.setOnLoadCompleteListener((p, id, status) -> {
            events.append(" ").append(id).append(":").append(status)
                    .append(Looper.myLooper() == Looper.getMainLooper() ? "m" : "?");
            loaded.countDown();
        });
        int beep = pool.load(this, R.raw.beep, 1);
        int mp3;
        try (AssetFileDescriptor afd = getAssets().openFd("sine.mp3")) {
            mp3 = pool.load(afd, 1);
        }
        int flac;
        try (AssetFileDescriptor afd = getAssets().openFd("sine.flac")) {
            flac = pool.load(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength(), 1);
        }
        int aac;
        try (AssetFileDescriptor afd = getAssets().openFd("sine.aac")) {
            aac = pool.load(afd, 1);
        }
        boolean all = loaded.await(5, TimeUnit.SECONDS);
        Log.d(TAG, "soundpool ids=" + beep + "," + mp3 + "," + flac + "," + aac + " loaded="
                + all + events);
        int s1 = pool.play(beep, 1f, 0.5f, 1, 0, 1f);
        int s2 = pool.play(mp3, 0.5f, 1f, 1, -1, 2f);
        int s3 = pool.play(flac, 1f, 1f, 0, 0, 0.5f);
        int s4 = pool.play(flac, 1f, 1f, 2, 0, 1f);
        int none = pool.play(aac, 1f, 1f, 1, 0, 1f);
        Log.d(TAG, "soundpool play=" + (s1 > 0) + "," + (s2 > 0) + "," + s3 + "," + (s4 > 0)
                + " aac=" + none);
        pool.pause(s2);
        pool.resume(s2);
        pool.setVolume(s2, 0.2f, 0.2f);
        pool.setRate(s2, 1.5f);
        pool.setLoop(s2, 0);
        pool.setPriority(s2, 3);
        pool.autoPause();
        pool.autoResume();
        Thread.sleep(200);
        pool.stop(s2);
        pool.stop(12345);
        Log.d(TAG, "soundpool unload=" + pool.unload(beep) + "," + pool.unload(beep)
                + " playUnloaded=" + pool.play(beep, 1f, 1f, 1, 0, 1f));
        pool.release();
        pool.release();
        Log.d(TAG, "soundpool released play=" + pool.play(mp3, 1f, 1f, 1, 0, 1f));
    }

    // ---- MediaPlayer ----

    private File writeWav() throws IOException {
        short[] pcm = sine(RATE / 2, RATE);
        ByteBuffer b = ByteBuffer.allocate(44 + pcm.length * 2).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes()).putInt(36 + pcm.length * 2).put("WAVE".getBytes());
        b.put("fmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 1)
                .putInt(RATE).putInt(RATE * 2).putShort((short) 2).putShort((short) 16);
        b.put("data".getBytes()).putInt(pcm.length * 2);
        for (short s : pcm) {
            b.putShort(s);
        }
        File f = new File(getFilesDir(), "sine.wav");
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(b.array());
        }
        return f;
    }

    private void mediaPlayer(String name, String asset, String path, int seek) throws Exception {
        MediaPlayer mp = new MediaPlayer();
        mp.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA).build());
        if (asset != null) {
            try (AssetFileDescriptor afd = getAssets().openFd(asset)) {
                mp.setDataSource(afd);
            }
        } else {
            mp.setDataSource(path);
        }
        CountDownLatch done = new CountDownLatch(1);
        long[] started = new long[1];
        StringBuffer events = new StringBuffer();
        mp.setOnPreparedListener(p -> {
            events.append(" prepared(").append(p.getDuration() / 100).append(")");
            if (seek > 0) {
                p.seekTo(seek);
            } else {
                started[0] = SystemClock.elapsedRealtime();
                p.start();
                events.append(" playing=").append(p.isPlaying());
            }
        });
        mp.setOnSeekCompleteListener(p -> {
            events.append(" seeked(").append(p.getCurrentPosition()).append(")");
            started[0] = SystemClock.elapsedRealtime();
            p.start();
        });
        mp.setOnCompletionListener(p -> {
            long elapsed = SystemClock.elapsedRealtime() - started[0];
            int expect = p.getDuration() - seek;
            events.append(" completed paced=").append(near(elapsed, expect, 0.3))
                    .append(" pos=").append(Math.abs(p.getCurrentPosition() - p.getDuration()) < 50)
                    .append(" playing=").append(p.isPlaying());
            Log.d("AudioPerf", "mediaplayer " + name + " " + elapsed + " ms for " + expect + " ms");
            done.countDown();
        });
        mp.setOnErrorListener((p, what, extra) -> {
            events.append(" error ").append(what).append(",").append(extra);
            done.countDown();
            return true;
        });
        mp.prepareAsync();
        boolean ok = done.await(5, TimeUnit.SECONDS);
        Log.d(TAG, "mediaplayer " + name + events + " ok=" + ok);
        if (seek == 0 && ok) {
            // Replay after completion, then stop and re-prepare synchronously.
            mp.start();
            Thread.sleep(100);
            mp.pause();
            int pos = mp.getCurrentPosition();
            mp.stop();
            // prepare() also posts onPrepared to the main thread, where this test's listener
            // would start the player after release() below.
            mp.setOnPreparedListener(null);
            mp.prepare();
            Log.d(TAG, "mediaplayer " + name + " replay pausedPos>0=" + (pos > 0)
                    + " stoppedPrepared=" + (mp.getCurrentPosition() < 50));
        }
        mp.release();
    }

    /**
     * VideoView over the WAV (the player decodes audio only): it opens once its surface exists,
     * reports the queued subtitle source unsupported, starts on prepare and completes.
     */
    private void videoView(File wav) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        StringBuffer events = new StringBuffer();
        android.widget.VideoView[] view = new android.widget.VideoView[1];
        runOnUiThread(() -> {
            android.widget.VideoView v = new android.widget.VideoView(this);
            view[0] = v;
            v.setOnPreparedListener(p -> events.append(" prepared(")
                    .append(v.getDuration() / 100).append(")"));
            v.setOnInfoListener((p, what, extra) -> {
                events.append(" info=").append(what);
                return true;
            });
            v.setOnCompletionListener(p -> {
                events.append(" completed playing=").append(v.isPlaying());
                done.countDown();
            });
            v.setOnErrorListener((p, what, extra) -> {
                events.append(" error ").append(what).append(",").append(extra);
                done.countDown();
                return true;
            });
            v.addSubtitleSource(new java.io.ByteArrayInputStream(new byte[0]),
                    android.media.MediaFormat.createSubtitleFormat("text/vtt", "en"));
            v.setVideoPath(wav.getPath());
            v.start();
            setContentView(v);
        });
        boolean ok = done.await(5, TimeUnit.SECONDS);
        runOnUiThread(() -> view[0].stopPlayback());
        Log.d(TAG, "videoview" + events + " ok=" + ok);
    }

    private void aac() throws Exception {
        MediaPlayer mp = new MediaPlayer();
        try (AssetFileDescriptor afd = getAssets().openFd("sine.aac")) {
            mp.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
        }
        try {
            mp.prepare();
            Log.d(TAG, "aac prepared");
        } catch (IOException e) {
            Log.d(TAG, "aac prepare " + e.getMessage());
        }
        mp.reset();
        CountDownLatch done = new CountDownLatch(1);
        int[] error = new int[2];
        try (AssetFileDescriptor afd = getAssets().openFd("sine.aac")) {
            mp.setDataSource(afd);
        }
        mp.setOnErrorListener((p, what, extra) -> {
            error[0] = what;
            error[1] = extra;
            done.countDown();
            return true;
        });
        mp.prepareAsync();
        Log.d(TAG, "aac async error=" + (done.await(5, TimeUnit.SECONDS) ? error[0] + "," + error[1]
                : "none"));
        // Starting in the error state (AAC unsupported) is refused by an error event, -38
        // (INVALID_OPERATION), not an exception.
        CountDownLatch again = new CountDownLatch(1);
        mp.setOnErrorListener((p, what, extra) -> {
            error[0] = what;
            error[1] = extra;
            again.countDown();
            return true;
        });
        mp.start();
        Log.d(TAG, "aac start error=" + (again.await(1, TimeUnit.SECONDS)
                ? error[0] + "," + error[1] : "none"));
        mp.release();
        Log.d(TAG, "create missing=" + MediaPlayer.create(this, 0x7f7f0000));
        idleStop();
    }

    /**
     * stop() on a new player (Idle) returns, then reports error -38 and, unhandled, completion
     * (Fossify Voice Recorder stops a player it never started); after release() it throws.
     */
    private void idleStop() throws InterruptedException {
        MediaPlayer mp = new MediaPlayer();
        CountDownLatch done = new CountDownLatch(2);
        StringBuilder events = new StringBuilder();
        mp.setOnErrorListener((p, what, extra) -> {
            events.append(" error=").append(what).append(',').append(extra);
            done.countDown();
            return false;
        });
        mp.setOnCompletionListener(p -> {
            events.append(" completed");
            done.countDown();
        });
        String stop;
        try {
            mp.stop();
            stop = "returned";
        } catch (IllegalStateException e) {
            stop = "IllegalStateException";
        }
        done.await(5, TimeUnit.SECONDS);
        mp.release();
        String released;
        try {
            mp.stop();
            released = "returned";
        } catch (IllegalStateException e) {
            released = "IllegalStateException";
        }
        Log.d(TAG, "idle stop " + stop + events + " released " + released);
    }

    private void retriever(File wav) throws Exception {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try (AssetFileDescriptor afd = getAssets().openFd("sine.ogg")) {
            r.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
        }
        String ogg = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION) + "/"
                + r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
        r.setDataSource(wav.getPath());
        String w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION) + "/"
                + r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
        r.release();
        Log.d(TAG, "retriever ogg=" + ogg + " wav=" + w);
    }

    private void volume() throws InterruptedException {
        // The ringer mode is sticky, as on a phone: registering hears it at once (Instagram's
        // stories play muted until they do), and a change reaches the receiver.
        IntentFilter ringerFilter = new IntentFilter(AudioManager.RINGER_MODE_CHANGED_ACTION);
        Intent sticky = registerReceiver(null, ringerFilter);
        int stickyMode = sticky == null ? -9
                : sticky.getIntExtra(AudioManager.EXTRA_RINGER_MODE, -1);
        StringBuilder heard = new StringBuilder();
        CountDownLatch ringer = new CountDownLatch(2);
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                heard.append(heard.length() == 0 ? "" : ",")
                        .append(intent.getIntExtra(AudioManager.EXTRA_RINGER_MODE, -1))
                        .append(isInitialStickyBroadcast() ? "i" : "");
                ringer.countDown();
            }
        };
        registerReceiver(receiver, ringerFilter);
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        am.setRingerMode(AudioManager.RINGER_MODE_VIBRATE);
        boolean both = ringer.await(5, TimeUnit.SECONDS);
        unregisterReceiver(receiver);
        am.setRingerMode(AudioManager.RINGER_MODE_NORMAL);
        Log.d(TAG, "ringer sticky=" + stickyMode + " heard=" + heard + " both=" + both
                + " mode=" + am.getRingerMode());
        am.setStreamVolume(AudioManager.STREAM_MUSIC, 2, 0);
        int low = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        am.setStreamVolume(AudioManager.STREAM_MUSIC, 5, 0);
        Log.d(TAG, "volume low=" + low + " back=" + am.getStreamVolume(AudioManager.STREAM_MUSIC)
                + " focus=" + am.requestAudioFocus(null, AudioManager.STREAM_MUSIC,
                        AudioManager.AUDIOFOCUS_GAIN));
    }

    /** A device without DRM or offload, with effects; MediaRecorder and MediaMuxer. */
    private void platform() throws Exception {
        java.util.UUID widevine = new java.util.UUID(0xEDEF8BA979D64ACEL, 0xA3C827DCD51D21EDL);
        String drm;
        try {
            new android.media.MediaDrm(widevine);
            drm = "created";
        } catch (android.media.UnsupportedSchemeException e) {
            drm = "unsupported";
        }
        // Effects themselves are tested by the audiofx app; here only that one exists.
        String effect;
        try {
            new android.media.audiofx.Equalizer(0, 0).release();
            effect = "created";
        } catch (IllegalArgumentException e) {
            effect = "IAE";
        }
        android.media.audiofx.DynamicsProcessing.Config dp =
                new android.media.audiofx.DynamicsProcessing.Config.Builder(
                        android.media.audiofx.DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                        2, true, 4, true, 4, true, 4, true).build();
        android.media.metrics.MediaMetricsManager mm = (android.media.metrics.MediaMetricsManager)
                getSystemService(MEDIA_METRICS_SERVICE);
        android.media.metrics.PlaybackSession ps = mm.createPlaybackSession();
        ps.reportPlaybackStateEvent(new android.media.metrics.PlaybackStateEvent.Builder()
                .setState(android.media.metrics.PlaybackStateEvent.STATE_PLAYING).build());
        String sid = ps.getSessionId().getStringId();
        ps.close();
        // 1 s of the microphone (silence: RECORD_AUDIO is Allow privately) as AAC in MP4.
        MediaRecorder rec = new MediaRecorder();
        rec.setAudioSource(MediaRecorder.AudioSource.MIC);
        rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
        rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
        rec.setAudioSamplingRate(44100);
        rec.setAudioEncodingBitRate(64000);
        File recFile = new File(getCacheDir(), "rec.m4a");
        rec.setOutputFile(recFile.getPath());
        String prepare;
        try {
            rec.prepare();
            rec.start();
            Thread.sleep(1000);
            int amplitude = rec.getMaxAmplitude();
            rec.stop();
            android.media.MediaExtractor ex = new android.media.MediaExtractor();
            ex.setDataSource(recFile.getPath());
            android.media.MediaFormat f = ex.getTrackFormat(0);
            long us = f.getLong(android.media.MediaFormat.KEY_DURATION);
            prepare = "recorded," + ex.getTrackCount() + ","
                    + f.getString(android.media.MediaFormat.KEY_MIME) + ","
                    + f.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE) + ",~1s="
                    + (Math.abs(us - 1_000_000) < 250_000) + ",amp=" + amplitude;
            ex.release();
        } catch (IOException e) {
            prepare = "IOException";
        }
        rec.release();
        String muxer;
        try {
            new android.media.MediaMuxer(new File(getCacheDir(), "mux.mp4").getPath(),
                    android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).release();
            muxer = "created";
        } catch (IOException | IllegalArgumentException e) {
            muxer = e.getClass().getSimpleName();
        }
        android.media.MediaRouter2.RoutingController sys =
                android.media.MediaRouter2.getInstance(this).getSystemController();
        AudioTrack t = new AudioTrack.Builder().setAudioFormat(new AudioFormat.Builder()
                .setSampleRate(48000).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()).build();
        String offload;
        try {
            t.setOffloadEndOfStream();
            offload = "ok";
        } catch (IllegalStateException e) {
            offload = "ISE";
        }
        t.setPlaybackParams(new android.media.PlaybackParams());
        t.setPlaybackParams(new android.media.PlaybackParams().setSpeed(1f));
        t.setPlaybackParams(new android.media.PlaybackParams().setPitch(1f));
        String fast;
        try {
            t.setPlaybackParams(new android.media.PlaybackParams().setSpeed(2f));
            fast = "ok";
        } catch (IllegalArgumentException e) {
            fast = "IAE";
        }
        float speed = t.getPlaybackParams().getSpeed();
        t.release();
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0);
        boolean muted = am.isStreamMute(AudioManager.STREAM_MUSIC);
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0);
        Log.d(TAG, "platform drm=" + drm + "," + android.media.MediaDrm.isCryptoSchemeSupported(
                widevine) + " effect=" + effect + " dpBands=" + dp.getPreEqBandCount()
                + " metricsId=" + sid.length() + " recorder=" + prepare + " muxer=" + muxer
                + " camcorder=" + android.media.CamcorderProfile.hasProfile(0,
                        android.media.CamcorderProfile.QUALITY_HIGH)
                + " route=" + sys.getSelectedRoutes().get(0).getType() + ","
                + sys.getRoutingSessionInfo().getSelectedRoutes().size() + " offload=" + offload
                + " fast=" + fast + " speed=" + speed + " mute=" + muted + ","
                + am.isStreamMute(AudioManager.STREAM_MUSIC) + " vibrate="
                + am.shouldVibrate(AudioManager.VIBRATE_TYPE_RINGER) + " profiles="
                + am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)[0].getAudioProfiles().size());
    }

    // ---- AudioRecord (RECORD_AUDIO: Allow privately by default, so silence) ----

    private static boolean allZero(short[] a, int n) {
        for (int i = 0; i < n; i++) {
            if (a[i] != 0) {
                return false;
            }
        }
        return true;
    }

    private void record() throws Exception {
        int rate = 16000;
        int min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT);
        int bad = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_8BIT);
        AudioRecord rec = new AudioRecord(MediaRecorder.AudioSource.MIC, rate,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 2);
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        android.media.AudioDeviceInfo[] inputs = am.getDevices(AudioManager.GET_DEVICES_INPUTS);
        Log.d(TAG, "record minBuffer ok=" + (min > 0) + " bad=" + bad + " state="
                + rec.getState() + " recState=" + rec.getRecordingState() + " routed="
                + rec.getRoutedDevice().getType() + " inputs=" + inputs.length + ":"
                + inputs[0].getType() + " session>0=" + (rec.getAudioSessionId() > 0)
                + " feature=" + getPackageManager().hasSystemFeature(
                        android.content.pm.PackageManager.FEATURE_MICROPHONE));

        // Blocking reads of 0.5 s take 0.5 s and give zeros.
        short[] pcm = new short[rate / 2];
        final java.util.List<android.media.AudioRecordingConfiguration>[] seen =
                new java.util.List[1];
        rec.registerAudioRecordingCallback(Runnable::run,
                new AudioManager.AudioRecordingCallback() {
                    @Override
                    public void onRecordingConfigChanged(
                            java.util.List<android.media.AudioRecordingConfiguration> c) {
                        seen[0] = c;
                    }
                });
        rec.startRecording();
        java.util.List<android.media.AudioRecordingConfiguration> active =
                am.getActiveRecordingConfigurations();
        android.media.AudioRecordingConfiguration own = rec.getActiveRecordingConfiguration();
        long t0 = SystemClock.elapsedRealtime();
        int n = rec.read(pcm, 0, pcm.length);
        long ms = SystemClock.elapsedRealtime() - t0;
        java.util.Arrays.fill(pcm, (short) 1);
        int nb = rec.read(pcm, 0, pcm.length, AudioRecord.READ_NON_BLOCKING);
        android.media.AudioTimestamp ts = new android.media.AudioTimestamp();
        int tsr = rec.getTimestamp(ts, android.media.AudioTimestamp.TIMEBASE_MONOTONIC);
        Log.d(TAG, "record read=" + n + " paced=" + (ms >= 450 && ms < 1000) + " zeros="
                + allZero(pcm, Math.max(0, nb)) + " nonblocking<buffer=" + (nb >= 0 && nb < min)
                + " recState=" + rec.getRecordingState() + " timestamp=" + tsr + " tsFrames="
                + near(ts.framePosition, rate / 2.0, 0.3) + " floatRead="
                + rec.read(new float[4], 0, 4, AudioRecord.READ_BLOCKING) + " badMode="
                + rec.read(pcm, 0, 4, 7));
        Log.d("AudioPerf", "record 0.5 s blocking read " + ms + " ms");
        rec.stop();
        Log.d(TAG, "record configs active=" + active.size() + " source="
                + active.get(0).getClientAudioSource() + " silenced="
                + active.get(0).isClientSilenced() + " own=" + active.get(0).equals(own)
                + " rate=" + own.getClientFormat().getSampleRate() + " callback=" + seen[0].size()
                + " afterStop=" + am.getActiveRecordingConfigurations().size() + ","
                + rec.getActiveRecordingConfiguration());
        Log.d(TAG, "record stopped recState=" + rec.getRecordingState() + " read="
                + rec.read(pcm, 0, pcm.length) + " timestamp="
                + rec.getTimestamp(ts, android.media.AudioTimestamp.TIMEBASE_MONOTONIC));
        rec.release();
        Log.d(TAG, "record released state=" + rec.getState() + " read="
                + rec.read(pcm, 0, pcm.length));

        // Float stereo from the Builder: float[], bytes and a direct buffer.
        AudioRecord f = new AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(44100)
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build())
                .build();
        f.startRecording();
        float[] floats = new float[4410 * 2];
        java.util.Arrays.fill(floats, 1f);
        int fn = f.read(floats, 0, floats.length, AudioRecord.READ_BLOCKING);
        boolean fzero = true;
        for (float v : floats) {
            fzero &= v == 0f;
        }
        ByteBuffer direct = ByteBuffer.allocateDirect(800);
        int dn = f.read(direct, 800);
        Log.d(TAG, "record float channels=" + f.getChannelCount() + " rate=" + f.getSampleRate()
                + " format=" + f.getAudioFormat() + " frames=" + f.getBufferSizeInFrames()
                + " read=" + fn + " zeros=" + fzero + " direct=" + dn + " pos="
                + direct.position() + " shortRead=" + f.read(new short[4], 0, 4)
                + " sensitive=" + f.isPrivacySensitive());
        f.release();
        try {
            new AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, 3);
            Log.d(TAG, "record odd buffer accepted");
        } catch (IllegalArgumentException e) {
            Log.d(TAG, "record odd buffer rejected");
        }
    }

    /** RECORD_AUDIO denied: the recorder stays uninitialized, as on Android. */
    private void recordDenied() {
        AudioRecord rec = new AudioRecord(MediaRecorder.AudioSource.MIC, 16000,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, 3200);
        String start;
        try {
            rec.startRecording();
            start = "started";
        } catch (IllegalStateException e) {
            start = "IllegalStateException";
        }
        Log.d(TAG, "record denied check=" + checkSelfPermission(
                android.Manifest.permission.RECORD_AUDIO) + " state=" + rec.getState()
                + " read=" + rec.read(new short[16], 0, 16) + " start=" + start);
        rec.release();
    }

    /**
     * RECORD_AUDIO allowed, on a private PipeWire whose default source is a test tone: waits
     * (up to 20 s, while the test links the capture) for non-zero samples.
     */
    private void recordLive() {
        AudioRecord rec = new AudioRecord(MediaRecorder.AudioSource.MIC, 48000,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, 9600);
        rec.startRecording();
        Log.d(TAG, "record live started state=" + rec.getState());
        short[] pcm = new short[960];
        long frames = 0;
        boolean sound = false;
        long t0 = SystemClock.elapsedRealtime();
        while (!sound && SystemClock.elapsedRealtime() - t0 < 20000) {
            int n = rec.read(pcm, 0, pcm.length, AudioRecord.READ_NON_BLOCKING);
            frames += Math.max(0, n);
            sound = n > 0 && !allZero(pcm, n);
            if (n == 0) {
                SystemClock.sleep(5);
            }
        }
        // Once linked, 0.2 s of blocking reads arrive in about 0.2 s (unlinked, they would
        // wait forever, as on a device with no input).
        long t1 = SystemClock.elapsedRealtime();
        int got = 0;
        for (int i = 0; sound && i < 10; i++) {
            got += rec.read(pcm, 0, pcm.length);
        }
        long ms = SystemClock.elapsedRealtime() - t1;
        Log.d(TAG, "record live sound=" + sound + " frames>0=" + (frames > 0) + " read=" + got
                + " paced=" + (ms > 100 && ms < 600));
        Log.d("AudioPerf", "record live 0.2 s blocking read " + ms + " ms");
        rec.stop();
        rec.release();
    }

    /**
     * Instagram's camera recorder, call for call: a CAMCORDER recorder at 44.1 kHz mono made
     * and started on a HandlerThread, ten minimum buffers, then blocking 4096-byte reads into
     * a byte[] (the AAC encoder's input size) of 1 s of audio. Nothing links the capture, so
     * it gets no input: the reads return silence paced in real time instead of blocking.
     */
    private void recordCamcorder() throws Exception {
        android.os.HandlerThread thread = new android.os.HandlerThread("AudioRecordingThread");
        thread.start();
        final String[] result = {"record camcorder read blocked"};
        final CountDownLatch done = new CountDownLatch(1);
        new android.os.Handler(thread.getLooper()).post(() -> {
            int min = AudioRecord.getMinBufferSize(44100, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);
            AudioRecord rec = new AudioRecord(MediaRecorder.AudioSource.CAMCORDER, 44100,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    Math.min(min * 10, 409600));
            int state = rec.getState();
            rec.startRecording();
            int recState = rec.getRecordingState();
            byte[] pcm = new byte[4096];
            int got = 0;
            boolean sound = false;
            long t0 = SystemClock.elapsedRealtime();
            while (got < 88200) {
                int n = rec.read(pcm, 0, Math.min(pcm.length, 88200 - got));
                if (n <= 0) {
                    break;
                }
                got += n;
                for (int i = 0; i < n && !sound; i++) {
                    sound = pcm[i] != 0;
                }
            }
            long ms = SystemClock.elapsedRealtime() - t0;
            result[0] = "record camcorder state=" + state + " recState=" + recState + " read="
                    + got + " sound=" + sound + " paced=" + (ms > 700 && ms < 2500);
            Log.d("AudioPerf", "record camcorder 1 s of blocking reads " + ms + " ms");
            rec.stop();
            rec.release();
            done.countDown();
        });
        done.await(20, TimeUnit.SECONDS);
        Log.d(TAG, result[0]);
        thread.quit();
    }
}
