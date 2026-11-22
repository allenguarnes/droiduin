package android.media;

public final class AudioAttributes implements android.os.Parcelable {
    public static final int ALLOW_CAPTURE_BY_ALL = 1;
    public static final int ALLOW_CAPTURE_BY_NONE = 3;
    public static final int ALLOW_CAPTURE_BY_SYSTEM = 2;
    public static final int CONTENT_TYPE_MOVIE = 3;
    public static final int CONTENT_TYPE_MUSIC = 2;
    public static final int CONTENT_TYPE_SONIFICATION = 4;
    public static final int CONTENT_TYPE_SPEECH = 1;
    public static final int CONTENT_TYPE_UNKNOWN = 0;
    public static final android.os.Parcelable.Creator<android.media.AudioAttributes> CREATOR = null;
    public static final int FLAG_AUDIBILITY_ENFORCED = 1;
    public static final int FLAG_HW_AV_SYNC = 16;
    @Deprecated public static final int FLAG_LOW_LATENCY = 256;
    public static final int SPATIALIZATION_BEHAVIOR_AUTO = 0;
    public static final int SPATIALIZATION_BEHAVIOR_NEVER = 1;
    public static final int USAGE_ALARM = 4;
    public static final int USAGE_ASSISTANCE_ACCESSIBILITY = 11;
    public static final int USAGE_ASSISTANCE_NAVIGATION_GUIDANCE = 12;
    public static final int USAGE_ASSISTANCE_SONIFICATION = 13;
    public static final int USAGE_ASSISTANT = 16;
    public static final int USAGE_GAME = 14;
    public static final int USAGE_MEDIA = 1;
    public static final int USAGE_NOTIFICATION = 5;
    @Deprecated public static final int USAGE_NOTIFICATION_COMMUNICATION_DELAYED = 9;
    @Deprecated public static final int USAGE_NOTIFICATION_COMMUNICATION_INSTANT = 8;
    @Deprecated public static final int USAGE_NOTIFICATION_COMMUNICATION_REQUEST = 7;
    public static final int USAGE_NOTIFICATION_EVENT = 10;
    public static final int USAGE_NOTIFICATION_RINGTONE = 6;
    public static final int USAGE_UNKNOWN = 0;
    public static final int USAGE_VOICE_COMMUNICATION = 2;
    public static final int USAGE_VOICE_COMMUNICATION_SIGNALLING = 3;
    private int mUsage = USAGE_UNKNOWN;
    private int mContentType = CONTENT_TYPE_UNKNOWN;
    private int mFlags;
    private int mCapturePolicy = ALLOW_CAPTURE_BY_ALL;
    private int mSpatialization = SPATIALIZATION_BEHAVIOR_AUTO;
    private boolean mSpatialized;
    private boolean mHapticsMuted = true;

    AudioAttributes() {
    }

    /** The `AudioManager.STREAM_*` volume stream these attributes play on (AOSP mapping). */
    static int toLegacyStreamType(AudioAttributes aa) {
        if (aa == null) {
            return AudioManager.STREAM_MUSIC;
        }
        switch (aa.mUsage) {
            case USAGE_ASSISTANCE_SONIFICATION:
                return AudioManager.STREAM_SYSTEM;
            case USAGE_VOICE_COMMUNICATION:
                return AudioManager.STREAM_VOICE_CALL;
            case USAGE_VOICE_COMMUNICATION_SIGNALLING:
                return AudioManager.STREAM_DTMF;
            case USAGE_ALARM:
                return AudioManager.STREAM_ALARM;
            case USAGE_NOTIFICATION_RINGTONE:
                return AudioManager.STREAM_RING;
            case USAGE_NOTIFICATION:
            case USAGE_NOTIFICATION_COMMUNICATION_REQUEST:
            case USAGE_NOTIFICATION_COMMUNICATION_INSTANT:
            case USAGE_NOTIFICATION_COMMUNICATION_DELAYED:
            case USAGE_NOTIFICATION_EVENT:
                return AudioManager.STREAM_NOTIFICATION;
            case USAGE_ASSISTANCE_ACCESSIBILITY:
                return AudioManager.STREAM_ACCESSIBILITY;
            default:
                return AudioManager.STREAM_MUSIC;
        }
    }

    public boolean areHapticChannelsMuted() {
        return mHapticsMuted;
    }
    public int describeContents() {
        return 0;
    }
    public int getAllowedCapturePolicy() {
        return mCapturePolicy;
    }
    public int getContentType() {
        return mContentType;
    }
    public int getFlags() {
        return mFlags;
    }
    public int getSpatializationBehavior() {
        return mSpatialization;
    }
    public int getUsage() {
        return mUsage;
    }
    public int getVolumeControlStream() {
        return toLegacyStreamType(this);
    }
    public boolean isContentSpatialized() {
        return mSpatialized;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.media.AudioAttributes#writeToParcel(android.os.Parcel,int)");
    }
    @Override
    public boolean equals(Object o) {
        if (!(o instanceof AudioAttributes)) {
            return false;
        }
        AudioAttributes a = (AudioAttributes) o;
        return mUsage == a.mUsage && mContentType == a.mContentType && mFlags == a.mFlags
                && mCapturePolicy == a.mCapturePolicy && mSpatialization == a.mSpatialization
                && mSpatialized == a.mSpatialized && mHapticsMuted == a.mHapticsMuted;
    }
    @Override
    public int hashCode() {
        return java.util.Objects.hash(mUsage, mContentType, mFlags, mCapturePolicy);
    }
    @Override
    public String toString() {
        return "AudioAttributes: usage=" + mUsage + " content=" + mContentType
                + " flags=0x" + Integer.toHexString(mFlags).toUpperCase(java.util.Locale.ROOT);
    }
    public static class Builder {
        private final AudioAttributes mAttr = new AudioAttributes();

        public Builder() {
        }
        public Builder(android.media.AudioAttributes p0) {
            mAttr.mUsage = p0.mUsage;
            mAttr.mContentType = p0.mContentType;
            mAttr.mFlags = p0.mFlags;
            mAttr.mCapturePolicy = p0.mCapturePolicy;
            mAttr.mSpatialization = p0.mSpatialization;
            mAttr.mSpatialized = p0.mSpatialized;
            mAttr.mHapticsMuted = p0.mHapticsMuted;
        }
        public android.media.AudioAttributes build() {
            return new Builder(mAttr).mAttr;
        }
        public android.media.AudioAttributes.Builder setAllowedCapturePolicy(int p0) {
            mAttr.mCapturePolicy = p0;
            return this;
        }
        public android.media.AudioAttributes.Builder setContentType(int p0) {
            mAttr.mContentType = p0 >= CONTENT_TYPE_UNKNOWN && p0 <= CONTENT_TYPE_SONIFICATION
                    ? p0 : CONTENT_TYPE_UNKNOWN;
            return this;
        }
        public android.media.AudioAttributes.Builder setFlags(int p0) {
            mAttr.mFlags |= p0 & 0x3ff;
            return this;
        }
        public android.media.AudioAttributes.Builder setHapticChannelsMuted(boolean p0) {
            mAttr.mHapticsMuted = p0;
            return this;
        }
        public android.media.AudioAttributes.Builder setIsContentSpatialized(boolean p0) {
            mAttr.mSpatialized = p0;
            return this;
        }
        public android.media.AudioAttributes.Builder setLegacyStreamType(int p0) {
            switch (p0) {
                case AudioManager.STREAM_VOICE_CALL:
                    return content(CONTENT_TYPE_SPEECH, USAGE_VOICE_COMMUNICATION);
                case AudioManager.STREAM_SYSTEM:
                    return content(CONTENT_TYPE_SONIFICATION, USAGE_ASSISTANCE_SONIFICATION);
                case AudioManager.STREAM_RING:
                    return content(CONTENT_TYPE_SONIFICATION, USAGE_NOTIFICATION_RINGTONE);
                case AudioManager.STREAM_ALARM:
                    return content(CONTENT_TYPE_SONIFICATION, USAGE_ALARM);
                case AudioManager.STREAM_NOTIFICATION:
                    return content(CONTENT_TYPE_SONIFICATION, USAGE_NOTIFICATION);
                case AudioManager.STREAM_DTMF:
                    return content(CONTENT_TYPE_SONIFICATION, USAGE_VOICE_COMMUNICATION_SIGNALLING);
                case AudioManager.STREAM_ACCESSIBILITY:
                    return content(CONTENT_TYPE_SPEECH, USAGE_ASSISTANCE_ACCESSIBILITY);
                default:
                    return content(CONTENT_TYPE_MUSIC, USAGE_MEDIA);
            }
        }
        private Builder content(int contentType, int usage) {
            mAttr.mContentType = contentType;
            mAttr.mUsage = usage;
            return this;
        }
        public android.media.AudioAttributes.Builder setSpatializationBehavior(int p0) {
            mAttr.mSpatialization = p0;
            return this;
        }
        public android.media.AudioAttributes.Builder setUsage(int p0) {
            mAttr.mUsage = p0;
            return this;
        }
    }
}
