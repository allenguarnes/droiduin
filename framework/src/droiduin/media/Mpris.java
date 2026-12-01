package droiduin.media;

import android.app.PendingIntent;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Process;
import java.util.ArrayList;

/**
 * The app's active {@link MediaSession} as a desktop MPRIS player
 * ({@code org.mpris.MediaPlayer2.droiduin_<package>}, served by the natives on a bus thread).
 *
 * <p>Only one session per process is exported: the most recently activated one still active.
 * Every change to it hands the natives a full snapshot; they work out which properties changed.
 * Desktop controls come back through {@link #onCommand} and reach the session's callback on its
 * handler, with the system ({@code android}, uid 1000) as the calling controller, as media keys
 * do on Android.
 *
 * <p>Headless runs export nothing unless {@code DROIDUIN_MPRIS_BUS} names a bus.
 */
public final class Mpris {
    static {
        droiduin.Native.bind(Mpris.class);
    }

    private static final boolean ENABLED =
            !Boolean.getBoolean("droiduin.headless") || System.getenv("DROIDUIN_MPRIS_BUS") != null;
    /** Largest art edge sent, in pixels: enough for shell media widgets. */
    private static final int MAX_ART = 512;
    private static final MediaSessionManager.RemoteUserInfo DESKTOP =
            new MediaSessionManager.RemoteUserInfo("android", Process.myPid(), Process.SYSTEM_UID);

    /** Active sessions, most recently activated last. */
    private static final ArrayList<MediaSession> sActive = new ArrayList<>();
    private static MediaSession sExported;
    /** The art bitmap last sent, so an unchanged one is not encoded again. */
    private static Bitmap sArt;
    private static int sArtGeneration;

    private Mpris() {
    }

    public static synchronized void publish(MediaSession session) {
        sActive.remove(session);
        sActive.add(session);
        export(session);
    }

    public static synchronized void withdraw(MediaSession session) {
        sActive.remove(session);
        if (sExported != session) return;
        if (sActive.isEmpty()) {
            sExported = null;
            sArt = null;
            if (ENABLED) nWithdraw();
        } else {
            export(sActive.get(sActive.size() - 1));
        }
    }

    /** The most recently activated session, or null (AudioManager media key dispatch). */
    public static synchronized MediaSession current() {
        return sActive.isEmpty() ? null : sActive.get(sActive.size() - 1);
    }

    public static synchronized void changed(MediaSession session) {
        if (session == sExported) export(session);
    }

    private static void export(MediaSession session) {
        sExported = session;
        if (!ENABLED) return;
        PlaybackState state = session.playbackState();
        MediaMetadata metadata = session.metadata();
        String title = null, artist = null, album = null, mediaId = null, artUri = null;
        long durationMs = -1;
        Bitmap art = null;
        if (metadata != null) {
            title = text(metadata, MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
            artist = text(metadata, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST,
                    MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
            album = text(metadata, MediaMetadata.METADATA_KEY_ALBUM);
            mediaId = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID);
            artUri = text(metadata, MediaMetadata.METADATA_KEY_ART_URI, MediaMetadata.METADATA_KEY_ALBUM_ART_URI,
                    MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI);
            if (metadata.containsKey(MediaMetadata.METADATA_KEY_DURATION)) {
                durationMs = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION);
            }
            art = metadataArt(metadata);
        }
        if (art != null && art.isRecycled()) art = null;
        // A bitmap is cached to a file by the natives; otherwise only local or web art URIs.
        int artWidth = 0;
        int[] artPixels = null;
        String artDir = null;
        if (art != null && art != sArt) {
            sArtGeneration++;
            Bitmap scaled = art;
            int w = art.getWidth(), h = art.getHeight();
            if (Math.max(w, h) > MAX_ART) {
                float s = MAX_ART / (float) Math.max(w, h);
                scaled = Bitmap.createScaledBitmap(art, Math.max(1, Math.round(w * s)), Math.max(1, Math.round(h * s)), true);
                w = scaled.getWidth();
                h = scaled.getHeight();
            }
            artPixels = new int[w * h];
            scaled.readPixels(artPixels, 0, w, 0, 0, w, h);
            artWidth = w;
        }
        sArt = art;
        if (art != null) {
            // The desktop reads the file: the host path of the app's cache, not the path the
            // app sees (/data/user/0/<pkg>).
            artDir = new java.io.File(android.os.Environment.prefixDataDirectory(),
                    "data/" + session.context().getPackageName() + "/cache/mpris").getPath();
            artUri = null;
        } else if (artUri != null && !(artUri.startsWith("file:") || artUri.startsWith("http:")
                || artUri.startsWith("https:"))) {
            artUri = null;
        }
        PendingIntent activity = session.sessionActivity();
        nUpdate(session.packageName(), label(session),
                state == null ? PlaybackState.STATE_NONE : state.getState(),
                state == null ? 0 : state.getActions(),
                state == null ? 0 : state.getPosition(),
                state == null ? 0 : state.getLastPositionUpdateTime(),
                state == null ? 1f : state.getPlaybackSpeed(),
                activity != null,
                mediaId, title, artist, album, durationMs, artUri,
                art == null ? -1 : sArtGeneration, artDir, artWidth, artPixels);
    }

    private static Bitmap metadataArt(MediaMetadata metadata) {
        Bitmap art = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (art == null) art = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (art == null) art = metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        return art;
    }

    private static String text(MediaMetadata metadata, String... keys) {
        for (String key : keys) {
            CharSequence value = metadata.getText(key);
            if (value != null && value.length() > 0) return value.toString();
        }
        return null;
    }

    private static String label(MediaSession session) {
        try {
            android.content.Context c = session.context();
            return c.getApplicationInfo().loadLabel(c.getPackageManager()).toString();
        } catch (RuntimeException e) {
            return session.packageName();
        }
    }

    /**
     * A desktop control, from the bus thread: {@code Play}, {@code Pause}, {@code PlayPause},
     * {@code Stop}, {@code Next}, {@code Previous}, {@code SeekTo} (to {@code positionMs}) or
     * {@code Raise}. The natives have already checked the session allows it.
     */
    static void onCommand(String command, long positionMs) {
        MediaSession session;
        synchronized (Mpris.class) {
            session = sExported;
        }
        if (session == null) return;
        if (command.equals("Raise")) {
            PendingIntent activity = session.sessionActivity();
            if (activity != null) {
                try {
                    activity.send();
                } catch (PendingIntent.CanceledException e) {
                    // The app cancelled it: nothing to raise.
                }
            }
            return;
        }
        session.dispatch(DESKTOP, callback -> {
            switch (command) {
                case "Play" -> callback.onPlay();
                case "Pause" -> callback.onPause();
                case "PlayPause" -> {
                    PlaybackState state = session.playbackState();
                    if (state != null && state.getState() == PlaybackState.STATE_PLAYING) {
                        callback.onPause();
                    } else {
                        callback.onPlay();
                    }
                }
                case "Stop" -> callback.onStop();
                case "Next" -> callback.onSkipToNext();
                case "Previous" -> callback.onSkipToPrevious();
                case "SeekTo" -> callback.onSeekTo(positionMs);
                default -> android.util.Log.w("Mpris", "unknown command " + command);
            }
        });
    }

    /**
     * Exports a snapshot, replacing the last. {@code artGeneration} is -1 without art; with
     * {@code artPixels} (unpremultiplied ARGB rows {@code artWidth} wide) the natives write
     * them as a PNG under {@code artDir}, otherwise the art of that generation is unchanged.
     * {@code artUri} is used when there is no bitmap.
     */
    private static native void nUpdate(String packageName, String identity, int state, long actions,
            long positionMs, long updateTimeMs, float speed, boolean canRaise, String mediaId,
            String title, String artist, String album, long durationMs, String artUri,
            int artGeneration, String artDir, int artWidth, int[] artPixels);

    /** Drops the player name: no session is active. */
    private static native void nWithdraw();
}
