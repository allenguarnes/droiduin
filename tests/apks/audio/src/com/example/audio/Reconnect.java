package com.example.audio;

import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.SystemClock;
import android.util.Log;

/**
 * {@code -J-Daudio.reconnect=1}: plays an AudioTrack for 10 s while tests/framework/audio.sh
 * restarts the PipeWire daemon under it, and opens a second track 5 s in (after the
 * restart). Writes never fail (AOSP restores tracks after the audio server died), and both
 * tracks play on the new daemon.
 */
final class Reconnect {
    private static final String TAG = "Audio";
    private static final int RATE = 48000;

    static void run() throws InterruptedException {
        AudioTrack a = track();
        a.play();
        byte[] chunk = new byte[RATE / 50 * 4]; // 20 ms of 16-bit stereo silence
        long start = SystemClock.uptimeMillis();
        Log.d(TAG, "reconnect playing");
        AudioTrack b = null;
        int errors = 0;
        int second = 0;
        while (SystemClock.uptimeMillis() - start < 10_000) {
            if (a.write(chunk, 0, chunk.length, AudioTrack.WRITE_NON_BLOCKING) < 0) {
                errors++;
            }
            if (b == null && SystemClock.uptimeMillis() - start >= 5_000) {
                b = track();
                b.play();
                second = b.write(chunk, 0, chunk.length, AudioTrack.WRITE_NON_BLOCKING);
            }
            Thread.sleep(20);
        }
        Log.d(TAG, "reconnect done errors=" + errors + " playing=" + a.getPlayState() + ","
                + b.getPlayState() + " second=" + second);
        a.release();
        b.release();
    }

    private static AudioTrack track() {
        int size = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT) * 4;
        return new AudioTrack(AudioManager.STREAM_MUSIC, RATE, AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT, size, AudioTrack.MODE_STREAM);
    }
}
