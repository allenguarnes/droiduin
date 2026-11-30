package droiduin.media;

import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import java.util.ArrayList;

/**
 * Whether the app plays media, in any of its processes: audible output from a streaming
 * player (AudioTrack, MediaPlayer, OpenSL ES, AAudio; not static AudioTracks or SoundPool, nor
 * silence), or an active {@link MediaSession} whose {@link PlaybackState#isActive} holds. A
 * hidden window of an app that plays keeps its Activities started
 * ({@code droiduin.app.ActivityTask}).
 */
public final class Playback {
    static {
        droiduin.Native.bind(Playback.class);
    }

    /** Media counts as playing while it was audible this recently (ms). */
    public static final long PLAYING_MS = 2000;

    /** This process's playing sessions. */
    private static final ArrayList<MediaSession> sPlaying = new ArrayList<>();

    private Playback() {
    }

    /** {@code session} changed its active flag or playback state, or was released. */
    public static void sessionChanged(MediaSession session, boolean released) {
        PlaybackState state = session.playbackState();
        boolean playing = !released && session.isActive() && state != null && state.isActive();
        synchronized (sPlaying) {
            boolean before = !sPlaying.isEmpty();
            sPlaying.remove(session);
            if (playing) {
                sPlaying.add(session);
            }
            if (before != !sPlaying.isEmpty()) {
                nSetSession(!before);
            }
        }
    }

    /** Whether the app plays media now. */
    public static boolean isPlaying() {
        return quietMillis() < PLAYING_MS;
    }

    /**
     * Milliseconds since the app last played media: 0 while a session plays,
     * {@link Long#MAX_VALUE} if nothing ever played.
     */
    public static long quietMillis() {
        return nQuietMillis();
    }

    private static native void nSetSession(boolean playing);

    private static native long nQuietMillis();
}
