package android.media;

/**
 * Audio service: stream volumes live in memory (AOSP defaults and maxima) and scale the
 * process's output per stream type (the desktop mixer stays the master volume: the default index
 * and above play at unity, lower indices attenuate down to mute). Focus requests are always
 * granted and isMusicActive is false.
 *
 * <p>Devices are the built-in microphone and speaker (PipeWire's default source and sink); they
 * never come or go. For calls, the audio mode, the speakerphone flag and the communication
 * device are kept in memory and reported back (listeners hear about changes); the desktop has
 * no earpiece, wired headset or Bluetooth SCO, so the speaker is the only communication device
 * and SCO stays off. Streams of the voice call type and recorders of the voice communication
 * source carry PipeWire's Communication role, which the desktop may use for echo cancellation
 * or ducking. The microphone mute flag silences this process's recorders only.
 */

public class AudioManager {
    public static final String ACTION_AUDIO_BECOMING_NOISY = "android.media.AUDIO_BECOMING_NOISY";
    public static final String ACTION_HDMI_AUDIO_PLUG = "android.media.action.HDMI_AUDIO_PLUG";
    public static final String ACTION_HEADSET_PLUG = "android.intent.action.HEADSET_PLUG";
    public static final String ACTION_MICROPHONE_MUTE_CHANGED = "android.media.action.MICROPHONE_MUTE_CHANGED";
    @Deprecated public static final String ACTION_SCO_AUDIO_STATE_CHANGED = "android.media.SCO_AUDIO_STATE_CHANGED";
    public static final String ACTION_SCO_AUDIO_STATE_UPDATED = "android.media.ACTION_SCO_AUDIO_STATE_UPDATED";
    public static final String ACTION_SPEAKERPHONE_STATE_CHANGED = "android.media.action.SPEAKERPHONE_STATE_CHANGED";
    public static final int ADJUST_LOWER = -1;
    public static final int ADJUST_MUTE = -100;
    public static final int ADJUST_RAISE = 1;
    public static final int ADJUST_SAME = 0;
    public static final int ADJUST_TOGGLE_MUTE = 101;
    public static final int ADJUST_UNMUTE = 100;
    public static final int AUDIOFOCUS_GAIN = 1;
    public static final int AUDIOFOCUS_GAIN_TRANSIENT = 2;
    public static final int AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE = 4;
    public static final int AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK = 3;
    public static final int AUDIOFOCUS_LOSS = -1;
    public static final int AUDIOFOCUS_LOSS_TRANSIENT = -2;
    public static final int AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK = -3;
    public static final int AUDIOFOCUS_NONE = 0;
    public static final int AUDIOFOCUS_REQUEST_DELAYED = 2;
    public static final int AUDIOFOCUS_REQUEST_FAILED = 0;
    public static final int AUDIOFOCUS_REQUEST_GRANTED = 1;
    public static final int AUDIO_SESSION_ID_GENERATE = 0;
    public static final int DIRECT_PLAYBACK_BITSTREAM_SUPPORTED = 4;
    public static final int DIRECT_PLAYBACK_NOT_SUPPORTED = 0;
    public static final int DIRECT_PLAYBACK_OFFLOAD_GAPLESS_SUPPORTED = 3;
    public static final int DIRECT_PLAYBACK_OFFLOAD_SUPPORTED = 1;
    public static final int ENCODED_SURROUND_OUTPUT_ALWAYS = 2;
    public static final int ENCODED_SURROUND_OUTPUT_AUTO = 0;
    public static final int ENCODED_SURROUND_OUTPUT_MANUAL = 3;
    public static final int ENCODED_SURROUND_OUTPUT_NEVER = 1;
    public static final int ENCODED_SURROUND_OUTPUT_UNKNOWN = -1;
    public static final int ERROR = -1;
    public static final int ERROR_DEAD_OBJECT = -6;
    public static final String EXTRA_AUDIO_PLUG_STATE = "android.media.extra.AUDIO_PLUG_STATE";
    public static final String EXTRA_ENCODINGS = "android.media.extra.ENCODINGS";
    public static final String EXTRA_MAX_CHANNEL_COUNT = "android.media.extra.MAX_CHANNEL_COUNT";
    public static final String EXTRA_RINGER_MODE = "android.media.EXTRA_RINGER_MODE";
    public static final String EXTRA_SCO_AUDIO_PREVIOUS_STATE = "android.media.extra.SCO_AUDIO_PREVIOUS_STATE";
    public static final String EXTRA_SCO_AUDIO_STATE = "android.media.extra.SCO_AUDIO_STATE";
    @Deprecated public static final String EXTRA_VIBRATE_SETTING = "android.media.EXTRA_VIBRATE_SETTING";
    @Deprecated public static final String EXTRA_VIBRATE_TYPE = "android.media.EXTRA_VIBRATE_TYPE";
    public static final int FLAG_ALLOW_RINGER_MODES = 2;
    public static final int FLAG_PLAY_SOUND = 4;
    public static final int FLAG_REMOVE_SOUND_AND_VIBRATE = 8;
    public static final int FLAG_SHOW_UI = 1;
    public static final int FLAG_VIBRATE = 16;
    public static final int FX_BACK = 10;
    public static final int FX_FOCUS_NAVIGATION_DOWN = 2;
    public static final int FX_FOCUS_NAVIGATION_LEFT = 3;
    public static final int FX_FOCUS_NAVIGATION_RIGHT = 4;
    public static final int FX_FOCUS_NAVIGATION_UP = 1;
    public static final int FX_KEYPRESS_DELETE = 7;
    public static final int FX_KEYPRESS_INVALID = 9;
    public static final int FX_KEYPRESS_RETURN = 8;
    public static final int FX_KEYPRESS_SPACEBAR = 6;
    public static final int FX_KEYPRESS_STANDARD = 5;
    public static final int FX_KEY_CLICK = 0;
    public static final int GET_DEVICES_ALL = 3;
    public static final int GET_DEVICES_INPUTS = 1;
    public static final int GET_DEVICES_OUTPUTS = 2;
    public static final int MODE_CALL_REDIRECT = 5;
    public static final int MODE_CALL_SCREENING = 4;
    public static final int MODE_COMMUNICATION_REDIRECT = 6;
    public static final int MODE_CURRENT = -1;
    public static final int MODE_INVALID = -2;
    public static final int MODE_IN_CALL = 2;
    public static final int MODE_IN_COMMUNICATION = 3;
    public static final int MODE_NORMAL = 0;
    public static final int MODE_RINGTONE = 1;
    @Deprecated public static final int NUM_STREAMS = 5;
    public static final int PLAYBACK_OFFLOAD_GAPLESS_SUPPORTED = 2;
    public static final int PLAYBACK_OFFLOAD_NOT_SUPPORTED = 0;
    public static final int PLAYBACK_OFFLOAD_SUPPORTED = 1;
    public static final String PROPERTY_OUTPUT_FRAMES_PER_BUFFER = "android.media.property.OUTPUT_FRAMES_PER_BUFFER";
    public static final String PROPERTY_OUTPUT_SAMPLE_RATE = "android.media.property.OUTPUT_SAMPLE_RATE";
    public static final String PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED = "android.media.property.SUPPORT_AUDIO_SOURCE_UNPROCESSED";
    public static final String PROPERTY_SUPPORT_MIC_NEAR_ULTRASOUND = "android.media.property.SUPPORT_MIC_NEAR_ULTRASOUND";
    public static final String PROPERTY_SUPPORT_SPEAKER_NEAR_ULTRASOUND = "android.media.property.SUPPORT_SPEAKER_NEAR_ULTRASOUND";
    public static final String RINGER_MODE_CHANGED_ACTION = "android.media.RINGER_MODE_CHANGED";
    public static final int RINGER_MODE_NORMAL = 2;
    public static final int RINGER_MODE_SILENT = 0;
    public static final int RINGER_MODE_VIBRATE = 1;
    @Deprecated public static final int ROUTE_ALL = -1;
    @Deprecated public static final int ROUTE_BLUETOOTH = 4;
    @Deprecated public static final int ROUTE_BLUETOOTH_A2DP = 16;
    @Deprecated public static final int ROUTE_BLUETOOTH_SCO = 4;
    @Deprecated public static final int ROUTE_EARPIECE = 1;
    @Deprecated public static final int ROUTE_HEADSET = 8;
    @Deprecated public static final int ROUTE_SPEAKER = 2;
    public static final int SCO_AUDIO_STATE_CONNECTED = 1;
    public static final int SCO_AUDIO_STATE_CONNECTING = 2;
    public static final int SCO_AUDIO_STATE_DISCONNECTED = 0;
    public static final int SCO_AUDIO_STATE_ERROR = -1;
    public static final int STREAM_ACCESSIBILITY = 10;
    public static final int STREAM_ALARM = 4;
    public static final int STREAM_DTMF = 8;
    public static final int STREAM_MUSIC = 3;
    public static final int STREAM_NOTIFICATION = 5;
    public static final int STREAM_RING = 2;
    public static final int STREAM_SYSTEM = 1;
    public static final int STREAM_VOICE_CALL = 0;
    public static final int USE_DEFAULT_STREAM_TYPE = -2147483648;
    @Deprecated public static final String VIBRATE_SETTING_CHANGED_ACTION = "android.media.VIBRATE_SETTING_CHANGED";
    @Deprecated public static final int VIBRATE_SETTING_OFF = 0;
    @Deprecated public static final int VIBRATE_SETTING_ON = 1;
    @Deprecated public static final int VIBRATE_SETTING_ONLY_SILENT = 2;
    @Deprecated public static final int VIBRATE_TYPE_NOTIFICATION = 1;
    @Deprecated public static final int VIBRATE_TYPE_RINGER = 0;
    // AOSP AudioService DEFAULT_STREAM_VOLUME / MAX_STREAM_VOLUME, indexed by stream type.
    private static final int[] MAX_VOLUME = {5, 7, 7, 15, 7, 7, 15, 7, 15, 15, 15, 15};
    private static final int[] VOLUME = {4, 7, 5, 5, 6, 5, 7, 7, 5, 5, 5, 5};
    private static final int[] DEFAULT_VOLUME = VOLUME.clone();
    /** Attenuation at index 1, in dB; index 0 mutes. */
    private static final float MIN_DB = -30f;
    private static final AudioManager INSTANCE = new AudioManager();
    /** Frames per buffer reported for {@link #PROPERTY_OUTPUT_FRAMES_PER_BUFFER}: 5 ms. */
    private static final int FRAMES_PER_BUFFER = NativeAudio.OUTPUT_RATE / 200;
    private final Object mLock = new Object();
    private int mMode = MODE_NORMAL;
    private boolean mSpeakerphone;
    private boolean mMicrophoneMute;
    private final java.util.Map<OnModeChangedListener, java.util.concurrent.Executor>
            mModeListeners = new java.util.LinkedHashMap<>();
    private final java.util.Map<OnCommunicationDeviceChangedListener,
            java.util.concurrent.Executor> mDeviceListeners = new java.util.LinkedHashMap<>();

    AudioManager() {
    }

    /** The process's audio service. */
    @droiduin.Internal
    public static AudioManager get() {
        return INSTANCE;
    }

    private static AudioDeviceInfo[] devices(int flags) {
        java.util.List<AudioDeviceInfo> out = new java.util.ArrayList<>(2);
        if ((flags & GET_DEVICES_INPUTS) != 0) {
            out.add(AudioDeviceInfo.BUILTIN_MIC);
        }
        if ((flags & GET_DEVICES_OUTPUTS) != 0) {
            out.add(AudioDeviceInfo.BUILTIN_SPEAKER);
        }
        return out.toArray(new AudioDeviceInfo[0]);
    }

    private static int stream(int streamType) {
        if (streamType < 0 || streamType >= VOLUME.length) {
            throw new IllegalArgumentException("Bad stream type " + streamType);
        }
        return streamType;
    }

    @Deprecated public int abandonAudioFocus(android.media.AudioManager.OnAudioFocusChangeListener p0) {
        return AUDIOFOCUS_REQUEST_GRANTED;
    }
    public int abandonAudioFocusRequest(android.media.AudioFocusRequest p0) {
        return AUDIOFOCUS_REQUEST_GRANTED;
    }
    public void addOnCommunicationDeviceChangedListener(java.util.concurrent.Executor p0, android.media.AudioManager.OnCommunicationDeviceChangedListener p1) {
        java.util.Objects.requireNonNull(p0, "executor must not be null");
        java.util.Objects.requireNonNull(p1, "listener must not be null");
        synchronized (mLock) {
            if (mDeviceListeners.containsKey(p1)) {
                throw new IllegalArgumentException("attempt to call addOnCommunicationDeviceChangedListener() on a previously registered listener");
            }
            mDeviceListeners.put(p1, p0);
        }
    }
    public void addOnModeChangedListener(java.util.concurrent.Executor p0, android.media.AudioManager.OnModeChangedListener p1) {
        java.util.Objects.requireNonNull(p0, "executor must not be null");
        java.util.Objects.requireNonNull(p1, "listener must not be null");
        synchronized (mLock) {
            if (mModeListeners.containsKey(p1)) {
                throw new IllegalArgumentException("attempt to call addOnModeChangedListener() on a previously registered listener");
            }
            mModeListeners.put(p1, p0);
        }
    }
    public void addOnPreferredMixerAttributesChangedListener(java.util.concurrent.Executor p0, android.media.AudioManager.OnPreferredMixerAttributesChangedListener p1) {
        throw new droiduin.NotImplemented("android.media.AudioManager#addOnPreferredMixerAttributesChangedListener(java.util.concurrent.Executor,android.media.AudioManager.OnPreferredMixerAttributesChangedListener)");
    }
    public void adjustStreamVolume(int p0, int p1, int p2) {
        if (p1 == ADJUST_RAISE || p1 == ADJUST_LOWER) {
            setStreamVolume(p0, getStreamVolume(p0) + p1, p2);
        }
    }
    public void adjustSuggestedStreamVolume(int p0, int p1, int p2) {
        throw new droiduin.NotImplemented("android.media.AudioManager#adjustSuggestedStreamVolume(int,int,int)");
    }
    public void adjustVolume(int p0, int p1) {
        throw new droiduin.NotImplemented("android.media.AudioManager#adjustVolume(int,int)");
    }
    public void adjustVolumeGroupVolume(int p0, int p1, int p2) {
        throw new droiduin.NotImplemented("android.media.AudioManager#adjustVolumeGroupVolume(int,int,int)");
    }
    public void clearCommunicationDevice() {
        // The speaker stays the communication device: it is the only one.
    }
    public boolean clearPreferredMixerAttributes(android.media.AudioAttributes p0, android.media.AudioDeviceInfo p1) {
        throw new droiduin.NotImplemented("android.media.AudioManager#clearPreferredMixerAttributes(android.media.AudioAttributes,android.media.AudioDeviceInfo)");
    }
    public void dispatchMediaKeyEvent(android.view.KeyEvent p0) {
        throw new droiduin.NotImplemented("android.media.AudioManager#dispatchMediaKeyEvent(android.view.KeyEvent)");
    }
    public int generateAudioSessionId() {
        return NativeAudio.newSessionId();
    }
    public java.util.List<android.media.AudioPlaybackConfiguration> getActivePlaybackConfigurations() {
        throw new droiduin.NotImplemented("android.media.AudioManager#getActivePlaybackConfigurations()");
    }
    public java.util.List<android.media.AudioRecordingConfiguration> getActiveRecordingConfigurations() {
        // Other apps' recordings are not visible; this process's own are not reported either.
        return new java.util.ArrayList<>();
    }
    public int getAllowedCapturePolicy() {
        throw new droiduin.NotImplemented("android.media.AudioManager#getAllowedCapturePolicy()");
    }
    public java.util.List<android.media.AudioDeviceInfo> getAudioDevicesForAttributes(android.media.AudioAttributes p0) {
        return new java.util.ArrayList<>();
    }
    public int getAudioHwSyncForSession(int p0) {
        throw new droiduin.NotImplemented("android.media.AudioManager#getAudioHwSyncForSession(int)");
    }
    public java.util.List<android.media.AudioDeviceInfo> getAvailableCommunicationDevices() {
        return new java.util.ArrayList<>(java.util.List.of(AudioDeviceInfo.BUILTIN_SPEAKER));
    }
    public android.media.AudioDeviceInfo getCommunicationDevice() {
        return AudioDeviceInfo.BUILTIN_SPEAKER;
    }
    public android.media.AudioDeviceInfo[] getDevices(int p0) {
        return devices(p0);
    }
    public static int getDirectPlaybackSupport(android.media.AudioFormat p0, android.media.AudioAttributes p1) {
        return DIRECT_PLAYBACK_NOT_SUPPORTED;
    }
    public java.util.List<android.media.AudioProfile> getDirectProfilesForAttributes(android.media.AudioAttributes p0) {
        return new java.util.ArrayList<>();
    }
    public int getEncodedSurroundMode() {
        throw new droiduin.NotImplemented("android.media.AudioManager#getEncodedSurroundMode()");
    }
    public java.util.List<android.media.MicrophoneInfo> getMicrophones() throws java.io.IOException {
        throw new droiduin.NotImplemented("android.media.AudioManager#getMicrophones()");
    }
    public int getMode() {
        synchronized (mLock) {
            return mMode;
        }
    }
    public String getParameters(String p0) {
        return "";
    }
    @Deprecated public static int getPlaybackOffloadSupport(android.media.AudioFormat p0, android.media.AudioAttributes p1) {
        return PLAYBACK_OFFLOAD_NOT_SUPPORTED;
    }
    public android.media.AudioMixerAttributes getPreferredMixerAttributes(android.media.AudioAttributes p0, android.media.AudioDeviceInfo p1) {
        throw new droiduin.NotImplemented("android.media.AudioManager#getPreferredMixerAttributes(android.media.AudioAttributes,android.media.AudioDeviceInfo)");
    }
    public String getProperty(String p0) {
        if (PROPERTY_OUTPUT_SAMPLE_RATE.equals(p0)) {
            return Integer.toString(NativeAudio.OUTPUT_RATE);
        }
        if (PROPERTY_OUTPUT_FRAMES_PER_BUFFER.equals(p0)) {
            return Integer.toString(FRAMES_PER_BUFFER);
        }
        if (PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED.equals(p0)
                || PROPERTY_SUPPORT_MIC_NEAR_ULTRASOUND.equals(p0)
                || PROPERTY_SUPPORT_SPEAKER_NEAR_ULTRASOUND.equals(p0)) {
            return "false";
        }
        return null;
    }
    public int getRingerMode() {
        return RINGER_MODE_NORMAL;
    }
    @Deprecated public int getRouting(int p0) {
        throw new droiduin.NotImplemented("android.media.AudioManager#getRouting(int)");
    }
    private static final Spatializer SPATIALIZER = new Spatializer();

    public android.media.Spatializer getSpatializer() {
        return SPATIALIZER;
    }
    public int getStreamMaxVolume(int p0) {
        return MAX_VOLUME[stream(p0)];
    }
    public int getStreamMinVolume(int p0) {
        return 0;
    }
    public int getStreamVolume(int p0) {
        synchronized (VOLUME) {
            return VOLUME[stream(p0)];
        }
    }
    public float getStreamVolumeDb(int p0, int p1, int p2) {
        throw new droiduin.NotImplemented("android.media.AudioManager#getStreamVolumeDb(int,int,int)");
    }
    public java.util.Set<java.lang.Integer> getSupportedDeviceTypes(int p0) {
        throw new droiduin.NotImplemented("android.media.AudioManager#getSupportedDeviceTypes(int)");
    }
    public java.util.List<android.media.AudioMixerAttributes> getSupportedMixerAttributes(android.media.AudioDeviceInfo p0) {
        throw new droiduin.NotImplemented("android.media.AudioManager#getSupportedMixerAttributes(android.media.AudioDeviceInfo)");
    }
    @Deprecated public int getVibrateSetting(int p0) {
        throw new droiduin.NotImplemented("android.media.AudioManager#getVibrateSetting(int)");
    }
    public int getVolumeGroupIdForAttributes(android.media.AudioAttributes p0) {
        throw new droiduin.NotImplemented("android.media.AudioManager#getVolumeGroupIdForAttributes(android.media.AudioAttributes)");
    }
    @Deprecated public boolean isBluetoothA2dpOn() {
        return false;
    }
    public boolean isBluetoothScoAvailableOffCall() {
        return false;
    }
    @Deprecated public boolean isBluetoothScoOn() {
        return false;
    }
    public boolean isCallScreeningModeSupported() {
        return false;
    }
    public static boolean isHapticPlaybackSupported() {
        throw new droiduin.NotImplemented("android.media.AudioManager#isHapticPlaybackSupported()");
    }
    public boolean isMicrophoneMute() {
        synchronized (mLock) {
            return mMicrophoneMute;
        }
    }
    public boolean isMusicActive() {
        return false;
    }
    public static boolean isOffloadedPlaybackSupported(android.media.AudioFormat p0, android.media.AudioAttributes p1) {
        return false;
    }
    public boolean isRampingRingerEnabled() {
        throw new droiduin.NotImplemented("android.media.AudioManager#isRampingRingerEnabled()");
    }
    @Deprecated public boolean isSpeakerphoneOn() {
        synchronized (mLock) {
            return mSpeakerphone;
        }
    }
    public boolean isStreamMute(int p0) {
        return getStreamVolume(p0) == 0;
    }
    public boolean isSurroundFormatEnabled(int p0) {
        throw new droiduin.NotImplemented("android.media.AudioManager#isSurroundFormatEnabled(int)");
    }
    public boolean isVolumeFixed() {
        return false;
    }
    public boolean isVolumeGroupMuted(int p0) {
        throw new droiduin.NotImplemented("android.media.AudioManager#isVolumeGroupMuted(int)");
    }
    @Deprecated public boolean isWiredHeadsetOn() {
        return false;
    }
    public void loadSoundEffects() {
        throw new droiduin.NotImplemented("android.media.AudioManager#loadSoundEffects()");
    }
    public void playSoundEffect(int p0) {
        // Sound effects are off, as with touch sounds disabled.
    }
    public void playSoundEffect(int p0, float p1) {
        // Sound effects are off, as with touch sounds disabled.
    }
    public void registerAudioDeviceCallback(android.media.AudioDeviceCallback p0, android.os.Handler p1) {
        // As AOSP, a new callback first hears of the devices present; none ever come or go.
        if (p0 == null) {
            return;
        }
        android.os.Handler h = p1 != null ? p1
                : new android.os.Handler(android.os.Looper.myLooper() != null
                        ? android.os.Looper.myLooper() : android.os.Looper.getMainLooper());
        AudioDeviceInfo[] all = devices(GET_DEVICES_ALL);
        h.post(() -> p0.onAudioDevicesAdded(all));
    }
    public void registerAudioPlaybackCallback(android.media.AudioManager.AudioPlaybackCallback p0, android.os.Handler p1) {
        throw new droiduin.NotImplemented("android.media.AudioManager#registerAudioPlaybackCallback(android.media.AudioManager.AudioPlaybackCallback,android.os.Handler)");
    }
    public void registerAudioRecordingCallback(android.media.AudioManager.AudioRecordingCallback p0, android.os.Handler p1) {
        throw new droiduin.NotImplemented("android.media.AudioManager#registerAudioRecordingCallback(android.media.AudioManager.AudioRecordingCallback,android.os.Handler)");
    }
    /**
     * No-op: desktop media keys reach the app's active MediaSession over MPRIS
     * ({@code droiduin.media.Mpris}); a receiver without a session has no player to show there.
     */
    @Deprecated public void registerMediaButtonEventReceiver(android.content.ComponentName p0) {
    }
    @Deprecated public void registerMediaButtonEventReceiver(android.app.PendingIntent p0) {
    }
    @Deprecated public void registerRemoteControlClient(android.media.RemoteControlClient p0) {
        throw new droiduin.NotImplemented("android.media.AudioManager#registerRemoteControlClient(android.media.RemoteControlClient)");
    }
    @Deprecated public boolean registerRemoteController(android.media.RemoteController p0) {
        throw new droiduin.NotImplemented("android.media.AudioManager#registerRemoteController(android.media.RemoteController)");
    }
    public void removeOnCommunicationDeviceChangedListener(android.media.AudioManager.OnCommunicationDeviceChangedListener p0) {
        java.util.Objects.requireNonNull(p0, "listener must not be null");
        synchronized (mLock) {
            if (mDeviceListeners.remove(p0) == null) {
                throw new IllegalArgumentException("attempt to call removeOnCommunicationDeviceChangedListener() on an unregistered listener");
            }
        }
    }
    public void removeOnModeChangedListener(android.media.AudioManager.OnModeChangedListener p0) {
        java.util.Objects.requireNonNull(p0, "listener must not be null");
        synchronized (mLock) {
            if (mModeListeners.remove(p0) == null) {
                throw new IllegalArgumentException("attempt to call removeOnModeChangedListener() on an unregistered listener");
            }
        }
    }
    public void removeOnPreferredMixerAttributesChangedListener(android.media.AudioManager.OnPreferredMixerAttributesChangedListener p0) {
        throw new droiduin.NotImplemented("android.media.AudioManager#removeOnPreferredMixerAttributesChangedListener(android.media.AudioManager.OnPreferredMixerAttributesChangedListener)");
    }
    @Deprecated public int requestAudioFocus(android.media.AudioManager.OnAudioFocusChangeListener p0, int p1, int p2) {
        return AUDIOFOCUS_REQUEST_GRANTED;
    }
    public int requestAudioFocus(android.media.AudioFocusRequest p0) {
        return AUDIOFOCUS_REQUEST_GRANTED;
    }
    public void setAllowedCapturePolicy(int p0) {
        throw new droiduin.NotImplemented("android.media.AudioManager#setAllowedCapturePolicy(int)");
    }
    @Deprecated public void setBluetoothA2dpOn(boolean p0) {
        throw new droiduin.NotImplemented("android.media.AudioManager#setBluetoothA2dpOn(boolean)");
    }
    public void setBluetoothScoOn(boolean p0) {
        // No Bluetooth SCO: stays off.
    }
    public boolean setCommunicationDevice(android.media.AudioDeviceInfo p0) {
        java.util.Objects.requireNonNull(p0, "device must not be null");
        if (p0.isSource()) {
            throw new IllegalArgumentException("invalid device type: " + p0.getType());
        }
        if (p0 != AudioDeviceInfo.BUILTIN_SPEAKER) {
            return false;
        }
        setSpeakerphoneOn(true);
        return true;
    }
    public boolean setEncodedSurroundMode(int p0) {
        throw new droiduin.NotImplemented("android.media.AudioManager#setEncodedSurroundMode(int)");
    }
    public void setMicrophoneMute(boolean p0) {
        boolean changed;
        synchronized (mLock) {
            changed = mMicrophoneMute != p0;
            mMicrophoneMute = p0;
        }
        if (changed) {
            NativeAudioRecord.nSetMute(p0);
        }
    }
    public void setMode(int p0) {
        if (p0 < MODE_CURRENT || p0 > MODE_COMMUNICATION_REDIRECT) {
            throw new IllegalArgumentException("Invalid mode " + p0);
        }
        if (p0 == MODE_CURRENT) {
            return;
        }
        final java.util.List<java.util.Map.Entry<OnModeChangedListener,
                java.util.concurrent.Executor>> listeners;
        synchronized (mLock) {
            if (mMode == p0) {
                return;
            }
            mMode = p0;
            listeners = new java.util.ArrayList<>(mModeListeners.entrySet());
        }
        for (java.util.Map.Entry<OnModeChangedListener, java.util.concurrent.Executor> e
                : listeners) {
            e.getValue().execute(() -> e.getKey().onModeChanged(p0));
        }
    }
    public void setParameters(String p0) {
        throw new droiduin.NotImplemented("android.media.AudioManager#setParameters(java.lang.String)");
    }
    public boolean setPreferredMixerAttributes(android.media.AudioAttributes p0, android.media.AudioDeviceInfo p1, android.media.AudioMixerAttributes p2) {
        throw new droiduin.NotImplemented("android.media.AudioManager#setPreferredMixerAttributes(android.media.AudioAttributes,android.media.AudioDeviceInfo,android.media.AudioMixerAttributes)");
    }
    public void setRingerMode(int p0) {
        throw new droiduin.NotImplemented("android.media.AudioManager#setRingerMode(int)");
    }
    @Deprecated public void setRouting(int p0, int p1, int p2) {
        throw new droiduin.NotImplemented("android.media.AudioManager#setRouting(int,int,int)");
    }
    @Deprecated public void setSpeakerphoneOn(boolean p0) {
        // One output: the flag is reported back and routes nothing.
        synchronized (mLock) {
            mSpeakerphone = p0;
        }
    }
    @Deprecated public void setStreamMute(int p0, boolean p1) {
        throw new droiduin.NotImplemented("android.media.AudioManager#setStreamMute(int,boolean)");
    }
    @Deprecated public void setStreamSolo(int p0, boolean p1) {
        throw new droiduin.NotImplemented("android.media.AudioManager#setStreamSolo(int,boolean)");
    }
    public void setStreamVolume(int p0, int p1, int p2) {
        int s = stream(p0);
        synchronized (VOLUME) {
            VOLUME[s] = Math.max(0, Math.min(p1, MAX_VOLUME[s]));
            NativeAudio.nSetStreamGain(s, gain(s, VOLUME[s]));
        }
    }

    /** Output gain for {@code index} on stream {@code s}: unity from the default index up. */
    private static float gain(int s, int index) {
        int unity = DEFAULT_VOLUME[s];
        if (index <= 0) {
            return 0f;
        }
        if (index >= unity) {
            return 1f;
        }
        float db = MIN_DB * (unity - index) / Math.max(1, unity - 1);
        return (float) Math.pow(10, db / 20);
    }
    public boolean setSurroundFormatEnabled(int p0, boolean p1) {
        throw new droiduin.NotImplemented("android.media.AudioManager#setSurroundFormatEnabled(int,boolean)");
    }
    @Deprecated public void setVibrateSetting(int p0, int p1) {
        throw new droiduin.NotImplemented("android.media.AudioManager#setVibrateSetting(int,int)");
    }
    @Deprecated public void setWiredHeadsetOn(boolean p0) {
        throw new droiduin.NotImplemented("android.media.AudioManager#setWiredHeadsetOn(boolean)");
    }
    @Deprecated public boolean shouldVibrate(int p0) {
        throw new droiduin.NotImplemented("android.media.AudioManager#shouldVibrate(int)");
    }
    @Deprecated public void startBluetoothSco() {
        // No Bluetooth SCO: the state stays disconnected, as when no headset is connected.
    }
    @Deprecated public void stopBluetoothSco() {

    }
    public void unloadSoundEffects() {
        throw new droiduin.NotImplemented("android.media.AudioManager#unloadSoundEffects()");
    }
    public void unregisterAudioDeviceCallback(android.media.AudioDeviceCallback p0) {

    }
    public void unregisterAudioPlaybackCallback(android.media.AudioManager.AudioPlaybackCallback p0) {
        throw new droiduin.NotImplemented("android.media.AudioManager#unregisterAudioPlaybackCallback(android.media.AudioManager.AudioPlaybackCallback)");
    }
    public void unregisterAudioRecordingCallback(android.media.AudioManager.AudioRecordingCallback p0) {
        throw new droiduin.NotImplemented("android.media.AudioManager#unregisterAudioRecordingCallback(android.media.AudioManager.AudioRecordingCallback)");
    }
    @Deprecated public void unregisterMediaButtonEventReceiver(android.content.ComponentName p0) {
    }
    @Deprecated public void unregisterMediaButtonEventReceiver(android.app.PendingIntent p0) {
    }
    @Deprecated public void unregisterRemoteControlClient(android.media.RemoteControlClient p0) {
        throw new droiduin.NotImplemented("android.media.AudioManager#unregisterRemoteControlClient(android.media.RemoteControlClient)");
    }
    @Deprecated public void unregisterRemoteController(android.media.RemoteController p0) {
        throw new droiduin.NotImplemented("android.media.AudioManager#unregisterRemoteController(android.media.RemoteController)");
    }
    /**
     * System API {@code registerVolumeGroupCallback} (API 34+): there are no volume groups
     * here, so a registered callback never hears of a change.
     */
    @droiduin.Internal
    public void registerVolumeGroupCallback(java.util.concurrent.Executor executor,
            VolumeGroupCallback callback) {
        java.util.Objects.requireNonNull(executor, "executor must not be null");
        java.util.Objects.requireNonNull(callback, "volume group change cb must not be null");
    }
    /** System API {@code unregisterVolumeGroupCallback}. */
    @droiduin.Internal
    public void unregisterVolumeGroupCallback(VolumeGroupCallback callback) {
        java.util.Objects.requireNonNull(callback, "volume group change cb must not be null");
    }
    /** System API (API 34+) callback for volume group changes; see registerVolumeGroupCallback. */
    @droiduin.Internal
    public abstract static class VolumeGroupCallback {
        public VolumeGroupCallback() {
        }
        public void onAudioVolumeGroupChanged(int group, int flags) {
        }
    }
    public abstract static class AudioPlaybackCallback {
        public AudioPlaybackCallback() {
        }
        public void onPlaybackConfigChanged(java.util.List<android.media.AudioPlaybackConfiguration> p0) {
            throw new droiduin.NotImplemented("android.media.AudioManager.AudioPlaybackCallback#onPlaybackConfigChanged(java.util.List)");
        }
    }
    public abstract static class AudioRecordingCallback {
        public AudioRecordingCallback() {
        }
        public void onRecordingConfigChanged(java.util.List<android.media.AudioRecordingConfiguration> p0) {
            throw new droiduin.NotImplemented("android.media.AudioManager.AudioRecordingCallback#onRecordingConfigChanged(java.util.List)");
        }
    }
    public static interface OnAudioFocusChangeListener {
        public void onAudioFocusChange(int p0);
    }
    public static interface OnCommunicationDeviceChangedListener {
        public void onCommunicationDeviceChanged(android.media.AudioDeviceInfo p0);
    }
    public static interface OnModeChangedListener {
        public void onModeChanged(int p0);
    }
    public static interface OnPreferredMixerAttributesChangedListener {
        public void onPreferredMixerAttributesChanged(android.media.AudioAttributes p0, android.media.AudioDeviceInfo p1, android.media.AudioMixerAttributes p2);
    }
}
