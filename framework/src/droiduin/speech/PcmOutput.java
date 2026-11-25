package droiduin.speech;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;

/**
 * Plays the audio an engine returns, in the app's process through {@link AudioTrack}, so the
 * app's volume, pan and audio attributes apply and a stop silences it at once, as on a phone.
 * One per {@code TextToSpeech}; written from its player thread only, except {@link #cut},
 * which a stop calls from any thread.
 */
public final class PcmOutput {
    /** Frames per write: a cut is noticed within one. */
    private static final int CHUNK_FRAMES = 1024;

    private AudioTrack mTrack;
    private AudioAttributes mAttributes;
    private int mRate;
    private int mChannels;
    /** Frames written to the current track. */
    private long mWritten;
    /** The track was cut: the player makes a new one before writing again. */
    private volatile boolean mCut;

    /** Audio to follow is {@code rate} Hz, {@code channels} channels, for {@code attributes}. */
    public void format(int rate, int channels, AudioAttributes attributes) {
        if (mTrack != null && !mCut && rate == mRate && channels == mChannels
                && attributes.equals(mAttributes)) {
            return;
        }
        release();
        mCut = false;
        mRate = rate;
        mChannels = channels;
        mAttributes = attributes;
        int mask = channels == 1 ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO;
        AudioFormat format = new AudioFormat.Builder().setSampleRate(rate)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(mask).build();
        int size = Math.max(AudioTrack.getMinBufferSize(rate, mask,
                AudioFormat.ENCODING_PCM_16BIT), CHUNK_FRAMES * 2 * channels);
        mTrack = new AudioTrack(attributes, format, size, AudioTrack.MODE_STREAM,
                AudioManager.AUDIO_SESSION_ID_GENERATE);
        mWritten = 0;
    }

    /** Volume 0..1 and pan -1 (left) .. 1 (right), as {@code TextToSpeech}'s params. */
    public void volume(float volume, float pan) {
        if (mTrack == null) {
            return;
        }
        float left = volume;
        float right = volume;
        if (pan < 0) {
            right *= 1 + pan;
        } else if (pan > 0) {
            left *= 1 - pan;
        }
        mTrack.setStereoVolume(left, right);
    }

    /**
     * Plays {@code samples}, blocking while the track is full; stops early when cut. The
     * frames written to this track so far.
     */
    public long write(short[] samples) {
        if (mTrack == null || mCut) {
            return mWritten;
        }
        if (mTrack.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) {
            mTrack.play();
        }
        int step = CHUNK_FRAMES * mChannels;
        for (int at = 0; at < samples.length && !mCut; at += step) {
            int n = Math.min(step, samples.length - at);
            int wrote = mTrack.write(samples, at, n);
            if (wrote < 0) {
                break;
            }
            mWritten += wrote / mChannels;
        }
        return mWritten;
    }

    /** Waits until what was written has been heard, or the track is cut. */
    public void drain() {
        if (mTrack == null) {
            return;
        }
        long deadline = System.nanoTime()
                + (mWritten * 1_000_000_000L / Math.max(1, mRate)) + 1_000_000_000L;
        while (!mCut && (mTrack.getPlaybackHeadPosition() & 0xffffffffL) < mWritten
                && System.nanoTime() < deadline) {
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    /** Silences what is queued at once (a stop or flush), from any thread. */
    public void cut() {
        mCut = true;
        AudioTrack track = mTrack;
        if (track != null) {
            try {
                track.pause();
                track.flush();
            } catch (IllegalStateException e) {
                // Released meanwhile: nothing left to silence.
            }
        }
    }

    public void release() {
        if (mTrack != null) {
            mTrack.release();
            mTrack = null;
        }
    }
}
