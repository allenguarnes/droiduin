package android.media;

public final class AudioFormat implements android.os.Parcelable {
    @Deprecated public static final int CHANNEL_CONFIGURATION_DEFAULT = 1;
    @Deprecated public static final int CHANNEL_CONFIGURATION_INVALID = 0;
    @Deprecated public static final int CHANNEL_CONFIGURATION_MONO = 2;
    @Deprecated public static final int CHANNEL_CONFIGURATION_STEREO = 3;
    public static final int CHANNEL_INVALID = 0;
    public static final int CHANNEL_IN_BACK = 32;
    public static final int CHANNEL_IN_BACK_PROCESSED = 512;
    public static final int CHANNEL_IN_DEFAULT = 1;
    public static final int CHANNEL_IN_FRONT = 16;
    public static final int CHANNEL_IN_FRONT_PROCESSED = 256;
    public static final int CHANNEL_IN_LEFT = 4;
    public static final int CHANNEL_IN_LEFT_PROCESSED = 64;
    public static final int CHANNEL_IN_MONO = 16;
    public static final int CHANNEL_IN_PRESSURE = 1024;
    public static final int CHANNEL_IN_RIGHT = 8;
    public static final int CHANNEL_IN_RIGHT_PROCESSED = 128;
    public static final int CHANNEL_IN_STEREO = 12;
    public static final int CHANNEL_IN_VOICE_DNLINK = 32768;
    public static final int CHANNEL_IN_VOICE_UPLINK = 16384;
    public static final int CHANNEL_IN_X_AXIS = 2048;
    public static final int CHANNEL_IN_Y_AXIS = 4096;
    public static final int CHANNEL_IN_Z_AXIS = 8192;
    public static final int CHANNEL_OUT_5POINT1 = 252;
    public static final int CHANNEL_OUT_5POINT1POINT2 = 3145980;
    public static final int CHANNEL_OUT_5POINT1POINT4 = 737532;
    public static final int CHANNEL_OUT_6POINT1 = 1276;
    @Deprecated public static final int CHANNEL_OUT_7POINT1 = 1020;
    public static final int CHANNEL_OUT_7POINT1POINT2 = 3152124;
    public static final int CHANNEL_OUT_7POINT1POINT4 = 743676;
    public static final int CHANNEL_OUT_7POINT1_SURROUND = 6396;
    public static final int CHANNEL_OUT_9POINT1POINT4 = 202070268;
    public static final int CHANNEL_OUT_9POINT1POINT6 = 205215996;
    public static final int CHANNEL_OUT_BACK_CENTER = 1024;
    public static final int CHANNEL_OUT_BACK_LEFT = 64;
    public static final int CHANNEL_OUT_BACK_RIGHT = 128;
    public static final int CHANNEL_OUT_BOTTOM_FRONT_CENTER = 8388608;
    public static final int CHANNEL_OUT_BOTTOM_FRONT_LEFT = 4194304;
    public static final int CHANNEL_OUT_BOTTOM_FRONT_RIGHT = 16777216;
    public static final int CHANNEL_OUT_DEFAULT = 1;
    public static final int CHANNEL_OUT_FRONT_CENTER = 16;
    public static final int CHANNEL_OUT_FRONT_LEFT = 4;
    public static final int CHANNEL_OUT_FRONT_LEFT_OF_CENTER = 256;
    public static final int CHANNEL_OUT_FRONT_RIGHT = 8;
    public static final int CHANNEL_OUT_FRONT_RIGHT_OF_CENTER = 512;
    public static final int CHANNEL_OUT_FRONT_WIDE_LEFT = 67108864;
    public static final int CHANNEL_OUT_FRONT_WIDE_RIGHT = 134217728;
    public static final int CHANNEL_OUT_LOW_FREQUENCY = 32;
    public static final int CHANNEL_OUT_LOW_FREQUENCY_2 = 33554432;
    public static final int CHANNEL_OUT_MONO = 4;
    public static final int CHANNEL_OUT_QUAD = 204;
    public static final int CHANNEL_OUT_SIDE_LEFT = 2048;
    public static final int CHANNEL_OUT_SIDE_RIGHT = 4096;
    public static final int CHANNEL_OUT_STEREO = 12;
    public static final int CHANNEL_OUT_SURROUND = 1052;
    public static final int CHANNEL_OUT_TOP_BACK_CENTER = 262144;
    public static final int CHANNEL_OUT_TOP_BACK_LEFT = 131072;
    public static final int CHANNEL_OUT_TOP_BACK_RIGHT = 524288;
    public static final int CHANNEL_OUT_TOP_CENTER = 8192;
    public static final int CHANNEL_OUT_TOP_FRONT_CENTER = 32768;
    public static final int CHANNEL_OUT_TOP_FRONT_LEFT = 16384;
    public static final int CHANNEL_OUT_TOP_FRONT_RIGHT = 65536;
    public static final int CHANNEL_OUT_TOP_SIDE_LEFT = 1048576;
    public static final int CHANNEL_OUT_TOP_SIDE_RIGHT = 2097152;
    public static final android.os.Parcelable.Creator<android.media.AudioFormat> CREATOR = null;
    public static final int ENCODING_AAC_ELD = 15;
    public static final int ENCODING_AAC_HE_V1 = 11;
    public static final int ENCODING_AAC_HE_V2 = 12;
    public static final int ENCODING_AAC_LC = 10;
    public static final int ENCODING_AAC_XHE = 16;
    public static final int ENCODING_AC3 = 5;
    public static final int ENCODING_AC4 = 17;
    public static final int ENCODING_AC4_L4 = 32;
    public static final int ENCODING_DEFAULT = 1;
    public static final int ENCODING_DOLBY_MAT = 19;
    public static final int ENCODING_DOLBY_TRUEHD = 14;
    public static final int ENCODING_DRA = 28;
    public static final int ENCODING_DSD = 31;
    public static final int ENCODING_DTS = 7;
    public static final int ENCODING_DTS_HD = 8;
    public static final int ENCODING_DTS_HD_MA = 29;
    @Deprecated public static final int ENCODING_DTS_UHD = 27;
    public static final int ENCODING_DTS_UHD_P1 = 27;
    public static final int ENCODING_DTS_UHD_P2 = 30;
    public static final int ENCODING_E_AC3 = 6;
    public static final int ENCODING_E_AC3_JOC = 18;
    public static final int ENCODING_IAMF_BASE_ENHANCED_PROFILE_AAC = 42;
    public static final int ENCODING_IAMF_BASE_ENHANCED_PROFILE_FLAC = 43;
    public static final int ENCODING_IAMF_BASE_ENHANCED_PROFILE_OPUS = 41;
    public static final int ENCODING_IAMF_BASE_ENHANCED_PROFILE_PCM = 44;
    public static final int ENCODING_IAMF_BASE_PROFILE_AAC = 38;
    public static final int ENCODING_IAMF_BASE_PROFILE_FLAC = 39;
    public static final int ENCODING_IAMF_BASE_PROFILE_OPUS = 37;
    public static final int ENCODING_IAMF_BASE_PROFILE_PCM = 40;
    public static final int ENCODING_IAMF_SIMPLE_PROFILE_AAC = 34;
    public static final int ENCODING_IAMF_SIMPLE_PROFILE_FLAC = 35;
    public static final int ENCODING_IAMF_SIMPLE_PROFILE_OPUS = 33;
    public static final int ENCODING_IAMF_SIMPLE_PROFILE_PCM = 36;
    public static final int ENCODING_IEC61937 = 13;
    public static final int ENCODING_INVALID = 0;
    public static final int ENCODING_MP3 = 9;
    public static final int ENCODING_MPEGH_BL_L3 = 23;
    public static final int ENCODING_MPEGH_BL_L4 = 24;
    public static final int ENCODING_MPEGH_LC_L3 = 25;
    public static final int ENCODING_MPEGH_LC_L4 = 26;
    public static final int ENCODING_OPUS = 20;
    public static final int ENCODING_PCM_16BIT = 2;
    public static final int ENCODING_PCM_24BIT_PACKED = 21;
    public static final int ENCODING_PCM_32BIT = 22;
    public static final int ENCODING_PCM_8BIT = 3;
    public static final int ENCODING_PCM_FLOAT = 4;
    public static final int SAMPLE_RATE_UNSPECIFIED = 0;
    private final int mEncoding;
    private final int mSampleRate;
    private final int mChannelMask;
    private final int mChannelIndexMask;

    AudioFormat() {
        this(ENCODING_DEFAULT, SAMPLE_RATE_UNSPECIFIED, CHANNEL_INVALID, 0);
    }

    private AudioFormat(int encoding, int sampleRate, int channelMask, int channelIndexMask) {
        mEncoding = encoding;
        mSampleRate = sampleRate;
        mChannelMask = channelMask;
        mChannelIndexMask = channelIndexMask;
    }

    /** Output channels for a channel mask (also the deprecated configurations 1..3). */
    static int channelCountFromOutMask(int mask) {
        switch (mask) {
            case CHANNEL_OUT_DEFAULT:
            case CHANNEL_CONFIGURATION_STEREO:
                return 2;
            case CHANNEL_CONFIGURATION_MONO:
                return 1;
            default:
                return Integer.bitCount(mask);
        }
    }

    /** Bytes per sample for a PCM encoding, or 0 if not PCM. */
    static int bytesPerSample(int encoding) {
        switch (encoding) {
            case ENCODING_PCM_8BIT:
                return 1;
            case ENCODING_PCM_16BIT:
            case ENCODING_DEFAULT:
                return 2;
            case ENCODING_PCM_24BIT_PACKED:
                return 3;
            case ENCODING_PCM_32BIT:
            case ENCODING_PCM_FLOAT:
                return 4;
            default:
                return 0;
        }
    }

    public int describeContents() {
        return 0;
    }
    public int getChannelCount() {
        int count = Integer.bitCount(mChannelIndexMask);
        if (count == 0 && mChannelMask != CHANNEL_INVALID) {
            count = channelCountFromOutMask(mChannelMask);
        }
        return count;
    }
    public int getChannelIndexMask() {
        return mChannelIndexMask;
    }
    public int getChannelMask() {
        return mChannelMask;
    }
    public int getEncoding() {
        return mEncoding;
    }
    public int getFrameSizeInBytes() {
        int bytes = bytesPerSample(mEncoding);
        return bytes == 0 ? 1 : bytes * Math.max(1, getChannelCount());
    }
    public int getSampleRate() {
        return mSampleRate;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.media.AudioFormat#writeToParcel(android.os.Parcel,int)");
    }
    @Override
    public boolean equals(Object o) {
        if (!(o instanceof AudioFormat)) {
            return false;
        }
        AudioFormat f = (AudioFormat) o;
        return mEncoding == f.mEncoding && mSampleRate == f.mSampleRate
                && mChannelMask == f.mChannelMask && mChannelIndexMask == f.mChannelIndexMask;
    }
    @Override
    public int hashCode() {
        return java.util.Objects.hash(mEncoding, mSampleRate, mChannelMask, mChannelIndexMask);
    }
    @Override
    public String toString() {
        return "AudioFormat: encoding=" + mEncoding + " sampleRate=" + mSampleRate
                + " channelMask=0x" + Integer.toHexString(mChannelMask)
                + " channelIndexMask=0x" + Integer.toHexString(mChannelIndexMask);
    }
    public static class Builder {
        private int mEncoding = ENCODING_DEFAULT;
        private int mSampleRate = SAMPLE_RATE_UNSPECIFIED;
        private int mChannelMask = CHANNEL_INVALID;
        private int mChannelIndexMask = 0;

        public Builder() {
        }
        public Builder(android.media.AudioFormat p0) {
            mEncoding = p0.mEncoding;
            mSampleRate = p0.mSampleRate;
            mChannelMask = p0.mChannelMask;
            mChannelIndexMask = p0.mChannelIndexMask;
        }
        public android.media.AudioFormat build() {
            return new AudioFormat(mEncoding == ENCODING_DEFAULT ? ENCODING_PCM_16BIT : mEncoding,
                    mSampleRate, mChannelMask, mChannelIndexMask);
        }
        public android.media.AudioFormat.Builder setChannelIndexMask(int p0) {
            if (p0 == 0) {
                throw new IllegalArgumentException("Invalid zero channel index mask");
            }
            mChannelIndexMask = p0;
            return this;
        }
        public android.media.AudioFormat.Builder setChannelMask(int p0) {
            if (p0 == CHANNEL_INVALID) {
                throw new IllegalArgumentException("Invalid zero channel mask");
            }
            mChannelMask = p0;
            return this;
        }
        public android.media.AudioFormat.Builder setEncoding(int p0) throws java.lang.IllegalArgumentException {
            if (p0 != ENCODING_DEFAULT && p0 < 1) {
                throw new IllegalArgumentException("Invalid encoding " + p0);
            }
            mEncoding = p0;
            return this;
        }
        public android.media.AudioFormat.Builder setSampleRate(int p0) throws java.lang.IllegalArgumentException {
            if ((p0 < 4000 || p0 > 192000) && p0 != SAMPLE_RATE_UNSPECIFIED) {
                throw new IllegalArgumentException("Invalid sample rate " + p0);
            }
            mSampleRate = p0;
            return this;
        }
    }
}
