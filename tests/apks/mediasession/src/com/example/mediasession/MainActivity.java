package com.example.mediasession;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.util.Log;

/**
 * Plays nothing, but keeps an active media session in step with the transport controls it
 * receives (from the desktop, over MPRIS), logging each as {@code D/MediaSession: <control>}.
 * Stop releases the session and finishes.
 */
public class MainActivity extends Activity {
    static final String TAG = "MediaSession";
    private static final long ACTIONS = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
            | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
            | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_STOP;

    private MediaSession mSession;
    private long mPosition = 5000;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mSession = new MediaSession(this, TAG);
        mSession.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                log("play");
                setState(PlaybackState.STATE_PLAYING);
            }
            @Override
            public void onPause() {
                log("pause");
                setState(PlaybackState.STATE_PAUSED);
            }
            @Override
            public void onSkipToNext() {
                log("next");
                mPosition = 0;
                setTrack("Second Song", 60000);
            }
            @Override
            public void onSeekTo(long pos) {
                log("seek " + pos);
                mPosition = pos;
                setState(PlaybackState.STATE_PAUSED);
            }
            @Override
            public void onStop() {
                log("stop");
                mSession.release();
                finish();
            }
        });
        setTrack("First Song", 120000);
        setState(PlaybackState.STATE_PLAYING);
        mSession.setActive(true);
        MediaController controller = mSession.getController();
        Log.d(TAG, "active title=" + controller.getMetadata().getString(MediaMetadata.METADATA_KEY_TITLE)
                + " state=" + controller.getPlaybackState().getState());
    }

    private void log(String control) {
        Log.d(TAG, control + " from=" + mSession.getCurrentControllerInfo().getPackageName());
    }

    private void setTrack(String title, long duration) {
        Bitmap art = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        art.eraseColor(title.startsWith("First") ? Color.RED : Color.BLUE);
        mSession.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, title)
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "Artist")
                .putString(MediaMetadata.METADATA_KEY_ALBUM, "Album")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, duration)
                .putBitmap(MediaMetadata.METADATA_KEY_ART, art)
                .build());
    }

    private void setState(int state) {
        mSession.setPlaybackState(new PlaybackState.Builder()
                .setActions(ACTIONS)
                .setState(state, mPosition, 1f)
                .build());
    }
}
