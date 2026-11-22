package android.media.session;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.Rating;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcel;
import android.os.ResultReceiver;
import android.view.KeyEvent;
import java.util.List;

/**
 * Controls a {@link MediaSession} of this process: reads its state directly and calls its
 * callback on the session's handler, with this app as the calling controller.
 */
public final class MediaController {
    private final Context mContext;
    private final MediaSession.Token mToken;
    private final MediaSession mSession;
    private final TransportControls mTransportControls = new TransportControls();

    public MediaController(Context p0, MediaSession.Token p1) {
        if (p0 == null) throw new IllegalArgumentException("context shouldn't be null");
        if (p1 == null) throw new IllegalArgumentException("token shouldn't be null");
        mContext = p0;
        mToken = p1;
        mSession = p1.mSession;
    }
    public void adjustVolume(int p0, int p1) {
        AudioManager am = mContext.getSystemService(AudioManager.class);
        if (am != null) am.adjustStreamVolume(AudioManager.STREAM_MUSIC, p0, p1);
    }
    public boolean dispatchMediaButtonEvent(KeyEvent p0) {
        if (p0 == null) throw new IllegalArgumentException("KeyEvent may not be null");
        switch (p0.getKeyCode()) {
            case KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                    KeyEvent.KEYCODE_MUTE, KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_STOP,
                    KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND,
                    KeyEvent.KEYCODE_MEDIA_RECORD, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
            }
            default -> {
                return false;
            }
        }
        Intent intent = new Intent(Intent.ACTION_MEDIA_BUTTON).putExtra(Intent.EXTRA_KEY_EVENT, p0);
        dispatch(c -> c.onMediaButtonEvent(intent));
        return true;
    }
    public Bundle getExtras() {
        return mSession.mExtras;
    }
    public long getFlags() {
        return mSession.mFlags;
    }
    public MediaMetadata getMetadata() {
        return mSession.mMetadata;
    }
    public String getPackageName() {
        return mSession.mContext.getPackageName();
    }
    public PlaybackInfo getPlaybackInfo() {
        AudioAttributes attributes = mSession.mAudioAttributes;
        if (attributes == null) {
            attributes = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build();
        }
        AudioManager am = mContext.getSystemService(AudioManager.class);
        int max = am == null ? 15 : am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int current = am == null ? max : am.getStreamVolume(AudioManager.STREAM_MUSIC);
        return new PlaybackInfo(attributes, max, current);
    }
    public PlaybackState getPlaybackState() {
        return mSession.mPlaybackState;
    }
    public List<MediaSession.QueueItem> getQueue() {
        return mSession.mQueue;
    }
    public CharSequence getQueueTitle() {
        return mSession.mQueueTitle;
    }
    public int getRatingType() {
        return mSession.mRatingType;
    }
    public PendingIntent getSessionActivity() {
        return mSession.mSessionActivity;
    }
    public Bundle getSessionInfo() {
        return mSession.mSessionInfo == null ? new Bundle() : new Bundle(mSession.mSessionInfo);
    }
    public MediaSession.Token getSessionToken() {
        return mToken;
    }
    public String getTag() {
        return mSession.mTag;
    }
    public TransportControls getTransportControls() {
        return mTransportControls;
    }
    public void registerCallback(Callback p0) {
        registerCallback(p0, null);
    }
    public void registerCallback(Callback p0, Handler p1) {
        if (p0 == null) throw new IllegalArgumentException("callback must not be null");
        if (p1 == null) {
            Looper looper = Looper.myLooper();
            p1 = new Handler(looper != null ? looper : Looper.getMainLooper());
        }
        mSession.addControllerCallback(p0, p1);
    }
    public void sendCommand(String p0, Bundle p1, ResultReceiver p2) {
        if (p0 == null || p0.isEmpty()) throw new IllegalArgumentException("command cannot be null or empty");
        dispatch(c -> c.onCommand(p0, p1, p2));
    }
    public void setVolumeTo(int p0, int p1) {
        AudioManager am = mContext.getSystemService(AudioManager.class);
        if (am != null) am.setStreamVolume(AudioManager.STREAM_MUSIC, p0, p1);
    }
    public void unregisterCallback(Callback p0) {
        if (p0 == null) throw new IllegalArgumentException("callback must not be null");
        mSession.removeControllerCallback(p0);
    }

    private void dispatch(java.util.function.Consumer<MediaSession.Callback> action) {
        mSession.dispatch(MediaSession.callerInfo(mContext), action);
    }

    public abstract static class Callback {
        public Callback() {
        }
        public void onAudioInfoChanged(PlaybackInfo p0) {
        }
        public void onExtrasChanged(Bundle p0) {
        }
        public void onMetadataChanged(MediaMetadata p0) {
        }
        public void onPlaybackStateChanged(PlaybackState p0) {
        }
        public void onQueueChanged(List<MediaSession.QueueItem> p0) {
        }
        public void onQueueTitleChanged(CharSequence p0) {
        }
        public void onSessionDestroyed() {
        }
        public void onSessionEvent(String p0, Bundle p1) {
        }
    }

    /** Local playback only: the session's attributes and the music stream's volume. */
    public static final class PlaybackInfo implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<PlaybackInfo> CREATOR = new android.os.Parcelable.Creator<PlaybackInfo>() {
            @Override
            public PlaybackInfo createFromParcel(Parcel p) {
                return new PlaybackInfo(p.readParcelable(null, AudioAttributes.class), p.readInt(), p.readInt());
            }
            @Override
            public PlaybackInfo[] newArray(int size) {
                return new PlaybackInfo[size];
            }
        };
        public static final int PLAYBACK_TYPE_LOCAL = 1;
        public static final int PLAYBACK_TYPE_REMOTE = 2;
        private final AudioAttributes mAudioAttributes;
        private final int mMaxVolume;
        private final int mCurrentVolume;

        PlaybackInfo() {
            this(null, 0, 0);
        }
        PlaybackInfo(AudioAttributes attributes, int max, int current) {
            mAudioAttributes = attributes;
            mMaxVolume = max;
            mCurrentVolume = current;
        }
        public int describeContents() {
            return 0;
        }
        public AudioAttributes getAudioAttributes() {
            return mAudioAttributes;
        }
        public int getCurrentVolume() {
            return mCurrentVolume;
        }
        public int getMaxVolume() {
            return mMaxVolume;
        }
        public int getPlaybackType() {
            return PLAYBACK_TYPE_LOCAL;
        }
        public int getVolumeControl() {
            return android.media.VolumeProvider.VOLUME_CONTROL_ABSOLUTE;
        }
        public String getVolumeControlId() {
            return null;
        }
        public void writeToParcel(Parcel p0, int p1) {
            p0.writeParcelable(mAudioAttributes, p1);
            p0.writeInt(mMaxVolume);
            p0.writeInt(mCurrentVolume);
        }
    }

    public final class TransportControls {
        TransportControls() {
        }
        public void fastForward() {
            dispatch(MediaSession.Callback::onFastForward);
        }
        public void pause() {
            dispatch(MediaSession.Callback::onPause);
        }
        public void play() {
            dispatch(MediaSession.Callback::onPlay);
        }
        public void playFromMediaId(String p0, Bundle p1) {
            if (p0 == null || p0.isEmpty()) throw new IllegalArgumentException("You must specify a non-empty String for playFromMediaId.");
            dispatch(c -> c.onPlayFromMediaId(p0, p1));
        }
        public void playFromSearch(String p0, Bundle p1) {
            String query = p0 == null ? "" : p0;
            dispatch(c -> c.onPlayFromSearch(query, p1));
        }
        public void playFromUri(Uri p0, Bundle p1) {
            if (p0 == null || Uri.EMPTY.equals(p0)) throw new IllegalArgumentException("You must specify a non-empty Uri for playFromUri.");
            dispatch(c -> c.onPlayFromUri(p0, p1));
        }
        public void prepare() {
            dispatch(MediaSession.Callback::onPrepare);
        }
        public void prepareFromMediaId(String p0, Bundle p1) {
            if (p0 == null || p0.isEmpty()) throw new IllegalArgumentException("You must specify a non-empty String for prepareFromMediaId.");
            dispatch(c -> c.onPrepareFromMediaId(p0, p1));
        }
        public void prepareFromSearch(String p0, Bundle p1) {
            String query = p0 == null ? "" : p0;
            dispatch(c -> c.onPrepareFromSearch(query, p1));
        }
        public void prepareFromUri(Uri p0, Bundle p1) {
            if (p0 == null || Uri.EMPTY.equals(p0)) throw new IllegalArgumentException("You must specify a non-empty Uri for prepareFromUri.");
            dispatch(c -> c.onPrepareFromUri(p0, p1));
        }
        public void rewind() {
            dispatch(MediaSession.Callback::onRewind);
        }
        public void seekTo(long p0) {
            dispatch(c -> c.onSeekTo(p0));
        }
        public void sendCustomAction(PlaybackState.CustomAction p0, Bundle p1) {
            if (p0 == null) throw new IllegalArgumentException("CustomAction cannot be null.");
            sendCustomAction(p0.getAction(), p1);
        }
        public void sendCustomAction(String p0, Bundle p1) {
            if (p0 == null || p0.isEmpty()) throw new IllegalArgumentException("CustomAction cannot be null.");
            dispatch(c -> c.onCustomAction(p0, p1));
        }
        public void setPlaybackSpeed(float p0) {
            if (p0 == 0.0f) throw new IllegalArgumentException("speed must not be zero");
            dispatch(c -> c.onSetPlaybackSpeed(p0));
        }
        public void setRating(Rating p0) {
            dispatch(c -> c.onSetRating(p0));
        }
        public void skipToNext() {
            dispatch(MediaSession.Callback::onSkipToNext);
        }
        public void skipToPrevious() {
            dispatch(MediaSession.Callback::onSkipToPrevious);
        }
        public void skipToQueueItem(long p0) {
            dispatch(c -> c.onSkipToQueueItem(p0));
        }
        public void stop() {
            dispatch(MediaSession.Callback::onStop);
        }
    }
}
