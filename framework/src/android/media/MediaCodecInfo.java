/*
 * Copyright (C) 2012 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
// Derived from AOSP frameworks/base/media/java/android/media/MediaCodecInfo.java @ android-15.0.0_r36 (VideoCapabilities.PerformancePoint, VideoCapabilities.findClosestSize and estimateFrameRatesFor)

package android.media;

public final class MediaCodecInfo {
    public static final int SECURITY_MODEL_MEMORY_SAFE = 1;
    public static final int SECURITY_MODEL_SANDBOXED = 0;
    // Droiduin: up to two decoders per type (hardware: VA-API or NVDEC, for the
    // video types the machine's probe decoded; then software) and up to two encoders per type
    // (hardware: NVENC, Vulkan Video, VA-API or QSV; then software), backed by the system
    // FFmpeg (natives/codec.rs, natives/encoder.rs). Names are c2.droiduin.<type>.decoder,
    // c2.droiduin.<type>.<api>.decoder, c2.droiduin.<type>.encoder and
    // c2.droiduin.<type>.<accel>.encoder. Hardware codecs are listed only when they work
    // here, and a hardware decoder claims only the sizes and rates the probe measured.
    private final String mName;
    private final CodecCapabilities mCaps;
    private final boolean mEncoder;
    private final boolean mHardware;
    /** The FFmpeg encoder behind an encoder, else null. */
    private final String mFfmpeg;

    /** A software decoder. */
    MediaCodecInfo(String name, String mime) {
        mName = name;
        mCaps = CodecCapabilities.forType(mime);
        mEncoder = false;
        mHardware = false;
        mFfmpeg = null;
    }

    /**
     * A hardware video decoder proven at {@code sizes}: {@code WxH=measured/claimed} frames
     * per second per picture size the machine's probe decoded, ascending
     * ({@code NativeCodec.nHardwareDecoders}).
     */
    MediaCodecInfo(String name, String mime, String sizes) {
        mName = name;
        mCaps = CodecCapabilities.forHardwareDecoder(mime, sizes);
        mEncoder = false;
        mHardware = true;
        mFfmpeg = null;
    }

    /**
     * An encoder over FFmpeg encoder {@code ffmpeg}, with bitrate modes {@code modes} and
     * (video) frame sizes from {@code minWidth} x {@code minHeight} to {@code maxSize} per side.
     */
    MediaCodecInfo(String name, String mime, String ffmpeg, boolean hardware, int modes,
            int minWidth, int minHeight, int maxSize) {
        mName = name;
        mCaps = CodecCapabilities.forEncoder(mime, modes, minWidth, minHeight, maxSize);
        mEncoder = true;
        mHardware = hardware;
        mFfmpeg = ffmpeg;
    }

    /** The FFmpeg encoder name, null for a decoder. */
    String ffmpegName() {
        return mFfmpeg;
    }
    public String getCanonicalName() {
        return mName;
    }
    public android.media.MediaCodecInfo.CodecCapabilities getCapabilitiesForType(String p0) {
        if (p0 == null || !p0.equalsIgnoreCase(mCaps.mMime)) {
            throw new IllegalArgumentException("codec does not support type");
        }
        if (!mEncoder && mCaps.mMime.startsWith("video/")) {
            // A player picks its video decoder (ExoPlayer does so through this, not
            // MediaExtractor): it is configured soon.
            NativeCodec.nVideoComing();
        }
        return mCaps;
    }
    public String getName() {
        return mName;
    }
    public int getSecurityModel() {
        return SECURITY_MODEL_SANDBOXED;
    }
    public String[] getSupportedTypes() {
        return new String[] {mCaps.mMime};
    }
    public boolean isAlias() {
        return false;
    }
    public boolean isEncoder() {
        return mEncoder;
    }
    public boolean isHardwareAccelerated() {
        return mHardware;
    }
    public boolean isSoftwareOnly() {
        return !mHardware;
    }
    public boolean isVendor() {
        return mHardware;
    }
    public static final class AudioCapabilities {
        private static final int[] RATES = {8000, 11025, 12000, 16000, 22050, 24000, 32000,
                44100, 48000, 64000, 88200, 96000};
        private final int mMaxChannels;
        private final android.util.Range<Integer> mBitrates;
        /** An encoder's sample rates; null: a decoder's 1-192000 Hz. */
        private final int[] mRates;

        AudioCapabilities(String mime, int maxChannels) {
            this(mime, maxChannels, null);
        }

        private AudioCapabilities(String mime, int maxChannels, int[] rates) {
            mMaxChannels = maxChannels;
            mBitrates = bitrates(mime);
            mRates = rates;
        }

        /** What our encoder of {@code mime} takes. */
        static AudioCapabilities forEncoder(String mime) {
            switch (mime) {
                case MediaFormat.MIMETYPE_AUDIO_AMR_NB:
                    return new AudioCapabilities(mime, 1, new int[] {8000});
                case MediaFormat.MIMETYPE_AUDIO_OPUS:
                    return new AudioCapabilities(mime, 2,
                            new int[] {8000, 12000, 16000, 24000, 48000});
                default:
                    return new AudioCapabilities(mime, 6, RATES);
            }
        }

        /** AOSP's platform bitrate limits per type (AudioCapabilities.applyLevelLimits). */
        private static android.util.Range<Integer> bitrates(String mime) {
            switch (mime) {
                case MediaFormat.MIMETYPE_AUDIO_MPEG:
                    return android.util.Range.create(8000, 320000);
                case MediaFormat.MIMETYPE_AUDIO_AMR_NB:
                    return android.util.Range.create(4750, 12200);
                case MediaFormat.MIMETYPE_AUDIO_AMR_WB:
                    return android.util.Range.create(6600, 23850);
                case MediaFormat.MIMETYPE_AUDIO_AAC:
                    return android.util.Range.create(8000, 510000);
                case MediaFormat.MIMETYPE_AUDIO_VORBIS:
                    return android.util.Range.create(32000, 500000);
                case MediaFormat.MIMETYPE_AUDIO_OPUS:
                    return android.util.Range.create(6000, 510000);
                case MediaFormat.MIMETYPE_AUDIO_RAW:
                    return android.util.Range.create(1, 10000000);
                case MediaFormat.MIMETYPE_AUDIO_G711_ALAW:
                case MediaFormat.MIMETYPE_AUDIO_G711_MLAW:
                    return android.util.Range.create(64000, 64000);
                case MediaFormat.MIMETYPE_AUDIO_MSGSM:
                    return android.util.Range.create(13000, 13000);
                default:
                    return android.util.Range.create(0, Integer.MAX_VALUE);
            }
        }
        public android.util.Range<java.lang.Integer> getBitrateRange() {
            return mBitrates;
        }
        @SuppressWarnings("unchecked")
        public android.util.Range<java.lang.Integer>[] getInputChannelCountRanges() {
            return new android.util.Range[] {android.util.Range.create(1, mMaxChannels)};
        }
        public int getMaxInputChannelCount() {
            return mMaxChannels;
        }
        public int getMinInputChannelCount() {
            return 1;
        }
        @SuppressWarnings("unchecked")
        public android.util.Range<java.lang.Integer>[] getSupportedSampleRateRanges() {
            if (mRates != null) {
                android.util.Range<Integer>[] out = new android.util.Range[mRates.length];
                for (int i = 0; i < mRates.length; i++) {
                    out[i] = android.util.Range.create(mRates[i], mRates[i]);
                }
                return out;
            }
            // The FFmpeg decoders take any rate isSampleRateSupported accepts.
            return new android.util.Range[] {android.util.Range.create(1, 192000)};
        }
        public int[] getSupportedSampleRates() {
            return (mRates != null ? mRates : RATES).clone();
        }
        public boolean isSampleRateSupported(int p0) {
            if (mRates != null) {
                for (int r : mRates) {
                    if (r == p0) {
                        return true;
                    }
                }
                return false;
            }
            return p0 >= 1 && p0 <= 192000;
        }
    }
    public static final class CodecCapabilities {
        @Deprecated public static final int COLOR_Format12bitRGB444 = 3;
        @Deprecated public static final int COLOR_Format16bitARGB1555 = 5;
        @Deprecated public static final int COLOR_Format16bitARGB4444 = 4;
        @Deprecated public static final int COLOR_Format16bitBGR565 = 7;
        public static final int COLOR_Format16bitRGB565 = 6;
        @Deprecated public static final int COLOR_Format18BitBGR666 = 41;
        @Deprecated public static final int COLOR_Format18bitARGB1665 = 9;
        @Deprecated public static final int COLOR_Format18bitRGB666 = 8;
        @Deprecated public static final int COLOR_Format19bitARGB1666 = 10;
        @Deprecated public static final int COLOR_Format24BitABGR6666 = 43;
        @Deprecated public static final int COLOR_Format24BitARGB6666 = 42;
        @Deprecated public static final int COLOR_Format24bitARGB1887 = 13;
        public static final int COLOR_Format24bitBGR888 = 12;
        @Deprecated public static final int COLOR_Format24bitRGB888 = 11;
        @Deprecated public static final int COLOR_Format25bitARGB1888 = 14;
        public static final int COLOR_Format32bitABGR2101010 = 2130750114;
        public static final int COLOR_Format32bitABGR8888 = 2130747392;
        @Deprecated public static final int COLOR_Format32bitARGB8888 = 16;
        @Deprecated public static final int COLOR_Format32bitBGRA8888 = 15;
        public static final int COLOR_Format64bitABGRFloat = 2130710294;
        @Deprecated public static final int COLOR_Format8bitRGB332 = 2;
        @Deprecated public static final int COLOR_FormatCbYCrY = 27;
        @Deprecated public static final int COLOR_FormatCrYCbY = 28;
        public static final int COLOR_FormatL16 = 36;
        @Deprecated public static final int COLOR_FormatL2 = 33;
        @Deprecated public static final int COLOR_FormatL24 = 37;
        @Deprecated public static final int COLOR_FormatL32 = 38;
        @Deprecated public static final int COLOR_FormatL4 = 34;
        public static final int COLOR_FormatL8 = 35;
        @Deprecated public static final int COLOR_FormatMonochrome = 1;
        public static final int COLOR_FormatRGBAFlexible = 2134288520;
        public static final int COLOR_FormatRGBFlexible = 2134292616;
        public static final int COLOR_FormatRawBayer10bit = 31;
        public static final int COLOR_FormatRawBayer8bit = 30;
        public static final int COLOR_FormatRawBayer8bitcompressed = 32;
        public static final int COLOR_FormatSurface = 2130708361;
        @Deprecated public static final int COLOR_FormatYCbYCr = 25;
        @Deprecated public static final int COLOR_FormatYCrYCb = 26;
        @Deprecated public static final int COLOR_FormatYUV411PackedPlanar = 18;
        @Deprecated public static final int COLOR_FormatYUV411Planar = 17;
        public static final int COLOR_FormatYUV420Flexible = 2135033992;
        @Deprecated public static final int COLOR_FormatYUV420PackedPlanar = 20;
        @Deprecated public static final int COLOR_FormatYUV420PackedSemiPlanar = 39;
        @Deprecated public static final int COLOR_FormatYUV420Planar = 19;
        @Deprecated public static final int COLOR_FormatYUV420SemiPlanar = 21;
        public static final int COLOR_FormatYUV422Flexible = 2135042184;
        @Deprecated public static final int COLOR_FormatYUV422PackedPlanar = 23;
        @Deprecated public static final int COLOR_FormatYUV422PackedSemiPlanar = 40;
        @Deprecated public static final int COLOR_FormatYUV422Planar = 22;
        @Deprecated public static final int COLOR_FormatYUV422SemiPlanar = 24;
        public static final int COLOR_FormatYUV444Flexible = 2135181448;
        @Deprecated public static final int COLOR_FormatYUV444Interleaved = 29;
        public static final int COLOR_FormatYUVP010 = 54;
        public static final int COLOR_FormatYUVP210 = 60;
        @Deprecated public static final int COLOR_QCOM_FormatYUV420SemiPlanar = 2141391872;
        @Deprecated public static final int COLOR_TI_FormatYUV420PackedSemiPlanar = 2130706688;
        public static final String FEATURE_AdaptivePlayback = "adaptive-playback";
        public static final String FEATURE_DetachedSurface = "detached-surface";
        public static final String FEATURE_DynamicColorAspects = "dynamic-color-aspects";
        public static final String FEATURE_DynamicTimestamp = "dynamic-timestamp";
        public static final String FEATURE_EncodingStatistics = "encoding-statistics";
        public static final String FEATURE_FrameParsing = "frame-parsing";
        public static final String FEATURE_HdrEditing = "hdr-editing";
        public static final String FEATURE_HlgEditing = "hlg-editing";
        public static final String FEATURE_IntraRefresh = "intra-refresh";
        public static final String FEATURE_LowLatency = "low-latency";
        public static final String FEATURE_MultipleFrames = "multiple-frames";
        public static final String FEATURE_PartialFrame = "partial-frame";
        public static final String FEATURE_QpBounds = "qp-bounds";
        public static final String FEATURE_Roi = "region-of-interest";
        public static final String FEATURE_SecurePlayback = "secure-playback";
        public static final String FEATURE_TunneledPlayback = "tunneled-playback";
        public int[] colorFormats;
        public android.media.MediaCodecInfo.CodecProfileLevel[] profileLevels;
        final String mMime;
        private final AudioCapabilities mAudio;
        private final VideoCapabilities mVideo;
        private final EncoderCapabilities mEncoder;

        public CodecCapabilities() {
            this(null, new CodecProfileLevel[0], -1);
        }

        /** {@code encoderModes}: an encoder's bitrate modes (bit per mode), -1 for a decoder. */
        private CodecCapabilities(String mime, CodecProfileLevel[] levels, int encoderModes) {
            this(mime, levels, encoderModes, new VideoCapabilities());
        }

        private CodecCapabilities(String mime, CodecProfileLevel[] levels, int encoderModes,
                VideoCapabilities video) {
            mMime = mime;
            profileLevels = levels;
            boolean isVideo = mime != null && mime.startsWith("video/");
            boolean encoder = encoderModes >= 0;
            colorFormats = !isVideo ? new int[0]
                    : encoder ? new int[] {COLOR_FormatYUV420Flexible, COLOR_FormatYUV420Planar,
                            COLOR_FormatYUV420SemiPlanar, COLOR_FormatSurface}
                    : new int[] {COLOR_FormatYUV420Flexible, COLOR_FormatYUV420Planar};
            boolean audio = mime != null && mime.startsWith("audio/");
            mAudio = !audio ? null
                    : encoder ? AudioCapabilities.forEncoder(mime)
                    : new AudioCapabilities(mime, mime.equals("audio/3gpp")
                            || mime.equals("audio/amr-wb") ? 1 : 8);
            mVideo = isVideo ? video : null;
            mEncoder = encoder ? new EncoderCapabilities(encoderModes) : null;
        }

        /** Capabilities of our software decoder for {@code mime}. */
        static CodecCapabilities forType(String mime) {
            return new CodecCapabilities(mime, CodecProfileLevel.forType(mime), -1);
        }

        /** Capabilities of a hardware decoder for {@code mime} proven at {@code sizes}. */
        static CodecCapabilities forHardwareDecoder(String mime, String sizes) {
            return new CodecCapabilities(mime, CodecProfileLevel.forType(mime), -1,
                    VideoCapabilities.measured(sizes));
        }

        /**
         * Capabilities of our encoder for {@code mime} with bitrate modes {@code modes} and
         * video frame sizes {@code minWidth} x {@code minHeight} to {@code maxSize} per side.
         */
        static CodecCapabilities forEncoder(String mime, int modes, int minWidth, int minHeight,
                int maxSize) {
            return new CodecCapabilities(mime, CodecProfileLevel.forEncoder(mime, maxSize), modes,
                    new VideoCapabilities(minWidth, minHeight, maxSize));
        }
        public static android.media.MediaCodecInfo.CodecCapabilities createFromProfileLevel(String p0, int p1, int p2) {
            for (MediaCodecInfo info : MediaCodecList.decoders()) {
                if (info.mCaps.mMime.equalsIgnoreCase(p0)) {
                    CodecProfileLevel pl = new CodecProfileLevel();
                    pl.profile = p1;
                    pl.level = p2;
                    return new CodecCapabilities(info.mCaps.mMime, new CodecProfileLevel[] {pl},
                            -1);
                }
            }
            return null;
        }
        public android.media.MediaCodecInfo.AudioCapabilities getAudioCapabilities() {
            return mAudio;
        }
        public android.media.MediaFormat getDefaultFormat() {
            MediaFormat f = new MediaFormat();
            f.setString(MediaFormat.KEY_MIME, mMime);
            return f;
        }
        public android.media.MediaCodecInfo.EncoderCapabilities getEncoderCapabilities() {
            return mEncoder;
        }
        public int getMaxSupportedInstances() {
            return 32;
        }
        public String getMimeType() {
            return mMime;
        }
        public android.media.MediaCodecInfo.VideoCapabilities getVideoCapabilities() {
            return mVideo;
        }
        public boolean isFeatureRequired(String p0) {
            return false;
        }
        public boolean isFeatureSupported(String p0) {
            // Resolution changes mid-stream need no reconfiguration (FFmpeg reallocates).
            return mVideo != null && mEncoder == null && FEATURE_AdaptivePlayback.equals(p0);
        }
        private boolean hasProfile(int profile) {
            for (CodecProfileLevel pl : profileLevels) {
                if (pl.profile == profile) {
                    return true;
                }
            }
            return false;
        }
        public boolean isFormatSupported(android.media.MediaFormat p0) {
            String mime = p0.getString(MediaFormat.KEY_MIME);
            if (mime != null && !mime.equalsIgnoreCase(mMime)) {
                return false;
            }
            if (mEncoder != null) {
                if (p0.containsKey(MediaFormat.KEY_BITRATE_MODE) && !mEncoder.isBitrateModeSupported(
                        p0.getInteger(MediaFormat.KEY_BITRATE_MODE))) {
                    return false;
                }
                if (p0.containsKey(MediaFormat.KEY_PROFILE) && !hasProfile(
                        p0.getInteger(MediaFormat.KEY_PROFILE))) {
                    return false;
                }
            }
            if (mAudio != null) {
                int rate = p0.getInteger(MediaFormat.KEY_SAMPLE_RATE, 0);
                int ch = p0.getInteger(MediaFormat.KEY_CHANNEL_COUNT, 0);
                return (rate == 0 || mAudio.isSampleRateSupported(rate))
                        && ch <= mAudio.getMaxInputChannelCount();
            }
            if (mVideo != null) {
                int w = p0.getInteger(MediaFormat.KEY_WIDTH, 0);
                int h = p0.getInteger(MediaFormat.KEY_HEIGHT, 0);
                return (w == 0 && h == 0) || mVideo.isSizeSupported(w, h);
            }
            return true;
        }
    }
    public static final class CodecProfileLevel {
        public static final int AACObjectELD = 39;
        public static final int AACObjectERLC = 17;
        public static final int AACObjectERScalable = 20;
        public static final int AACObjectHE = 5;
        public static final int AACObjectHE_PS = 29;
        public static final int AACObjectLC = 2;
        public static final int AACObjectLD = 23;
        public static final int AACObjectLTP = 4;
        public static final int AACObjectMain = 1;
        public static final int AACObjectSSR = 3;
        public static final int AACObjectScalable = 6;
        public static final int AACObjectXHE = 42;
        public static final int AC4Level0 = 1;
        public static final int AC4Level1 = 2;
        public static final int AC4Level2 = 4;
        public static final int AC4Level3 = 8;
        public static final int AC4Level4 = 16;
        public static final int AC4Profile00 = 257;
        public static final int AC4Profile10 = 513;
        public static final int AC4Profile11 = 514;
        public static final int AC4Profile21 = 1026;
        public static final int AC4Profile22 = 1028;
        public static final int APVLevel11Band0 = 513;
        public static final int APVLevel11Band1 = 514;
        public static final int APVLevel11Band2 = 516;
        public static final int APVLevel11Band3 = 520;
        public static final int APVLevel1Band0 = 257;
        public static final int APVLevel1Band1 = 258;
        public static final int APVLevel1Band2 = 260;
        public static final int APVLevel1Band3 = 264;
        public static final int APVLevel21Band0 = 2049;
        public static final int APVLevel21Band1 = 2050;
        public static final int APVLevel21Band2 = 2052;
        public static final int APVLevel21Band3 = 2056;
        public static final int APVLevel2Band0 = 1025;
        public static final int APVLevel2Band1 = 1026;
        public static final int APVLevel2Band2 = 1028;
        public static final int APVLevel2Band3 = 1032;
        public static final int APVLevel31Band0 = 8193;
        public static final int APVLevel31Band1 = 8194;
        public static final int APVLevel31Band2 = 8196;
        public static final int APVLevel31Band3 = 8200;
        public static final int APVLevel3Band0 = 4097;
        public static final int APVLevel3Band1 = 4098;
        public static final int APVLevel3Band2 = 4100;
        public static final int APVLevel3Band3 = 4104;
        public static final int APVLevel41Band0 = 32769;
        public static final int APVLevel41Band1 = 32770;
        public static final int APVLevel41Band2 = 32772;
        public static final int APVLevel41Band3 = 32776;
        public static final int APVLevel4Band0 = 16385;
        public static final int APVLevel4Band1 = 16386;
        public static final int APVLevel4Band2 = 16388;
        public static final int APVLevel4Band3 = 16392;
        public static final int APVLevel51Band0 = 131073;
        public static final int APVLevel51Band1 = 131074;
        public static final int APVLevel51Band2 = 131076;
        public static final int APVLevel51Band3 = 131080;
        public static final int APVLevel5Band0 = 65537;
        public static final int APVLevel5Band1 = 65538;
        public static final int APVLevel5Band2 = 65540;
        public static final int APVLevel5Band3 = 65544;
        public static final int APVLevel61Band0 = 524289;
        public static final int APVLevel61Band1 = 524290;
        public static final int APVLevel61Band2 = 524292;
        public static final int APVLevel61Band3 = 524296;
        public static final int APVLevel6Band0 = 262145;
        public static final int APVLevel6Band1 = 262146;
        public static final int APVLevel6Band2 = 262148;
        public static final int APVLevel6Band3 = 262152;
        public static final int APVLevel71Band0 = 2097153;
        public static final int APVLevel71Band1 = 2097154;
        public static final int APVLevel71Band2 = 2097156;
        public static final int APVLevel71Band3 = 2097160;
        public static final int APVLevel7Band0 = 1048577;
        public static final int APVLevel7Band1 = 1048578;
        public static final int APVLevel7Band2 = 1048580;
        public static final int APVLevel7Band3 = 1048584;
        public static final int APVProfile422_10 = 1;
        public static final int APVProfile422_10HDR10 = 4096;
        public static final int APVProfile422_10HDR10Plus = 8192;
        public static final int AV1Level2 = 1;
        public static final int AV1Level21 = 2;
        public static final int AV1Level22 = 4;
        public static final int AV1Level23 = 8;
        public static final int AV1Level3 = 16;
        public static final int AV1Level31 = 32;
        public static final int AV1Level32 = 64;
        public static final int AV1Level33 = 128;
        public static final int AV1Level4 = 256;
        public static final int AV1Level41 = 512;
        public static final int AV1Level42 = 1024;
        public static final int AV1Level43 = 2048;
        public static final int AV1Level5 = 4096;
        public static final int AV1Level51 = 8192;
        public static final int AV1Level52 = 16384;
        public static final int AV1Level53 = 32768;
        public static final int AV1Level6 = 65536;
        public static final int AV1Level61 = 131072;
        public static final int AV1Level62 = 262144;
        public static final int AV1Level63 = 524288;
        public static final int AV1Level7 = 1048576;
        public static final int AV1Level71 = 2097152;
        public static final int AV1Level72 = 4194304;
        public static final int AV1Level73 = 8388608;
        public static final int AV1ProfileMain10 = 2;
        public static final int AV1ProfileMain10HDR10 = 4096;
        public static final int AV1ProfileMain10HDR10Plus = 8192;
        public static final int AV1ProfileMain8 = 1;
        public static final int AVCLevel1 = 1;
        public static final int AVCLevel11 = 4;
        public static final int AVCLevel12 = 8;
        public static final int AVCLevel13 = 16;
        public static final int AVCLevel1b = 2;
        public static final int AVCLevel2 = 32;
        public static final int AVCLevel21 = 64;
        public static final int AVCLevel22 = 128;
        public static final int AVCLevel3 = 256;
        public static final int AVCLevel31 = 512;
        public static final int AVCLevel32 = 1024;
        public static final int AVCLevel4 = 2048;
        public static final int AVCLevel41 = 4096;
        public static final int AVCLevel42 = 8192;
        public static final int AVCLevel5 = 16384;
        public static final int AVCLevel51 = 32768;
        public static final int AVCLevel52 = 65536;
        public static final int AVCLevel6 = 131072;
        public static final int AVCLevel61 = 262144;
        public static final int AVCLevel62 = 524288;
        public static final int AVCProfileBaseline = 1;
        public static final int AVCProfileConstrainedBaseline = 65536;
        public static final int AVCProfileConstrainedHigh = 524288;
        public static final int AVCProfileExtended = 4;
        public static final int AVCProfileHigh = 8;
        public static final int AVCProfileHigh10 = 16;
        public static final int AVCProfileHigh422 = 32;
        public static final int AVCProfileHigh444 = 64;
        public static final int AVCProfileMain = 2;
        public static final int DTS_HDProfileHRA = 1;
        public static final int DTS_HDProfileLBR = 2;
        public static final int DTS_HDProfileMA = 4;
        public static final int DTS_UHDProfileP1 = 1;
        public static final int DTS_UHDProfileP2 = 2;
        public static final int DolbyVisionLevel8k30 = 1024;
        public static final int DolbyVisionLevel8k60 = 2048;
        public static final int DolbyVisionLevelFhd24 = 4;
        public static final int DolbyVisionLevelFhd30 = 8;
        public static final int DolbyVisionLevelFhd60 = 16;
        public static final int DolbyVisionLevelHd24 = 1;
        public static final int DolbyVisionLevelHd30 = 2;
        public static final int DolbyVisionLevelUhd120 = 512;
        public static final int DolbyVisionLevelUhd24 = 32;
        public static final int DolbyVisionLevelUhd30 = 64;
        public static final int DolbyVisionLevelUhd48 = 128;
        public static final int DolbyVisionLevelUhd60 = 256;
        public static final int DolbyVisionProfileDvav110 = 1024;
        public static final int DolbyVisionProfileDvavPen = 2;
        public static final int DolbyVisionProfileDvavPer = 1;
        public static final int DolbyVisionProfileDvavSe = 512;
        public static final int DolbyVisionProfileDvheDen = 8;
        public static final int DolbyVisionProfileDvheDer = 4;
        public static final int DolbyVisionProfileDvheDtb = 128;
        public static final int DolbyVisionProfileDvheDth = 64;
        public static final int DolbyVisionProfileDvheDtr = 16;
        public static final int DolbyVisionProfileDvheSt = 256;
        public static final int DolbyVisionProfileDvheStn = 32;
        public static final int H263Level10 = 1;
        public static final int H263Level20 = 2;
        public static final int H263Level30 = 4;
        public static final int H263Level40 = 8;
        public static final int H263Level45 = 16;
        public static final int H263Level50 = 32;
        public static final int H263Level60 = 64;
        public static final int H263Level70 = 128;
        public static final int H263ProfileBackwardCompatible = 4;
        public static final int H263ProfileBaseline = 1;
        public static final int H263ProfileH320Coding = 2;
        public static final int H263ProfileHighCompression = 32;
        public static final int H263ProfileHighLatency = 256;
        public static final int H263ProfileISWV2 = 8;
        public static final int H263ProfileISWV3 = 16;
        public static final int H263ProfileInterlace = 128;
        public static final int H263ProfileInternet = 64;
        public static final int HEVCHighTierLevel1 = 2;
        public static final int HEVCHighTierLevel2 = 8;
        public static final int HEVCHighTierLevel21 = 32;
        public static final int HEVCHighTierLevel3 = 128;
        public static final int HEVCHighTierLevel31 = 512;
        public static final int HEVCHighTierLevel4 = 2048;
        public static final int HEVCHighTierLevel41 = 8192;
        public static final int HEVCHighTierLevel5 = 32768;
        public static final int HEVCHighTierLevel51 = 131072;
        public static final int HEVCHighTierLevel52 = 524288;
        public static final int HEVCHighTierLevel6 = 2097152;
        public static final int HEVCHighTierLevel61 = 8388608;
        public static final int HEVCHighTierLevel62 = 33554432;
        public static final int HEVCMainTierLevel1 = 1;
        public static final int HEVCMainTierLevel2 = 4;
        public static final int HEVCMainTierLevel21 = 16;
        public static final int HEVCMainTierLevel3 = 64;
        public static final int HEVCMainTierLevel31 = 256;
        public static final int HEVCMainTierLevel4 = 1024;
        public static final int HEVCMainTierLevel41 = 4096;
        public static final int HEVCMainTierLevel5 = 16384;
        public static final int HEVCMainTierLevel51 = 65536;
        public static final int HEVCMainTierLevel52 = 262144;
        public static final int HEVCMainTierLevel6 = 1048576;
        public static final int HEVCMainTierLevel61 = 4194304;
        public static final int HEVCMainTierLevel62 = 16777216;
        public static final int HEVCProfileMain = 1;
        public static final int HEVCProfileMain10 = 2;
        public static final int HEVCProfileMain10HDR10 = 4096;
        public static final int HEVCProfileMain10HDR10Plus = 8192;
        public static final int HEVCProfileMainStill = 4;
        public static final int IAMFProfileBaseAac = 16908290;
        public static final int IAMFProfileBaseEnhancedAac = 17039362;
        public static final int IAMFProfileBaseEnhancedFlac = 17039364;
        public static final int IAMFProfileBaseEnhancedOpus = 17039361;
        public static final int IAMFProfileBaseEnhancedPcm = 17039368;
        public static final int IAMFProfileBaseFlac = 16908292;
        public static final int IAMFProfileBaseOpus = 16908289;
        public static final int IAMFProfileBasePcm = 16908296;
        public static final int IAMFProfileSimpleAac = 16842754;
        public static final int IAMFProfileSimpleFlac = 16842756;
        public static final int IAMFProfileSimpleOpus = 16842753;
        public static final int IAMFProfileSimplePcm = 16842760;
        public static final int MPEG2LevelH14 = 2;
        public static final int MPEG2LevelHL = 3;
        public static final int MPEG2LevelHP = 4;
        public static final int MPEG2LevelLL = 0;
        public static final int MPEG2LevelML = 1;
        public static final int MPEG2Profile422 = 2;
        public static final int MPEG2ProfileHigh = 5;
        public static final int MPEG2ProfileMain = 1;
        public static final int MPEG2ProfileSNR = 3;
        public static final int MPEG2ProfileSimple = 0;
        public static final int MPEG2ProfileSpatial = 4;
        public static final int MPEG4Level0 = 1;
        public static final int MPEG4Level0b = 2;
        public static final int MPEG4Level1 = 4;
        public static final int MPEG4Level2 = 8;
        public static final int MPEG4Level3 = 16;
        public static final int MPEG4Level3b = 24;
        public static final int MPEG4Level4 = 32;
        public static final int MPEG4Level4a = 64;
        public static final int MPEG4Level5 = 128;
        public static final int MPEG4Level6 = 256;
        public static final int MPEG4ProfileAdvancedCoding = 4096;
        public static final int MPEG4ProfileAdvancedCore = 8192;
        public static final int MPEG4ProfileAdvancedRealTime = 1024;
        public static final int MPEG4ProfileAdvancedScalable = 16384;
        public static final int MPEG4ProfileAdvancedSimple = 32768;
        public static final int MPEG4ProfileBasicAnimated = 256;
        public static final int MPEG4ProfileCore = 4;
        public static final int MPEG4ProfileCoreScalable = 2048;
        public static final int MPEG4ProfileHybrid = 512;
        public static final int MPEG4ProfileMain = 8;
        public static final int MPEG4ProfileNbit = 16;
        public static final int MPEG4ProfileScalableTexture = 32;
        public static final int MPEG4ProfileSimple = 1;
        public static final int MPEG4ProfileSimpleFBA = 128;
        public static final int MPEG4ProfileSimpleFace = 64;
        public static final int MPEG4ProfileSimpleScalable = 2;
        public static final int VP8Level_Version0 = 1;
        public static final int VP8Level_Version1 = 2;
        public static final int VP8Level_Version2 = 4;
        public static final int VP8Level_Version3 = 8;
        public static final int VP8ProfileMain = 1;
        public static final int VP9Level1 = 1;
        public static final int VP9Level11 = 2;
        public static final int VP9Level2 = 4;
        public static final int VP9Level21 = 8;
        public static final int VP9Level3 = 16;
        public static final int VP9Level31 = 32;
        public static final int VP9Level4 = 64;
        public static final int VP9Level41 = 128;
        public static final int VP9Level5 = 256;
        public static final int VP9Level51 = 512;
        public static final int VP9Level52 = 1024;
        public static final int VP9Level6 = 2048;
        public static final int VP9Level61 = 4096;
        public static final int VP9Level62 = 8192;
        public static final int VP9Profile0 = 1;
        public static final int VP9Profile1 = 2;
        public static final int VP9Profile2 = 4;
        public static final int VP9Profile2HDR = 4096;
        public static final int VP9Profile2HDR10Plus = 16384;
        public static final int VP9Profile3 = 8;
        public static final int VP9Profile3HDR = 8192;
        public static final int VP9Profile3HDR10Plus = 32768;
        public int level;
        public int profile;
        public CodecProfileLevel() {
        }

        private static CodecProfileLevel[] of(int level, int... profiles) {
            CodecProfileLevel[] out = new CodecProfileLevel[profiles.length];
            for (int i = 0; i < profiles.length; i++) {
                out[i] = new CodecProfileLevel();
                out[i].profile = profiles[i];
                out[i].level = level;
            }
            return out;
        }

        /**
         * What our encoders of {@code mime} make (FFmpeg profile per Rust encode/setup.rs), at
         * the level of their largest frame ({@code maxSize} per side): 8K encoders (NVENC
         * HEVC and AV1) claim level 6.1.
         */
        static CodecProfileLevel[] forEncoder(String mime, int maxSize) {
            boolean eightK = maxSize >= 8192;
            switch (mime) {
                case "audio/mp4a-latm":
                    return of(0, AACObjectLC);
                case "video/avc":
                    return of(AVCLevel51, AVCProfileConstrainedBaseline, AVCProfileBaseline,
                            AVCProfileMain, AVCProfileHigh, AVCProfileConstrainedHigh);
                case "video/hevc":
                    return of(eightK ? HEVCMainTierLevel61 : HEVCMainTierLevel51,
                            HEVCProfileMain);
                case "video/x-vnd.on2.vp8":
                    return of(VP8Level_Version0, VP8ProfileMain);
                case "video/x-vnd.on2.vp9":
                    return of(VP9Level41, VP9Profile0);
                case "video/av01":
                    return of(eightK ? AV1Level61 : AV1Level41, AV1ProfileMain8);
                default:
                    return new CodecProfileLevel[0];
            }
        }

        /**
         * What FFmpeg's decoder for {@code mime} handles, at the highest level we claim;
         * xHE-AAC only with the system's FDK AAC decoder (FFmpeg's lacks USAC's speech mode).
         */
        static CodecProfileLevel[] forType(String mime) {
            switch (mime) {
                case "audio/mp4a-latm":
                    return NativeCodec.nXheAac()
                            ? of(0, AACObjectLC, AACObjectHE, AACObjectHE_PS, AACObjectLD,
                                    AACObjectELD, AACObjectXHE)
                            : of(0, AACObjectLC, AACObjectHE, AACObjectHE_PS, AACObjectLD,
                                    AACObjectELD);
                case "video/avc":
                    return of(AVCLevel52, AVCProfileConstrainedBaseline, AVCProfileBaseline,
                            AVCProfileMain, AVCProfileHigh, AVCProfileConstrainedHigh);
                case "video/hevc":
                    return of(HEVCMainTierLevel51, HEVCProfileMain, HEVCProfileMain10);
                case "video/x-vnd.on2.vp8":
                    return of(VP8Level_Version3, VP8ProfileMain);
                case "video/x-vnd.on2.vp9":
                    return of(VP9Level51, VP9Profile0, VP9Profile2);
                case "video/av01":
                    return of(AV1Level51, AV1ProfileMain8, AV1ProfileMain10);
                case "video/mp4v-es":
                    return of(MPEG4Level5, MPEG4ProfileSimple, MPEG4ProfileAdvancedSimple);
                case "video/3gpp":
                    return of(H263Level70, H263ProfileBaseline);
                case "video/mpeg2":
                    return of(MPEG2LevelHL, MPEG2ProfileMain);
                default:
                    return new CodecProfileLevel[0];
            }
        }
    }
    public static final class EncoderCapabilities {
        public static final int BITRATE_MODE_CBR = 2;
        public static final int BITRATE_MODE_CBR_FD = 3;
        public static final int BITRATE_MODE_CQ = 0;
        public static final int BITRATE_MODE_VBR = 1;
        /** Supported modes, bit per mode (Rust encoders.rs). */
        private final int mModes;

        EncoderCapabilities(int modes) {
            mModes = modes;
        }
        public android.util.Range<java.lang.Integer> getComplexityRange() {
            // No complexity setting (AOSP: [0, 0] when the codec has none).
            return android.util.Range.create(0, 0);
        }
        public android.util.Range<java.lang.Integer> getQualityRange() {
            // KEY_QUALITY maps onto the encoder's quantizer scale in constant-quality mode.
            return isBitrateModeSupported(BITRATE_MODE_CQ) ? android.util.Range.create(0, 100)
                    : android.util.Range.create(0, 0);
        }
        public boolean isBitrateModeSupported(int p0) {
            return p0 >= BITRATE_MODE_CQ && p0 <= BITRATE_MODE_CBR_FD && (mModes & (1 << p0)) != 0;
        }
    }
    public static final class VideoCapabilities {
        /** Highest frame rate we claim. */
        private static final int MAX_RATE = 960;
        /** Smallest width and height, largest side (software decoders: 2 to 8K). */
        private final int mMinWidth;
        private final int mMinHeight;
        private final int mMax;
        /**
         * A hardware decoder's measurements, else null: the picture sizes this machine's probe
         * decoded, ascending, with the frames per second it measured decoding each (one
         * decoder alone, flat pictures) and the rate claimed from it (a quarter, rounded down
         * to a PerformancePoint rate; 0: none). Nothing beyond them is claimed: no picture with
         * more pixels or a longer side than the largest, and no rate above the claimed rate
         * of the smallest measured size that holds the picture.
         */
        private final int[] mWidths;
        private final int[] mHeights;
        private final int[] mMeasured;
        private final int[] mClaimed;

        VideoCapabilities() {
            this(2, 2, 8192);
        }

        VideoCapabilities(int minWidth, int minHeight, int max) {
            this(minWidth, minHeight, max, null, null, null, null);
        }

        private VideoCapabilities(int minWidth, int minHeight, int max, int[] widths,
                int[] heights, int[] measured, int[] claimed) {
            mMinWidth = minWidth;
            mMinHeight = minHeight;
            mMax = max;
            mWidths = widths;
            mHeights = heights;
            mMeasured = measured;
            mClaimed = claimed;
        }

        /** A hardware decoder's, from {@code WxH=measured/claimed} per size, ascending. */
        static VideoCapabilities measured(String sizes) {
            String[] each = sizes.trim().split(" ");
            int n = each.length;
            int[] w = new int[n];
            int[] h = new int[n];
            int[] measured = new int[n];
            int[] claimed = new int[n];
            int max = 0;
            for (int i = 0; i < n; i++) {
                String[] sizeRate = each[i].split("=");
                String[] size = sizeRate[0].split("x");
                String[] rates = sizeRate[1].split("/");
                w[i] = Integer.parseInt(size[0]);
                h[i] = Integer.parseInt(size[1]);
                measured[i] = Integer.parseInt(rates[0]);
                claimed[i] = Integer.parseInt(rates[1]);
                max = Math.max(max, Math.max(w[i], h[i]));
            }
            return new VideoCapabilities(2, 2, max, w, h, measured, claimed);
        }

        private static int blocks(int width, int height) {
            return ((width + 15) / 16) * ((height + 15) / 16);
        }

        /**
         * The highest rate claimed for a {@code width} x {@code height} picture: that of the
         * smallest measured size with as many blocks (a hardware decoder).
         */
        private int claimedRate(int width, int height) {
            int blocks = blocks(width, height);
            for (int i = 0; i < mWidths.length; i++) {
                if (blocks <= blocks(mWidths[i], mHeights[i])) {
                    return mClaimed[i];
                }
            }
            return 0;
        }

        private android.util.Size findClosestSize(int width, int height) {
            int targetBlockCount = blocks(width, height);
            android.util.Size closestSize = null;
            int minDiff = Integer.MAX_VALUE;
            for (int i = 0; i < mWidths.length; i++) {
                int diff = Math.abs(targetBlockCount - blocks(mWidths[i], mHeights[i]));
                if (diff < minDiff) {
                    minDiff = diff;
                    closestSize = new android.util.Size(mWidths[i], mHeights[i]);
                }
            }
            return closestSize;
        }

        /**
         * AOSP's estimate from the closest measured size, by block count. Droiduin: the
         * measured range of a size is from a quarter to half of the measurement, which was
         * taken on flat pictures (real ones decode 1.5 to 3.5 times slower).
         */
        private android.util.Range<Double> estimateFrameRatesFor(int width, int height) {
            android.util.Size size = findClosestSize(width, height);
            int i = 0;
            while (mWidths[i] != size.getWidth() || mHeights[i] != size.getHeight()) {
                i++;
            }
            double ratio = blocks(size.getWidth(), size.getHeight())
                    / (double) Math.max(blocks(width, height), 1);
            return android.util.Range.create(mMeasured[i] / 4.0 * ratio,
                    mMeasured[i] / 2.0 * ratio);
        }

        public boolean areSizeAndRateSupported(int p0, int p1, double p2) {
            if (!isSizeSupported(p0, p1) || p2 < 0) {
                return false;
            }
            return p2 <= (mWidths != null ? claimedRate(p0, p1) : MAX_RATE);
        }
        public android.util.Range<java.lang.Double> getAchievableFrameRatesFor(int p0, int p1) {
            if (!isSizeSupported(p0, p1)) {
                throw new IllegalArgumentException("unsupported size");
            }
            if (mWidths == null) {
                // AOSP: null when the codec published no measurements, as the software
                // decoders and the encoders don't.
                return null;
            }
            return estimateFrameRatesFor(p0, p1);
        }
        public android.util.Range<java.lang.Integer> getBitrateRange() {
            // AOSP's platform limit (VideoCapabilities.BITRATE_RANGE).
            return android.util.Range.create(0, 500000000);
        }
        public int getHeightAlignment() {
            return 2;
        }
        public android.util.Range<java.lang.Integer> getSupportedFrameRates() {
            // A hardware decoder's highest rate is that of its smallest measured size.
            return android.util.Range.create(0, mWidths != null ? mClaimed[0] : MAX_RATE);
        }
        public android.util.Range<java.lang.Double> getSupportedFrameRatesFor(int p0, int p1) {
            if (!isSizeSupported(p0, p1)) {
                throw new IllegalArgumentException("unsupported size");
            }
            return android.util.Range.create(0.0,
                    (double) (mWidths != null ? claimedRate(p0, p1) : MAX_RATE));
        }
        public android.util.Range<java.lang.Integer> getSupportedHeights() {
            return android.util.Range.create(mMinHeight, mMax);
        }
        public android.util.Range<java.lang.Integer> getSupportedHeightsFor(int p0) {
            if (!isSizeSupported(p0, mMinHeight)) {
                throw new IllegalArgumentException("unsupported width");
            }
            return getSupportedHeights();
        }
        public java.util.List<android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint> getSupportedPerformancePoints() {
            if (mWidths == null) {
                // AOSP: null when the codec published none (software codecs don't).
                return null;
            }
            java.util.List<PerformancePoint> points = new java.util.ArrayList<>();
            for (int i = 0; i < mWidths.length; i++) {
                if (mClaimed[i] > 0) {
                    points.add(new PerformancePoint(mWidths[i], mHeights[i], mClaimed[i]));
                }
            }
            return java.util.Collections.unmodifiableList(points);
        }
        public android.util.Range<java.lang.Integer> getSupportedWidths() {
            return android.util.Range.create(mMinWidth, mMax);
        }
        public android.util.Range<java.lang.Integer> getSupportedWidthsFor(int p0) {
            if (!isSizeSupported(mMinWidth, p0)) {
                throw new IllegalArgumentException("unsupported height");
            }
            return getSupportedWidths();
        }
        public int getWidthAlignment() {
            return 2;
        }
        public boolean isSizeSupported(int p0, int p1) {
            if (mWidths != null) {
                // No more blocks than the largest picture measured (either orientation).
                int last = mWidths.length - 1;
                if (blocks(p0, p1) > blocks(mWidths[last], mHeights[last])) {
                    return false;
                }
            }
            return p0 >= mMinWidth && p1 >= mMinHeight && p0 <= mMax && p1 <= mMax
                    && p0 % 2 == 0 && p1 % 2 == 0;
        }
        public static final class PerformancePoint {

            private static int divUp(int num, int den) {
                return (num + den - 1) / den;
            }

            private static long divUp(long num, int den) {
                return (num + den - 1) / den;
            }

            private static int checkPowerOfTwo(int value, String message) {
                if ((value & (value - 1)) != 0) {
                    throw new IllegalArgumentException(message);
                }
                return value;
            }
            private android.util.Size mBlockSize; // codec block size in macroblocks
            private int mWidth; // width in macroblocks
            private int mHeight; // height in macroblocks
            private int mMaxFrameRate; // max frames per second
            private long mMaxMacroBlockRate; // max macro block rate

            /**
             * Maximum number of macroblocks in the frame.
             *
             * Video frames are conceptually divided into 16-by-16 pixel blocks called macroblocks.
             * Most coding standards operate on these 16-by-16 pixel blocks; thus, codec performance
             * is characterized using such blocks.
             *
             * @hide
             */
            int getMaxMacroBlocks() {
                return saturateLongToInt(mWidth * (long)mHeight);
            }

            /**
             * Maximum frame rate in frames per second.
             *
             * @hide
             */
            int getMaxFrameRate() {
                return mMaxFrameRate;
            }

            /**
             * Maximum number of macroblocks processed per second.
             *
             * @hide
             */
            long getMaxMacroBlockRate() {
                return mMaxMacroBlockRate;
            }

            /** Convert to a debug string */
            public String toString() {
                int blockWidth = 16 * mBlockSize.getWidth();
                int blockHeight = 16 * mBlockSize.getHeight();
                int origRate = (int)divUp(mMaxMacroBlockRate, getMaxMacroBlocks());
                String info = (mWidth * 16) + "x" + (mHeight * 16) + "@" + origRate;
                if (origRate < mMaxFrameRate) {
                    info += ", max " + mMaxFrameRate + "fps";
                }
                if (blockWidth > 16 || blockHeight > 16) {
                    info += ", " + blockWidth + "x" + blockHeight + " blocks";
                }
                return "PerformancePoint(" + info + ")";
            }

            @Override
            public int hashCode() {
                // only max frame rate must equal between performance points that equal to one
                // another
                return mMaxFrameRate;
            }

            /**
             * Create a detailed performance point with custom max frame rate and macroblock size.
             *
             * @param width  frame width in pixels
             * @param height frame height in pixels
             * @param frameRate frames per second for frame width and height
             * @param maxFrameRate maximum frames per second for any frame size
             * @param blockSize block size for codec implementation. Must be powers of two in both
             *        width and height.
             *
             * @throws IllegalArgumentException if the blockSize dimensions are not powers of two.
             *
             * @hide
             */
            PerformancePoint(
                    int width, int height, int frameRate, int maxFrameRate,
                    android.util.Size blockSize) {
                checkPowerOfTwo(blockSize.getWidth(), "block width");
                checkPowerOfTwo(blockSize.getHeight(), "block height");

                mBlockSize = new android.util.Size(divUp(blockSize.getWidth(), 16),
                                      divUp(blockSize.getHeight(), 16));
                // these are guaranteed not to overflow as we decimate by 16
                mWidth = (int)(divUp(Math.max(1L, width),
                                           Math.max(blockSize.getWidth(), 16))
                               * mBlockSize.getWidth());
                mHeight = (int)(divUp(Math.max(1L, height),
                                            Math.max(blockSize.getHeight(), 16))
                                * mBlockSize.getHeight());
                mMaxFrameRate = Math.max(1, Math.max(frameRate, maxFrameRate));
                mMaxMacroBlockRate = Math.max(1, frameRate) * getMaxMacroBlocks();
            }

            /**
             * Convert a performance point to a larger blocksize.
             *
             * @param pp performance point
             * @param blockSize block size for codec implementation
             *
             * @hide
             */
            PerformancePoint(PerformancePoint pp, android.util.Size newBlockSize) {
                this(
                        pp.mWidth * 16, pp.mHeight * 16,
                        // guaranteed not to overflow as these were multiplied at construction
                        (int)divUp(pp.mMaxMacroBlockRate, pp.getMaxMacroBlocks()),
                        pp.mMaxFrameRate,
                        new android.util.Size(Math.max(newBlockSize.getWidth(), pp.mBlockSize.getWidth() * 16),
                                 Math.max(newBlockSize.getHeight(), pp.mBlockSize.getHeight() * 16))
                );
            }

            /**
             * Create a performance point for a given frame size and frame rate.
             *
             * @param width width of the frame in pixels
             * @param height height of the frame in pixels
             * @param frameRate frame rate in frames per second
             */
            public PerformancePoint(int width, int height, int frameRate) {
                this(width, height, frameRate, frameRate /* maxFrameRate */, new android.util.Size(16, 16));
            }

            /** Saturates a long value to int */
            private int saturateLongToInt(long value) {
                if (value < Integer.MIN_VALUE) {
                    return Integer.MIN_VALUE;
                } else if (value > Integer.MAX_VALUE) {
                    return Integer.MAX_VALUE;
                } else {
                    return (int)value;
                }
            }

            /* This method may overflow */
            private int align(int value, int alignment) {
                return divUp(value, alignment) * alignment;
            }

            /** Checks that value is a power of two. */
            private void checkPowerOfTwo2(int value, String description) {
                if (value == 0 || (value & (value - 1)) != 0) {
                    throw new IllegalArgumentException(
                            description + " (" + value + ") must be a power of 2");
                }
            }

            /**
             * Checks whether the performance point covers a media format.
             *
             * @param format Stream format considered
             *
             * @return {@code true} if the performance point covers the format.
             */
            public boolean covers(MediaFormat format) {
                PerformancePoint other = new PerformancePoint(
                        format.getInteger(MediaFormat.KEY_WIDTH, 0),
                        format.getInteger(MediaFormat.KEY_HEIGHT, 0),
                        // safely convert ceil(double) to int through float cast and Math.round
                        Math.round((float)(
                                Math.ceil(format.getNumber(MediaFormat.KEY_FRAME_RATE, 0)
                                        .doubleValue()))));
                return covers(other);
            }

            /**
             * Checks whether the performance point covers another performance point. Use this
             * method to determine if a performance point advertised by a codec covers the
             * performance point required. This method can also be used for loose ordering as this
             * method is transitive.
             *
             * @param other other performance point considered
             *
             * @return {@code true} if the performance point covers the other.
             */
            public boolean covers(PerformancePoint other) {
                // convert performance points to common block size
                android.util.Size commonSize = getCommonBlockSize(other);
                PerformancePoint aligned = new PerformancePoint(this, commonSize);
                PerformancePoint otherAligned = new PerformancePoint(other, commonSize);

                return (aligned.getMaxMacroBlocks() >= otherAligned.getMaxMacroBlocks()
                        && aligned.mMaxFrameRate >= otherAligned.mMaxFrameRate
                        && aligned.mMaxMacroBlockRate >= otherAligned.mMaxMacroBlockRate);
            }

            private android.util.Size getCommonBlockSize(PerformancePoint other) {
                return new android.util.Size(
                        Math.max(mBlockSize.getWidth(), other.mBlockSize.getWidth()) * 16,
                        Math.max(mBlockSize.getHeight(), other.mBlockSize.getHeight()) * 16);
            }

            @Override
            public boolean equals(Object o) {
                if (o instanceof PerformancePoint) {
                    // convert performance points to common block size
                    PerformancePoint other = (PerformancePoint)o;
                    android.util.Size commonSize = getCommonBlockSize(other);
                    PerformancePoint aligned = new PerformancePoint(this, commonSize);
                    PerformancePoint otherAligned = new PerformancePoint(other, commonSize);

                    return (aligned.getMaxMacroBlocks() == otherAligned.getMaxMacroBlocks()
                            && aligned.mMaxFrameRate == otherAligned.mMaxFrameRate
                            && aligned.mMaxMacroBlockRate == otherAligned.mMaxMacroBlockRate);
                }
                return false;
            }

            /** 480p 24fps */
            public static final PerformancePoint SD_24 = new PerformancePoint(720, 480, 24);
            /** 576p 25fps */
            public static final PerformancePoint SD_25 = new PerformancePoint(720, 576, 25);
            /** 480p 30fps */
            public static final PerformancePoint SD_30 = new PerformancePoint(720, 480, 30);
            /** 480p 48fps */
            public static final PerformancePoint SD_48 = new PerformancePoint(720, 480, 48);
            /** 576p 50fps */
            public static final PerformancePoint SD_50 = new PerformancePoint(720, 576, 50);
            /** 480p 60fps */
            public static final PerformancePoint SD_60 = new PerformancePoint(720, 480, 60);

            /** 720p 24fps */
            public static final PerformancePoint HD_24 = new PerformancePoint(1280, 720, 24);
            /** 720p 25fps */
            public static final PerformancePoint HD_25 = new PerformancePoint(1280, 720, 25);
            /** 720p 30fps */
            public static final PerformancePoint HD_30 = new PerformancePoint(1280, 720, 30);
            /** 720p 50fps */
            public static final PerformancePoint HD_50 = new PerformancePoint(1280, 720, 50);
            /** 720p 60fps */
            public static final PerformancePoint HD_60 = new PerformancePoint(1280, 720, 60);
            /** 720p 100fps */
            public static final PerformancePoint HD_100 = new PerformancePoint(1280, 720, 100);
            /** 720p 120fps */
            public static final PerformancePoint HD_120 = new PerformancePoint(1280, 720, 120);
            /** 720p 200fps */
            public static final PerformancePoint HD_200 = new PerformancePoint(1280, 720, 200);
            /** 720p 240fps */
            public static final PerformancePoint HD_240 = new PerformancePoint(1280, 720, 240);

            /** 1080p 24fps */
            public static final PerformancePoint FHD_24 = new PerformancePoint(1920, 1080, 24);
            /** 1080p 25fps */
            public static final PerformancePoint FHD_25 = new PerformancePoint(1920, 1080, 25);
            /** 1080p 30fps */
            public static final PerformancePoint FHD_30 = new PerformancePoint(1920, 1080, 30);
            /** 1080p 50fps */
            public static final PerformancePoint FHD_50 = new PerformancePoint(1920, 1080, 50);
            /** 1080p 60fps */
            public static final PerformancePoint FHD_60 = new PerformancePoint(1920, 1080, 60);
            /** 1080p 100fps */
            public static final PerformancePoint FHD_100 = new PerformancePoint(1920, 1080, 100);
            /** 1080p 120fps */
            public static final PerformancePoint FHD_120 = new PerformancePoint(1920, 1080, 120);
            /** 1080p 200fps */
            public static final PerformancePoint FHD_200 = new PerformancePoint(1920, 1080, 200);
            /** 1080p 240fps */
            public static final PerformancePoint FHD_240 = new PerformancePoint(1920, 1080, 240);

            /** 2160p 24fps */
            public static final PerformancePoint UHD_24 = new PerformancePoint(3840, 2160, 24);
            /** 2160p 25fps */
            public static final PerformancePoint UHD_25 = new PerformancePoint(3840, 2160, 25);
            /** 2160p 30fps */
            public static final PerformancePoint UHD_30 = new PerformancePoint(3840, 2160, 30);
            /** 2160p 50fps */
            public static final PerformancePoint UHD_50 = new PerformancePoint(3840, 2160, 50);
            /** 2160p 60fps */
            public static final PerformancePoint UHD_60 = new PerformancePoint(3840, 2160, 60);
            /** 2160p 100fps */
            public static final PerformancePoint UHD_100 = new PerformancePoint(3840, 2160, 100);
            /** 2160p 120fps */
            public static final PerformancePoint UHD_120 = new PerformancePoint(3840, 2160, 120);
            /** 2160p 200fps */
            public static final PerformancePoint UHD_200 = new PerformancePoint(3840, 2160, 200);
            /** 2160p 240fps */
            public static final PerformancePoint UHD_240 = new PerformancePoint(3840, 2160, 240);
        }
    }
}
