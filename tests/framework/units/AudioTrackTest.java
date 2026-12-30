import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import java.nio.ByteBuffer;

/**
 * android.media.AudioTrack: the minimum buffer is a phone's (80 ms). With the argument "writes"
 * (tests/framework/audio.sh, under `droiduin exec` on the null sink: writes need the natives),
 * writes larger than the track's buffer: a blocking one goes through whole while playing, and
 * fills the buffer and returns the short count while stopped or paused, as a non-blocking one.
 */
public class AudioTrackTest {
    static final int RATE = 44100;
    static final int STEREO = AudioFormat.CHANNEL_OUT_STEREO;
    /** TikTok's: the 40 ms buffer it once got, and a chunk it writes. */
    static final int BUFFER = 7056;
    static final int CHUNK = 12424;

    interface Writer {
        /** Writes {@link #CHUNK} bytes; returns the bytes accepted, or an error. */
        int write(AudioTrack track, int mode);
    }

    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    static void same(int got, int want, String what) {
        check(got == want, what + ": got " + got + ", want " + want);
    }

    static void minBuffer() {
        int s16 = AudioFormat.ENCODING_PCM_16BIT;
        same(AudioTrack.getMinBufferSize(RATE, STEREO, s16), 14112, "44.1 kHz stereo");
        same(AudioTrack.getMinBufferSize(48000, STEREO, s16), 15360, "48 kHz stereo");
        same(AudioTrack.getMinBufferSize(48000, STEREO, AudioFormat.ENCODING_PCM_FLOAT), 30720,
                "48 kHz stereo float");
        same(AudioTrack.getMinBufferSize(11025, STEREO, s16) % 4, 0, "whole frames");
        same(AudioTrack.getMinBufferSize(1, STEREO, s16), AudioTrack.ERROR_BAD_VALUE, "bad rate");
    }

    static void writes(String what, int encoding, Writer writer) throws Exception {
        AudioTrack track = new AudioTrack(AudioManager.STREAM_MUSIC, RATE, STEREO, encoding,
                BUFFER, AudioTrack.MODE_STREAM);
        int blocking = AudioTrack.WRITE_BLOCKING;
        int nonBlocking = AudioTrack.WRITE_NON_BLOCKING;
        same(writer.write(track, blocking), BUFFER, what + " stopped");
        same(writer.write(track, blocking), 0, what + " stopped, full");
        track.play();
        same(writer.write(track, blocking), CHUNK, what + " playing");
        same(writer.write(track, blocking), CHUNK, what + " playing again");
        track.pause();
        track.flush();
        same(writer.write(track, blocking), BUFFER, what + " paused");
        track.flush();
        same(writer.write(track, nonBlocking), BUFFER, what + " non-blocking");
        track.release();
    }

    static int buffer(AudioTrack track, ByteBuffer data, int mode) {
        int n = track.write(data, CHUNK, mode);
        same(data.position(), Math.max(n, 0), "buffer position");
        return n;
    }

    public static void main(String[] args) throws Exception {
        minBuffer();
        if (args.length > 0 && args[0].equals("writes")) {
            android.os.Looper.prepare();
            int s16 = AudioFormat.ENCODING_PCM_16BIT;
            writes("byte[]", s16, (t, m) -> t.write(new byte[CHUNK], 0, CHUNK, m));
            writes("short[]", s16, (t, m) -> t.write(new short[CHUNK / 2], 0, CHUNK / 2, m) * 2);
            writes("float[]", AudioFormat.ENCODING_PCM_FLOAT,
                    (t, m) -> t.write(new float[CHUNK / 4], 0, CHUNK / 4, m) * 4);
            writes("8-bit byte[]", AudioFormat.ENCODING_PCM_8BIT,
                    (t, m) -> t.write(new byte[CHUNK], 0, CHUNK, m));
            writes("direct buffer", s16, (t, m) -> buffer(t, ByteBuffer.allocateDirect(CHUNK), m));
            writes("heap buffer", s16, (t, m) -> buffer(t, ByteBuffer.allocate(CHUNK), m));
            System.out.println("ok: AudioTrackTest writes");
            return;
        }
        System.out.println("ok: AudioTrackTest");
    }
}
