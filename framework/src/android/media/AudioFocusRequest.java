package android.media;

/** Focus request values; the inert AudioManager grants every request. */
public final class AudioFocusRequest {
    private int mGain;
    private AudioAttributes mAttributes;
    private boolean mDelayed;
    private boolean mPauseWhenDucked;

    AudioFocusRequest() {
    }
    public boolean acceptsDelayedFocusGain() {
        return mDelayed;
    }
    public android.media.AudioAttributes getAudioAttributes() {
        return mAttributes;
    }
    public int getFocusGain() {
        return mGain;
    }
    public boolean willPauseWhenDucked() {
        return mPauseWhenDucked;
    }
    public static final class Builder {
        private int mGain;
        private AudioAttributes mAttributes;
        private boolean mDelayed;
        private boolean mPauseWhenDucked;

        public Builder(int p0) {
            mGain = p0;
        }
        public Builder(android.media.AudioFocusRequest p0) {
            mGain = p0.mGain;
            mAttributes = p0.mAttributes;
            mDelayed = p0.mDelayed;
            mPauseWhenDucked = p0.mPauseWhenDucked;
        }
        public android.media.AudioFocusRequest build() {
            AudioFocusRequest r = new AudioFocusRequest();
            r.mGain = mGain;
            r.mAttributes = mAttributes;
            r.mDelayed = mDelayed;
            r.mPauseWhenDucked = mPauseWhenDucked;
            return r;
        }
        public android.media.AudioFocusRequest.Builder setAcceptsDelayedFocusGain(boolean p0) {
            mDelayed = p0;
            return this;
        }
        public android.media.AudioFocusRequest.Builder setAudioAttributes(android.media.AudioAttributes p0) {
            mAttributes = p0;
            return this;
        }
        public android.media.AudioFocusRequest.Builder setFocusGain(int p0) {
            mGain = p0;
            return this;
        }
        public android.media.AudioFocusRequest.Builder setForceDucking(boolean p0) {
            return this;
        }
        public android.media.AudioFocusRequest.Builder setOnAudioFocusChangeListener(android.media.AudioManager.OnAudioFocusChangeListener p0) {
            // Focus is never lost, so the listener never runs.
            return this;
        }
        public android.media.AudioFocusRequest.Builder setOnAudioFocusChangeListener(android.media.AudioManager.OnAudioFocusChangeListener p0, android.os.Handler p1) {
            return this;
        }
        public android.media.AudioFocusRequest.Builder setWillPauseWhenDucked(boolean p0) {
            mPauseWhenDucked = p0;
            return this;
        }
    }
}
