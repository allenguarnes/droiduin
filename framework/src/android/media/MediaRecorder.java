package android.media;

/**
 * No encoders exist (MediaCodecList lists decoders only), so a recorder configures as on
 * Android but {@link #prepare} fails as AOSP's does when an encoder can't be set up, and it
 * never records. Use AudioRecord for PCM.
 */
public class MediaRecorder implements android.media.AudioRecordingMonitor, android.media.AudioRouting, android.media.MicrophoneDirection {
    // AOSP's MediaRecorder states (mediarecorder.h).
    private static final int INITIAL = 0;
    private static final int INITIALIZED = 1;
    private static final int CONFIGURED = 2;

    private int mState = INITIAL;
    private boolean mOutputSet;
    private boolean mPrivacySensitive;
    private AudioDeviceInfo mPreferredDevice;
    private android.media.metrics.LogSessionId mLogSessionId =
            android.media.metrics.LogSessionId.LOG_SESSION_ID_NONE;

    private void requireState(int state, String call) {
        if (mState != state) {
            throw new IllegalStateException(call + " called in an invalid state: " + mState);
        }
    }

    private static void positive(int value, String what) {
        if (value <= 0) {
            throw new IllegalArgumentException(what + " is not positive");
        }
    }
    public static final int MEDIA_ERROR_SERVER_DIED = 100;
    public static final int MEDIA_RECORDER_ERROR_UNKNOWN = 1;
    public static final int MEDIA_RECORDER_INFO_MAX_DURATION_REACHED = 800;
    public static final int MEDIA_RECORDER_INFO_MAX_FILESIZE_APPROACHING = 802;
    public static final int MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED = 801;
    public static final int MEDIA_RECORDER_INFO_NEXT_OUTPUT_FILE_STARTED = 803;
    public static final int MEDIA_RECORDER_INFO_UNKNOWN = 1;
    @Deprecated public MediaRecorder() {
    }
    public MediaRecorder(android.content.Context p0) {
        java.util.Objects.requireNonNull(p0, "context must not be null");
    }
    public void addOnRoutingChangedListener(android.media.AudioRouting.OnRoutingChangedListener p0, android.os.Handler p1) {
        // Never recording, so never routed.
    }
    protected void finalize() {
        // Nothing native to free.
    }
    public java.util.List<android.media.MicrophoneInfo> getActiveMicrophones() throws java.io.IOException {
        return new java.util.ArrayList<>();
    }
    public android.media.AudioRecordingConfiguration getActiveRecordingConfiguration() {
        return null;
    }
    public static final int getAudioSourceMax() {
        return AudioSource.VOICE_PERFORMANCE;
    }
    public android.media.metrics.LogSessionId getLogSessionId() {
        return mLogSessionId;
    }
    public int getMaxAmplitude() throws java.lang.IllegalStateException {
        throw new IllegalStateException("getMaxAmplitude called in an invalid state: not recording");
    }
    public android.os.PersistableBundle getMetrics() {
        return new android.os.PersistableBundle();
    }
    public android.media.AudioDeviceInfo getPreferredDevice() {
        return mPreferredDevice;
    }
    public android.media.AudioDeviceInfo getRoutedDevice() {
        return null;
    }
    public java.util.List<android.media.AudioDeviceInfo> getRoutedDevices() {
        return new java.util.ArrayList<>();
    }
    public android.view.Surface getSurface() {
        throw new IllegalStateException("getSurface called in an invalid state: not prepared");
    }
    public boolean isPrivacySensitive() {
        return mPrivacySensitive;
    }
    public void pause() throws java.lang.IllegalStateException {
        throw new IllegalStateException("pause called in an invalid state: not recording");
    }
    public void prepare() throws java.io.IOException, java.lang.IllegalStateException {
        requireState(CONFIGURED, "prepare");
        if (!mOutputSet) {
            throw new IllegalStateException("prepare called before an output file was set");
        }
        // AOSP's answer when the encoder can't be set up: there are no encoders.
        throw new java.io.IOException("prepare failed.");
    }
    public void registerAudioRecordingCallback(java.util.concurrent.Executor p0, android.media.AudioManager.AudioRecordingCallback p1) {
        if (p0 == null || p1 == null) {
            throw new IllegalArgumentException("Illegal null argument");
        }
        // Never recording, so the configuration never changes.
    }
    public void release() {
        mState = INITIAL;
    }
    public void removeOnRoutingChangedListener(android.media.AudioRouting.OnRoutingChangedListener p0) {
    }
    public void reset() {
        mState = INITIAL;
        mOutputSet = false;
    }
    public void resume() throws java.lang.IllegalStateException {
        throw new IllegalStateException("resume called in an invalid state: not recording");
    }
    public void setAudioChannels(int p0) {
        positive(p0, "Number of channels");
    }
    public void setAudioEncoder(int p0) throws java.lang.IllegalStateException {
        requireState(CONFIGURED, "setAudioEncoder");
    }
    public void setAudioEncodingBitRate(int p0) {
        positive(p0, "Audio encoding bit rate");
    }
    public void setAudioProfile(android.media.EncoderProfiles.AudioProfile p0) {
        setAudioEncodingBitRate(p0.getBitrate());
        setAudioChannels(p0.getChannels());
        setAudioSamplingRate(p0.getSampleRate());
        setAudioEncoder(p0.getCodec());
    }
    public void setAudioSamplingRate(int p0) {
        positive(p0, "Audio sampling rate");
    }
    public void setAudioSource(int p0) throws java.lang.IllegalStateException {
        if (mState > INITIALIZED) {
            throw new IllegalStateException("setAudioSource called in an invalid state: " + mState);
        }
        if (p0 < AudioSource.DEFAULT || p0 > AudioSource.VOICE_PERFORMANCE) {
            throw new RuntimeException("setAudioSource failed.");
        }
        if (p0 == AudioSource.VOICE_COMMUNICATION || p0 == AudioSource.CAMCORDER) {
            mPrivacySensitive = true;
        }
        mState = INITIALIZED;
    }
    @Deprecated public void setCamera(android.hardware.Camera p0) {
    }
    public void setCaptureRate(double p0) {
    }
    public void setInputSurface(android.view.Surface p0) {
        java.util.Objects.requireNonNull(p0);
    }
    public void setLocation(float p0, float p1) {
        if (p0 < -90 || p0 > 90) {
            throw new IllegalArgumentException("Latitude: " + p0 + " out of range.");
        }
        if (p1 < -180 || p1 > 180) {
            throw new IllegalArgumentException("Longitude: " + p1 + " out of range");
        }
    }
    public void setLogSessionId(android.media.metrics.LogSessionId p0) {
        mLogSessionId = java.util.Objects.requireNonNull(p0);
    }
    public void setMaxDuration(int p0) throws java.lang.IllegalArgumentException {
    }
    public void setMaxFileSize(long p0) throws java.lang.IllegalArgumentException {
    }
    public void setNextOutputFile(java.io.FileDescriptor p0) throws java.io.IOException {
        throw new IllegalStateException("setNextOutputFile called in an invalid state: not prepared");
    }
    public void setNextOutputFile(java.io.File p0) throws java.io.IOException {
        throw new IllegalStateException("setNextOutputFile called in an invalid state: not prepared");
    }
    public void setOnErrorListener(android.media.MediaRecorder.OnErrorListener p0) {
        // Never recording: no errors to report.
    }
    public void setOnInfoListener(android.media.MediaRecorder.OnInfoListener p0) {
    }
    public void setOrientationHint(int p0) {
        if (p0 != 0 && p0 != 90 && p0 != 180 && p0 != 270) {
            throw new IllegalArgumentException("Unsupported angle: " + p0);
        }
    }
    public void setOutputFile(java.io.FileDescriptor p0) throws java.lang.IllegalStateException {
        requireState(CONFIGURED, "setOutputFile");
        mOutputSet = true;
    }
    public void setOutputFile(java.io.File p0) {
        requireState(CONFIGURED, "setOutputFile");
        mOutputSet = true;
    }
    public void setOutputFile(String p0) throws java.lang.IllegalStateException {
        requireState(CONFIGURED, "setOutputFile");
        mOutputSet = true;
    }
    public void setOutputFormat(int p0) throws java.lang.IllegalStateException {
        requireState(INITIALIZED, "setOutputFormat");
        mState = CONFIGURED;
    }
    public boolean setPreferredDevice(android.media.AudioDeviceInfo p0) {
        if (p0 != null && !p0.isSource()) {
            return false;
        }
        mPreferredDevice = p0;
        return true;
    }
    public boolean setPreferredMicrophoneDirection(int p0) {
        return false;
    }
    public boolean setPreferredMicrophoneFieldDimension(float p0) {
        if (p0 < -1f || p0 > 1f) {
            throw new IllegalArgumentException("Argument must fall between -1 & 1 (inclusive)");
        }
        return false;
    }
    public void setPreviewDisplay(android.view.Surface p0) {
    }
    public void setPrivacySensitive(boolean p0) {
        mPrivacySensitive = p0;
    }
    public void setProfile(android.media.CamcorderProfile p0) {
        setOutputFormat(p0.fileFormat);
        setVideoFrameRate(p0.videoFrameRate);
        setVideoSize(p0.videoFrameWidth, p0.videoFrameHeight);
        setVideoEncodingBitRate(p0.videoBitRate);
        setVideoEncoder(p0.videoCodec);
        if (p0.quality < CamcorderProfile.QUALITY_TIME_LAPSE_LOW
                || p0.quality > CamcorderProfile.QUALITY_TIME_LAPSE_8KUHD) {
            setAudioEncodingBitRate(p0.audioBitRate);
            setAudioChannels(p0.audioChannels);
            setAudioSamplingRate(p0.audioSampleRate);
            setAudioEncoder(p0.audioCodec);
        }
    }
    public void setVideoEncoder(int p0) throws java.lang.IllegalStateException {
        requireState(CONFIGURED, "setVideoEncoder");
    }
    public void setVideoEncodingBitRate(int p0) {
        positive(p0, "Video encoding bit rate");
    }
    public void setVideoEncodingProfileLevel(int p0, int p1) {
        positive(p0, "Video encoding profile");
        positive(p1, "Video encoding level");
    }
    public void setVideoFrameRate(int p0) throws java.lang.IllegalStateException {
        requireState(CONFIGURED, "setVideoFrameRate");
    }
    public void setVideoProfile(android.media.EncoderProfiles.VideoProfile p0) {
        setVideoFrameRate(p0.getFrameRate());
        setVideoSize(p0.getWidth(), p0.getHeight());
        setVideoEncodingBitRate(p0.getBitrate());
        setVideoEncoder(p0.getCodec());
    }
    public void setVideoSize(int p0, int p1) throws java.lang.IllegalStateException {
        requireState(CONFIGURED, "setVideoSize");
    }
    public void setVideoSource(int p0) throws java.lang.IllegalStateException {
        if (mState > INITIALIZED) {
            throw new IllegalStateException("setVideoSource called in an invalid state: " + mState);
        }
        if (p0 < VideoSource.DEFAULT || p0 > VideoSource.SURFACE) {
            throw new RuntimeException("setVideoSource failed.");
        }
        mState = INITIALIZED;
    }
    public void start() throws java.lang.IllegalStateException {
        throw new IllegalStateException("start called in an invalid state: not prepared");
    }
    public void stop() throws java.lang.IllegalStateException {
        throw new IllegalStateException("stop called in an invalid state: not recording");
    }
    public void unregisterAudioRecordingCallback(android.media.AudioManager.AudioRecordingCallback p0) {
        if (p0 == null) {
            throw new IllegalArgumentException("Illegal null AudioRecordingCallback argument");
        }
    }
    public final class AudioEncoder {
        public static final int AAC = 3;
        public static final int AAC_ELD = 5;
        public static final int AMR_NB = 1;
        public static final int AMR_WB = 2;
        public static final int DEFAULT = 0;
        public static final int HE_AAC = 4;
        public static final int OPUS = 7;
        public static final int VORBIS = 6;
        AudioEncoder() {
        }
    }
    public final class AudioSource {
        public static final int CAMCORDER = 5;
        public static final int DEFAULT = 0;
        public static final int MIC = 1;
        public static final int REMOTE_SUBMIX = 8;
        public static final int UNPROCESSED = 9;
        public static final int VOICE_CALL = 4;
        public static final int VOICE_COMMUNICATION = 7;
        public static final int VOICE_DOWNLINK = 3;
        public static final int VOICE_PERFORMANCE = 10;
        public static final int VOICE_RECOGNITION = 6;
        public static final int VOICE_UPLINK = 2;
        AudioSource() {
        }
    }
    public static final class MetricsConstants {
        public static final String AUDIO_BITRATE = "android.media.mediarecorder.audio-bitrate";
        public static final String AUDIO_CHANNELS = "android.media.mediarecorder.audio-channels";
        public static final String AUDIO_SAMPLERATE = "android.media.mediarecorder.audio-samplerate";
        public static final String AUDIO_TIMESCALE = "android.media.mediarecorder.audio-timescale";
        public static final String CAPTURE_FPS = "android.media.mediarecorder.capture-fps";
        public static final String CAPTURE_FPS_ENABLE = "android.media.mediarecorder.capture-fpsenable";
        public static final String FRAMERATE = "android.media.mediarecorder.frame-rate";
        public static final String HEIGHT = "android.media.mediarecorder.height";
        public static final String MOVIE_TIMESCALE = "android.media.mediarecorder.movie-timescale";
        public static final String ROTATION = "android.media.mediarecorder.rotation";
        public static final String VIDEO_BITRATE = "android.media.mediarecorder.video-bitrate";
        public static final String VIDEO_IFRAME_INTERVAL = "android.media.mediarecorder.video-iframe-interval";
        public static final String VIDEO_LEVEL = "android.media.mediarecorder.video-encoder-level";
        public static final String VIDEO_PROFILE = "android.media.mediarecorder.video-encoder-profile";
        public static final String VIDEO_TIMESCALE = "android.media.mediarecorder.video-timescale";
        public static final String WIDTH = "android.media.mediarecorder.width";
        MetricsConstants() {
        }
    }
    public static interface OnErrorListener {
        public void onError(android.media.MediaRecorder p0, int p1, int p2);
    }
    public static interface OnInfoListener {
        public void onInfo(android.media.MediaRecorder p0, int p1, int p2);
    }
    public final class OutputFormat {
        public static final int AAC_ADTS = 6;
        public static final int AMR_NB = 3;
        public static final int AMR_WB = 4;
        public static final int DEFAULT = 0;
        public static final int MPEG_2_TS = 8;
        public static final int MPEG_4 = 2;
        public static final int OGG = 11;
        @Deprecated public static final int RAW_AMR = 3;
        public static final int THREE_GPP = 1;
        public static final int WEBM = 9;
        OutputFormat() {
        }
    }
    public final class VideoEncoder {
        public static final int AV1 = 8;
        public static final int DEFAULT = 0;
        public static final int DOLBY_VISION = 7;
        public static final int H263 = 1;
        public static final int H264 = 2;
        public static final int HEVC = 5;
        public static final int MPEG_4_SP = 3;
        public static final int VP8 = 4;
        public static final int VP9 = 6;
        VideoEncoder() {
        }
    }
    public final class VideoSource {
        public static final int CAMERA = 1;
        public static final int DEFAULT = 0;
        public static final int SURFACE = 2;
        VideoSource() {
        }
    }
}
