package android.media;

/**
 * An active recording of this app (AudioManager and AudioRecord report the app's own
 * recorders, as AOSP shows an app its own). The device is the built-in microphone, which
 * PipeWire converts to the client's format, so both formats match. A recorder on "Allow
 * privately" records silence, which AOSP reports as a silenced client. No effects exist.
 */
public final class AudioRecordingConfiguration implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.media.AudioRecordingConfiguration> CREATOR = null;

    private final int mClientSource;
    private final int mSessionId;
    private final AudioFormat mFormat;
    private final boolean mSilenced;

    AudioRecordingConfiguration(int clientSource, int sessionId, AudioFormat format,
            boolean silenced) {
        mClientSource = clientSource;
        mSessionId = sessionId;
        mFormat = format;
        mSilenced = silenced;
    }
    public int describeContents() {
        return 0;
    }
    public android.media.AudioDeviceInfo getAudioDevice() {
        return AudioDeviceInfo.BUILTIN_MIC;
    }
    public int getAudioSource() {
        return mClientSource;
    }
    public int getClientAudioSessionId() {
        return mSessionId;
    }
    public int getClientAudioSource() {
        return mClientSource;
    }
    public java.util.List<android.media.audiofx.AudioEffect.Descriptor> getClientEffects() {
        return new java.util.ArrayList<>();
    }
    public android.media.AudioFormat getClientFormat() {
        return mFormat;
    }
    public java.util.List<android.media.audiofx.AudioEffect.Descriptor> getEffects() {
        return new java.util.ArrayList<>();
    }
    public android.media.AudioFormat getFormat() {
        return mFormat;
    }
    public boolean isClientSilenced() {
        return mSilenced;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.media.AudioRecordingConfiguration#writeToParcel(android.os.Parcel,int)");
    }
    @Override
    public boolean equals(Object o) {
        return o instanceof AudioRecordingConfiguration that && that.mSessionId == mSessionId
                && that.mClientSource == mClientSource && that.mSilenced == mSilenced
                && that.mFormat.equals(mFormat);
    }
    @Override
    public int hashCode() {
        return java.util.Objects.hash(mSessionId, mClientSource, mSilenced);
    }
}
