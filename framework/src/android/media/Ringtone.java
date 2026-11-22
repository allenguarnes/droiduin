package android.media;

/**
 * A sound played through {@link MediaPlayer}. A default URI ({@code Settings.System.DEFAULT_*})
 * is resolved through {@link RingtoneManager#getActualDefaultRingtoneUri} when played; a sound
 * that is missing or fails to open plays as silence, as on Android.
 */
public class Ringtone {
    private static final String TAG = "Ringtone";

    private final android.content.Context mContext;
    private final android.net.Uri mUri;
    private AudioAttributes mAttributes = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
    private boolean mLooping;
    private float mVolume = 1f;
    private MediaPlayer mPlayer;

    Ringtone() {
        this(null, null);
    }
    Ringtone(android.content.Context context, android.net.Uri uri) {
        mContext = context;
        mUri = uri;
    }
    protected void finalize() {
        stop();
    }
    public android.media.AudioAttributes getAudioAttributes() {
        return mAttributes;
    }
    @Deprecated public int getStreamType() {
        return mAttributes.getVolumeControlStream();
    }
    public String getTitle(android.content.Context p0) {
        android.net.Uri actual = resolve();
        String name = actual == null ? null : actual.getLastPathSegment();
        if (name == null) {
            return "Silent";
        }
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }
    public float getVolume() {
        return mVolume;
    }
    public boolean isHapticGeneratorEnabled() {
        return false;
    }
    public boolean isLooping() {
        return mLooping;
    }
    public synchronized boolean isPlaying() {
        return mPlayer != null && mPlayer.isPlaying();
    }
    public synchronized void play() {
        stop();
        android.net.Uri actual = resolve();
        if (actual == null) {
            return;
        }
        MediaPlayer player = new MediaPlayer();
        try {
            player.setDataSource(mContext, actual);
            player.setAudioAttributes(mAttributes);
            player.setLooping(mLooping);
            player.setVolume(mVolume, mVolume);
            player.prepare();
            player.start();
            mPlayer = player;
        } catch (java.io.IOException | RuntimeException e) {
            android.util.Log.w(TAG, "cannot play " + actual + ": " + e);
            player.release();
        }
    }
    public void setAudioAttributes(android.media.AudioAttributes p0) throws java.lang.IllegalArgumentException {
        if (p0 == null) {
            throw new IllegalArgumentException("Invalid null AudioAttributes for Ringtone");
        }
        mAttributes = p0;
    }
    public boolean setHapticGeneratorEnabled(boolean p0) {
        return false;
    }
    public synchronized void setLooping(boolean p0) {
        mLooping = p0;
        if (mPlayer != null) {
            mPlayer.setLooping(p0);
        }
    }
    @Deprecated public void setStreamType(int p0) {
        setAudioAttributes(new AudioAttributes.Builder(mAttributes).setLegacyStreamType(p0).build());
    }
    public synchronized void setVolume(float p0) {
        mVolume = Math.max(0f, Math.min(p0, 1f));
        if (mPlayer != null) {
            mPlayer.setVolume(mVolume, mVolume);
        }
    }
    public synchronized void stop() {
        if (mPlayer != null) {
            mPlayer.release();
            mPlayer = null;
        }
    }

    private android.net.Uri resolve() {
        int type = RingtoneManager.getDefaultType(mUri);
        return type == -1 || mContext == null ? mUri : RingtoneManager.getActualDefaultRingtoneUri(mContext, type);
    }
}
