package android.media;

public final class AudioDeviceInfo {
    public static final int TYPE_AUX_LINE = 19;
    public static final int TYPE_BLE_BROADCAST = 30;
    public static final int TYPE_BLE_HEADSET = 26;
    public static final int TYPE_BLE_SPEAKER = 27;
    public static final int TYPE_BLUETOOTH_A2DP = 8;
    public static final int TYPE_BLUETOOTH_SCO = 7;
    public static final int TYPE_BUILTIN_EARPIECE = 1;
    public static final int TYPE_BUILTIN_MIC = 15;
    public static final int TYPE_BUILTIN_SPEAKER = 2;
    public static final int TYPE_BUILTIN_SPEAKER_SAFE = 24;
    public static final int TYPE_BUS = 21;
    public static final int TYPE_DOCK = 13;
    public static final int TYPE_DOCK_ANALOG = 31;
    public static final int TYPE_FM = 14;
    public static final int TYPE_FM_TUNER = 16;
    public static final int TYPE_HDMI = 9;
    public static final int TYPE_HDMI_ARC = 10;
    public static final int TYPE_HDMI_EARC = 29;
    public static final int TYPE_HEARING_AID = 23;
    public static final int TYPE_IP = 20;
    public static final int TYPE_LINE_ANALOG = 5;
    public static final int TYPE_LINE_DIGITAL = 6;
    public static final int TYPE_MULTICHANNEL_GROUP = 32;
    public static final int TYPE_REMOTE_SUBMIX = 25;
    public static final int TYPE_TELEPHONY = 18;
    public static final int TYPE_TV_TUNER = 17;
    public static final int TYPE_UNKNOWN = 0;
    public static final int TYPE_USB_ACCESSORY = 12;
    public static final int TYPE_USB_DEVICE = 11;
    public static final int TYPE_USB_HEADSET = 22;
    public static final int TYPE_WIRED_HEADPHONES = 4;
    public static final int TYPE_WIRED_HEADSET = 3;
    // Droiduin: the devices AudioManager and AudioRecord report: the built-in microphone and
    // speaker, which stand for PipeWire's default source and sink (any rate; 16-bit and float,
    // mono or stereo). The desktop has no earpiece: calls play on the speaker.
    static final AudioDeviceInfo BUILTIN_MIC = new AudioDeviceInfo(1, TYPE_BUILTIN_MIC, true);
    static final AudioDeviceInfo BUILTIN_SPEAKER =
            new AudioDeviceInfo(2, TYPE_BUILTIN_SPEAKER, false);

    private final int mId;
    private final int mType;
    private final boolean mSource;

    private AudioDeviceInfo(int id, int type, boolean source) {
        mId = id;
        mType = type;
        mSource = source;
    }
    public String getAddress() {
        return "";
    }
    public java.util.List<android.media.AudioDescriptor> getAudioDescriptors() {
        // No EDID or short audio descriptors: neither device is HDMI.
        return new java.util.ArrayList<>();
    }
    public java.util.List<android.media.AudioProfile> getAudioProfiles() {
        java.util.List<AudioProfile> out = new java.util.ArrayList<>();
        for (int encoding : getEncodings()) {
            out.add(new AudioProfile(encoding, getSampleRates(), getChannelMasks(),
                    getChannelIndexMasks(), AudioProfile.AUDIO_ENCAPSULATION_TYPE_NONE));
        }
        return out;
    }
    public int[] getChannelCounts() {
        return new int[] {1, 2};
    }
    public int[] getChannelIndexMasks() {
        return new int[0];
    }
    public int[] getChannelMasks() {
        return mSource
                ? new int[] {AudioFormat.CHANNEL_IN_MONO, AudioFormat.CHANNEL_IN_STEREO}
                : new int[] {AudioFormat.CHANNEL_OUT_MONO, AudioFormat.CHANNEL_OUT_STEREO};
    }
    public int[] getEncapsulationMetadataTypes() {
        return new int[0];
    }
    public int[] getEncapsulationModes() {
        return new int[0];
    }
    public int[] getEncodings() {
        return new int[] {AudioFormat.ENCODING_PCM_16BIT, AudioFormat.ENCODING_PCM_FLOAT};
    }
    public int getId() {
        return mId;
    }
    public CharSequence getProductName() {
        return android.os.Build.MODEL;
    }
    public int[] getSampleRates() {
        // Empty: any rate (PipeWire resamples).
        return new int[0];
    }
    public int getSpeakerLayoutChannelMask() {
        return mSource ? AudioFormat.CHANNEL_INVALID : AudioFormat.CHANNEL_OUT_STEREO;
    }
    public int getType() {
        return mType;
    }
    public boolean isSink() {
        return !mSource;
    }
    public boolean isSource() {
        return mSource;
    }
}
