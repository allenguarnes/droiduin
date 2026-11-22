package android.media;

public final class MediaCodecInfo {
    public static final int SECURITY_MODEL_MEMORY_SAFE = 1;
    public static final int SECURITY_MODEL_SANDBOXED = 0;
    // Droiduin: one decoder per type, backed by the system FFmpeg (natives/codec.rs); no
    // encoders. Names are c2.droiduin.<type>.decoder; all are software codecs.
    private final String mName;
    private final CodecCapabilities mCaps;

    MediaCodecInfo(String name, String mime) {
        mName = name;
        mCaps = CodecCapabilities.forType(mime);
    }
    public String getCanonicalName() {
        return mName;
    }
    public android.media.MediaCodecInfo.CodecCapabilities getCapabilitiesForType(String p0) {
        if (p0 == null || !p0.equalsIgnoreCase(mCaps.mMime)) {
            throw new IllegalArgumentException("codec does not support type");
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
        return false;
    }
    public boolean isHardwareAccelerated() {
        return false;
    }
    public boolean isSoftwareOnly() {
        return true;
    }
    public boolean isVendor() {
        return false;
    }
    public static final class AudioCapabilities {
        private static final int[] RATES = {8000, 11025, 12000, 16000, 22050, 24000, 32000,
                44100, 48000, 64000, 88200, 96000};
        private final int mMaxChannels;

        AudioCapabilities(int maxChannels) {
            mMaxChannels = maxChannels;
        }
        public android.util.Range<java.lang.Integer> getBitrateRange() {
            throw new droiduin.NotImplemented("android.media.MediaCodecInfo.AudioCapabilities#getBitrateRange()");
        }
        public android.util.Range<java.lang.Integer>[] getInputChannelCountRanges() {
            throw new droiduin.NotImplemented("android.media.MediaCodecInfo.AudioCapabilities#getInputChannelCountRanges()");
        }
        public int getMaxInputChannelCount() {
            return mMaxChannels;
        }
        public int getMinInputChannelCount() {
            return 1;
        }
        public android.util.Range<java.lang.Integer>[] getSupportedSampleRateRanges() {
            throw new droiduin.NotImplemented("android.media.MediaCodecInfo.AudioCapabilities#getSupportedSampleRateRanges()");
        }
        public int[] getSupportedSampleRates() {
            return RATES.clone();
        }
        public boolean isSampleRateSupported(int p0) {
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

        public CodecCapabilities() {
            this(null, new CodecProfileLevel[0]);
        }

        private CodecCapabilities(String mime, CodecProfileLevel[] levels) {
            mMime = mime;
            profileLevels = levels;
            boolean video = mime != null && mime.startsWith("video/");
            colorFormats = video
                    ? new int[] {COLOR_FormatYUV420Flexible, COLOR_FormatYUV420Planar}
                    : new int[0];
            mAudio = mime != null && mime.startsWith("audio/")
                    ? new AudioCapabilities(mime.equals("audio/3gpp")
                            || mime.equals("audio/amr-wb") ? 1 : 8)
                    : null;
            mVideo = video ? new VideoCapabilities() : null;
        }

        /** Capabilities of our decoder for {@code mime}. */
        static CodecCapabilities forType(String mime) {
            return new CodecCapabilities(mime, CodecProfileLevel.forType(mime));
        }
        public static android.media.MediaCodecInfo.CodecCapabilities createFromProfileLevel(String p0, int p1, int p2) {
            for (MediaCodecInfo info : MediaCodecList.decoders()) {
                if (info.mCaps.mMime.equalsIgnoreCase(p0)) {
                    CodecProfileLevel pl = new CodecProfileLevel();
                    pl.profile = p1;
                    pl.level = p2;
                    return new CodecCapabilities(info.mCaps.mMime, new CodecProfileLevel[] {pl});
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
            return null;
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
            return mVideo != null && FEATURE_AdaptivePlayback.equals(p0);
        }
        public boolean isFormatSupported(android.media.MediaFormat p0) {
            String mime = p0.getString(MediaFormat.KEY_MIME);
            if (mime != null && !mime.equalsIgnoreCase(mMime)) {
                return false;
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

        /** What FFmpeg's decoder for {@code mime} handles, at the highest level we claim. */
        static CodecProfileLevel[] forType(String mime) {
            switch (mime) {
                case "audio/mp4a-latm":
                    return of(0, AACObjectLC, AACObjectHE, AACObjectHE_PS, AACObjectLD,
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
        EncoderCapabilities() {
        }
        public android.util.Range<java.lang.Integer> getComplexityRange() {
            throw new droiduin.NotImplemented("android.media.MediaCodecInfo.EncoderCapabilities#getComplexityRange()");
        }
        public android.util.Range<java.lang.Integer> getQualityRange() {
            throw new droiduin.NotImplemented("android.media.MediaCodecInfo.EncoderCapabilities#getQualityRange()");
        }
        public boolean isBitrateModeSupported(int p0) {
            throw new droiduin.NotImplemented("android.media.MediaCodecInfo.EncoderCapabilities#isBitrateModeSupported(int)");
        }
    }
    public static final class VideoCapabilities {
        /** Largest frame we claim (8K), in pixels per side. */
        private static final int MAX_SIZE = 8192;

        VideoCapabilities() {
        }
        public boolean areSizeAndRateSupported(int p0, int p1, double p2) {
            return isSizeSupported(p0, p1) && p2 >= 0 && p2 <= 960;
        }
        public android.util.Range<java.lang.Double> getAchievableFrameRatesFor(int p0, int p1) {
            throw new droiduin.NotImplemented("android.media.MediaCodecInfo.VideoCapabilities#getAchievableFrameRatesFor(int,int)");
        }
        public android.util.Range<java.lang.Integer> getBitrateRange() {
            throw new droiduin.NotImplemented("android.media.MediaCodecInfo.VideoCapabilities#getBitrateRange()");
        }
        public int getHeightAlignment() {
            return 2;
        }
        public android.util.Range<java.lang.Integer> getSupportedFrameRates() {
            throw new droiduin.NotImplemented("android.media.MediaCodecInfo.VideoCapabilities#getSupportedFrameRates()");
        }
        public android.util.Range<java.lang.Double> getSupportedFrameRatesFor(int p0, int p1) {
            throw new droiduin.NotImplemented("android.media.MediaCodecInfo.VideoCapabilities#getSupportedFrameRatesFor(int,int)");
        }
        public android.util.Range<java.lang.Integer> getSupportedHeights() {
            throw new droiduin.NotImplemented("android.media.MediaCodecInfo.VideoCapabilities#getSupportedHeights()");
        }
        public android.util.Range<java.lang.Integer> getSupportedHeightsFor(int p0) {
            throw new droiduin.NotImplemented("android.media.MediaCodecInfo.VideoCapabilities#getSupportedHeightsFor(int)");
        }
        public java.util.List<android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint> getSupportedPerformancePoints() {
            return null;
        }
        public android.util.Range<java.lang.Integer> getSupportedWidths() {
            throw new droiduin.NotImplemented("android.media.MediaCodecInfo.VideoCapabilities#getSupportedWidths()");
        }
        public android.util.Range<java.lang.Integer> getSupportedWidthsFor(int p0) {
            throw new droiduin.NotImplemented("android.media.MediaCodecInfo.VideoCapabilities#getSupportedWidthsFor(int)");
        }
        public int getWidthAlignment() {
            return 2;
        }
        public boolean isSizeSupported(int p0, int p1) {
            return p0 >= 2 && p1 >= 2 && p0 <= MAX_SIZE && p1 <= MAX_SIZE
                    && p0 % 2 == 0 && p1 % 2 == 0;
        }
        public static final class PerformancePoint {
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint FHD_100 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint FHD_120 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint FHD_200 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint FHD_24 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint FHD_240 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint FHD_25 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint FHD_30 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint FHD_50 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint FHD_60 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint HD_100 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint HD_120 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint HD_200 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint HD_24 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint HD_240 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint HD_25 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint HD_30 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint HD_50 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint HD_60 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint SD_24 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint SD_25 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint SD_30 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint SD_48 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint SD_50 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint SD_60 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint UHD_100 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint UHD_120 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint UHD_200 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint UHD_24 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint UHD_240 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint UHD_25 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint UHD_30 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint UHD_50 = null;
            public static final android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint UHD_60 = null;
            public PerformancePoint(int p0, int p1, int p2) {
                throw new droiduin.NotImplemented("android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint#<init>(int,int,int)");
            }
            public boolean covers(android.media.MediaFormat p0) {
                throw new droiduin.NotImplemented("android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint#covers(android.media.MediaFormat)");
            }
            public boolean covers(android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint p0) {
                throw new droiduin.NotImplemented("android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint#covers(android.media.MediaCodecInfo.VideoCapabilities.PerformancePoint)");
            }
        }
    }
}
