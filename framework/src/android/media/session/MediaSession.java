package android.media.session;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.Rating;
import android.media.VolumeProvider;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcel;
import android.os.Process;
import android.os.ResultReceiver;
import android.view.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * A media session living in the app process, with no system session service. Its controllers
 * (in this process) read its state directly and call its {@link Callback} on its handler.
 *
 * <p>The desktop sees the active session as an MPRIS player ({@link droiduin.media.Mpris}):
 * state and metadata changes are exported, and desktop media keys and shell controls arrive as
 * callback calls. Media button intents and the media button receiver are stored only.
 */
public final class MediaSession {
    @Deprecated public static final int FLAG_HANDLES_MEDIA_BUTTONS = 1;
    @Deprecated public static final int FLAG_HANDLES_TRANSPORT_CONTROLS = 2;

    final Context mContext;
    final String mTag;
    final Bundle mSessionInfo;
    private final Token mToken;
    private final MediaController mController;
    private final Object mLock = new Object();

    private Callback mCallback;
    private Handler mHandler;
    /** The controller whose call is being delivered, on the callback's thread. */
    private MediaSessionManager.RemoteUserInfo mCurrentController;
    private final ArrayList<MediaController.Callback> mControllerCallbacks = new ArrayList<>();
    private final ArrayList<Handler> mControllerHandlers = new ArrayList<>();

    volatile MediaMetadata mMetadata;
    volatile PlaybackState mPlaybackState;
    volatile List<QueueItem> mQueue;
    volatile CharSequence mQueueTitle;
    volatile Bundle mExtras;
    volatile long mFlags;
    volatile int mRatingType = Rating.RATING_NONE;
    volatile PendingIntent mSessionActivity;
    volatile AudioAttributes mAudioAttributes;
    volatile boolean mActive;
    volatile boolean mReleased;

    public MediaSession(Context p0, String p1) {
        this(p0, p1, null);
    }
    public MediaSession(Context p0, String p1, Bundle p2) {
        if (p0 == null) throw new IllegalArgumentException("context cannot be null.");
        if (p1 == null || p1.isEmpty()) throw new IllegalArgumentException("tag cannot be null or empty");
        mContext = p0;
        mTag = p1;
        mSessionInfo = p2 == null ? null : new Bundle(p2);
        mToken = new Token(this);
        mController = new MediaController(p0, mToken);
    }
    public MediaController getController() {
        return mController;
    }
    public MediaSessionManager.RemoteUserInfo getCurrentControllerInfo() {
        synchronized (mLock) {
            if (mCurrentController == null) {
                throw new IllegalStateException("This should be called inside of MediaSession.Callback methods");
            }
            return mCurrentController;
        }
    }
    public Token getSessionToken() {
        return mToken;
    }
    public boolean isActive() {
        return mActive;
    }
    public void release() {
        if (mReleased) return;
        mReleased = true;
        mActive = false;
        droiduin.media.Mpris.withdraw(this);
        droiduin.media.Playback.sessionChanged(this, true);
        notifyControllers(MediaController.Callback::onSessionDestroyed);
        synchronized (mLock) {
            mControllerCallbacks.clear();
            mControllerHandlers.clear();
            mCallback = null;
        }
    }
    public void sendSessionEvent(String p0, Bundle p1) {
        if (p0 == null || p0.isEmpty()) throw new IllegalArgumentException("event cannot be null or empty");
        notifyControllers(c -> c.onSessionEvent(p0, p1));
    }
    public void setActive(boolean p0) {
        if (mReleased || mActive == p0) return;
        mActive = p0;
        if (p0) {
            droiduin.media.Mpris.publish(this);
        } else {
            droiduin.media.Mpris.withdraw(this);
        }
        droiduin.media.Playback.sessionChanged(this, false);
    }
    public void setCallback(Callback p0) {
        setCallback(p0, null);
    }
    public void setCallback(Callback p0, Handler p1) {
        synchronized (mLock) {
            if (mCallback != null) mCallback.mSession = null;
            if (p0 == null) {
                mCallback = null;
                mHandler = null;
                return;
            }
            if (p1 == null) {
                Looper looper = Looper.myLooper();
                p1 = new Handler(looper != null ? looper : Looper.getMainLooper());
            }
            p0.mSession = this;
            mCallback = p0;
            mHandler = p1;
        }
    }
    public void setExtras(Bundle p0) {
        mExtras = p0;
        notifyControllers(c -> c.onExtrasChanged(p0));
    }
    public void setFlags(int p0) {
        mFlags = p0;
    }
    public void setMediaButtonBroadcastReceiver(ComponentName p0) {
    }
    @Deprecated public void setMediaButtonReceiver(PendingIntent p0) {
    }
    public void setMetadata(MediaMetadata p0) {
        mMetadata = p0;
        droiduin.media.Mpris.changed(this);
        notifyControllers(c -> c.onMetadataChanged(p0));
    }
    public void setPlaybackState(PlaybackState p0) {
        mPlaybackState = p0;
        droiduin.media.Mpris.changed(this);
        droiduin.media.Playback.sessionChanged(this, mReleased);
        notifyControllers(c -> c.onPlaybackStateChanged(p0));
    }
    public void setPlaybackToLocal(AudioAttributes p0) {
        if (p0 == null) throw new IllegalArgumentException("Attributes cannot be null for local playback.");
        mAudioAttributes = p0;
    }
    public void setPlaybackToRemote(VolumeProvider p0) {
        if (p0 == null) throw new IllegalArgumentException("volumeProvider may not be null!");
    }
    public void setQueue(List<QueueItem> p0) {
        List<QueueItem> queue = p0 == null ? null : new ArrayList<>(p0);
        mQueue = queue;
        notifyControllers(c -> c.onQueueChanged(queue));
    }
    public void setQueueTitle(CharSequence p0) {
        mQueueTitle = p0;
        notifyControllers(c -> c.onQueueTitleChanged(p0));
    }
    public void setRatingType(int p0) {
        mRatingType = p0;
    }
    public void setSessionActivity(PendingIntent p0) {
        mSessionActivity = p0;
        droiduin.media.Mpris.changed(this);
    }

    /** The playback state now, or null. */
    @droiduin.Internal
    public PlaybackState playbackState() {
        return mPlaybackState;
    }

    /** The metadata now, or null. */
    @droiduin.Internal
    public MediaMetadata metadata() {
        return mMetadata;
    }

    /** The session activity, or null. */
    @droiduin.Internal
    public PendingIntent sessionActivity() {
        return mSessionActivity;
    }

    /** The package of the app that owns this session. */
    @droiduin.Internal
    public String packageName() {
        return mContext.getPackageName();
    }

    /** The context the session was created with. */
    @droiduin.Internal
    public Context context() {
        return mContext;
    }

    /**
     * Runs {@code action} on the callback's handler, with {@code from} as the current controller
     * while it runs. Does nothing without a callback.
     */
    @droiduin.Internal
    public void dispatch(MediaSessionManager.RemoteUserInfo from, Consumer<Callback> action) {
        Callback callback;
        Handler handler;
        synchronized (mLock) {
            callback = mCallback;
            handler = mHandler;
        }
        if (callback == null || mReleased) return;
        handler.post(() -> {
            synchronized (mLock) {
                if (mCallback != callback) return;
                mCurrentController = from;
            }
            try {
                action.accept(callback);
            } finally {
                synchronized (mLock) {
                    mCurrentController = null;
                }
            }
        });
    }

    void addControllerCallback(MediaController.Callback callback, Handler handler) {
        synchronized (mLock) {
            if (mReleased || mControllerCallbacks.contains(callback)) return;
            mControllerCallbacks.add(callback);
            mControllerHandlers.add(handler);
        }
    }

    void removeControllerCallback(MediaController.Callback callback) {
        synchronized (mLock) {
            int i = mControllerCallbacks.indexOf(callback);
            if (i >= 0) {
                mControllerCallbacks.remove(i);
                mControllerHandlers.remove(i);
            }
        }
    }

    private void notifyControllers(Consumer<MediaController.Callback> event) {
        MediaController.Callback[] callbacks;
        Handler[] handlers;
        synchronized (mLock) {
            callbacks = mControllerCallbacks.toArray(new MediaController.Callback[0]);
            handlers = mControllerHandlers.toArray(new Handler[0]);
        }
        for (int i = 0; i < callbacks.length; i++) {
            MediaController.Callback callback = callbacks[i];
            handlers[i].post(() -> event.accept(callback));
        }
    }

    public abstract static class Callback {
        /** The session this callback is set on, while it is. */
        MediaSession mSession;

        public Callback() {
        }
        public void onCommand(String p0, Bundle p1, ResultReceiver p2) {
        }
        public void onCustomAction(String p0, Bundle p1) {
        }
        public void onFastForward() {
        }
        /**
         * Maps a media key to the matching transport callback when the playback state allows
         * that action (single taps only: no double-tap-for-next).
         */
        public boolean onMediaButtonEvent(Intent p0) {
            MediaSession session = mSession;
            if (session == null || !Intent.ACTION_MEDIA_BUTTON.equals(p0.getAction())) return false;
            KeyEvent ke = p0.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent.class);
            if (ke == null || ke.getAction() != KeyEvent.ACTION_DOWN) return false;
            PlaybackState state = session.mPlaybackState;
            long actions = state == null ? 0 : state.getActions();
            switch (ke.getKeyCode()) {
                case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                case KeyEvent.KEYCODE_HEADSETHOOK:
                    boolean playing = state != null && state.getState() == PlaybackState.STATE_PLAYING;
                    if (playing && (actions & (PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE)) != 0) {
                        onPause();
                    } else if (!playing && (actions & (PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PLAY_PAUSE)) != 0) {
                        onPlay();
                    }
                    return true;
                case KeyEvent.KEYCODE_MEDIA_PLAY:
                    return run(actions, PlaybackState.ACTION_PLAY, this::onPlay);
                case KeyEvent.KEYCODE_MEDIA_PAUSE:
                    return run(actions, PlaybackState.ACTION_PAUSE, this::onPause);
                case KeyEvent.KEYCODE_MEDIA_NEXT:
                    return run(actions, PlaybackState.ACTION_SKIP_TO_NEXT, this::onSkipToNext);
                case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                    return run(actions, PlaybackState.ACTION_SKIP_TO_PREVIOUS, this::onSkipToPrevious);
                case KeyEvent.KEYCODE_MEDIA_STOP:
                    return run(actions, PlaybackState.ACTION_STOP, this::onStop);
                case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                    return run(actions, PlaybackState.ACTION_FAST_FORWARD, this::onFastForward);
                case KeyEvent.KEYCODE_MEDIA_REWIND:
                    return run(actions, PlaybackState.ACTION_REWIND, this::onRewind);
                default:
                    return false;
            }
        }
        private static boolean run(long actions, long action, Runnable callback) {
            if ((actions & action) == 0) return false;
            callback.run();
            return true;
        }
        public void onPause() {
        }
        public void onPlay() {
        }
        public void onPlayFromMediaId(String p0, Bundle p1) {
        }
        public void onPlayFromSearch(String p0, Bundle p1) {
        }
        public void onPlayFromUri(Uri p0, Bundle p1) {
        }
        public void onPrepare() {
        }
        public void onPrepareFromMediaId(String p0, Bundle p1) {
        }
        public void onPrepareFromSearch(String p0, Bundle p1) {
        }
        public void onPrepareFromUri(Uri p0, Bundle p1) {
        }
        public void onRewind() {
        }
        public void onSeekTo(long p0) {
        }
        public void onSetPlaybackSpeed(float p0) {
        }
        public void onSetRating(Rating p0) {
        }
        public void onSkipToNext() {
        }
        public void onSkipToPrevious() {
        }
        public void onSkipToQueueItem(long p0) {
        }
        public void onStop() {
        }
    }

    public static final class QueueItem implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<QueueItem> CREATOR = new android.os.Parcelable.Creator<QueueItem>() {
            @Override
            public QueueItem createFromParcel(Parcel p) {
                return new QueueItem(MediaDescription.CREATOR.createFromParcel(p), p.readLong());
            }
            @Override
            public QueueItem[] newArray(int size) {
                return new QueueItem[size];
            }
        };
        public static final int UNKNOWN_ID = -1;
        private final MediaDescription mDescription;
        private final long mId;

        public QueueItem(MediaDescription p0, long p1) {
            if (p0 == null) throw new IllegalArgumentException("Description cannot be null.");
            if (p1 == UNKNOWN_ID) throw new IllegalArgumentException("Id cannot be QueueItem.UNKNOWN_ID");
            mDescription = p0;
            mId = p1;
        }
        public int describeContents() {
            return 0;
        }
        public MediaDescription getDescription() {
            return mDescription;
        }
        public long getQueueId() {
            return mId;
        }
        public void writeToParcel(Parcel p0, int p1) {
            mDescription.writeToParcel(p0, p1);
            p0.writeLong(mId);
        }
        @Override
        public boolean equals(Object o) {
            return o instanceof QueueItem q && q.mId == mId && java.util.Objects.equals(q.mDescription, mDescription);
        }
        @Override
        public int hashCode() {
            return Long.hashCode(mId);
        }
        @Override
        public String toString() {
            return "MediaSession.QueueItem {Description=" + mDescription + ", Id=" + mId + " }";
        }
    }

    /**
     * Identifies a session. It parcels as a binder that refers back to the session, which is
     * enough while every parcel stays in this process.
     */
    public static final class Token implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<Token> CREATOR = new android.os.Parcelable.Creator<Token>() {
            @Override
            public Token createFromParcel(Parcel p) {
                return p.readStrongBinder() instanceof SessionBinder b ? b.session.mToken : null;
            }
            @Override
            public Token[] newArray(int size) {
                return new Token[size];
            }
        };
        final MediaSession mSession;
        private final SessionBinder mBinder;

        Token() {
            throw new UnsupportedOperationException();
        }
        Token(MediaSession session) {
            mSession = session;
            mBinder = new SessionBinder(session);
        }
        public int describeContents() {
            return 0;
        }
        public void writeToParcel(Parcel p0, int p1) {
            p0.writeStrongBinder(mBinder);
        }
        @Override
        public boolean equals(Object o) {
            return o instanceof Token t && t.mSession == mSession;
        }
        @Override
        public int hashCode() {
            return System.identityHashCode(mSession);
        }
    }

    private static final class SessionBinder extends Binder {
        final MediaSession session;

        SessionBinder(MediaSession session) {
            this.session = session;
        }
    }

    /** The calling identity of a controller in this process: this app. */
    static MediaSessionManager.RemoteUserInfo callerInfo(Context context) {
        return new MediaSessionManager.RemoteUserInfo(context.getPackageName(), Process.myPid(), Process.myUid());
    }
}
