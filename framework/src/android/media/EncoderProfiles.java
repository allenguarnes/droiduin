package android.media;

/**
 * The encoder settings of a camcorder profile ({@link CamcorderProfile#getAll}): one H.264
 * video profile and one AAC audio profile in MP4, as {@link CamcorderProfile} makes them.
 */
public final class EncoderProfiles {
    private final int mDuration;
    private final int mFileFormat;
    private final java.util.List<VideoProfile> mVideo;
    private final java.util.List<AudioProfile> mAudio;

    EncoderProfiles(int duration, int fileFormat, java.util.List<VideoProfile> video,
            java.util.List<AudioProfile> audio) {
        mDuration = duration;
        mFileFormat = fileFormat;
        mVideo = java.util.Collections.unmodifiableList(video);
        mAudio = java.util.Collections.unmodifiableList(audio);
    }

    /** The profiles of camcorder profile {@code p}. */
    static EncoderProfiles of(CamcorderProfile p) {
        return new EncoderProfiles(p.duration, p.fileFormat,
                java.util.Collections.singletonList(new VideoProfile(p.videoCodec,
                        MediaFormat.MIMETYPE_VIDEO_AVC, p.videoFrameWidth, p.videoFrameHeight,
                        p.videoFrameRate, p.videoBitRate,
                        MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)),
                java.util.Collections.singletonList(new AudioProfile(p.audioCodec,
                        MediaFormat.MIMETYPE_AUDIO_AAC, p.audioBitRate, p.audioSampleRate,
                        p.audioChannels, MediaCodecInfo.CodecProfileLevel.AACObjectLC)));
    }

    public java.util.List<android.media.EncoderProfiles.AudioProfile> getAudioProfiles() {
        return mAudio;
    }
    public int getDefaultDurationSeconds() {
        return mDuration;
    }
    public int getRecommendedFileFormat() {
        return mFileFormat;
    }
    public java.util.List<android.media.EncoderProfiles.VideoProfile> getVideoProfiles() {
        return mVideo;
    }

    public static final class AudioProfile {
        private final int mCodec;
        private final String mMediaType;
        private final int mBitrate;
        private final int mSampleRate;
        private final int mChannels;
        private final int mProfile;

        AudioProfile(int codec, String mediaType, int bitrate, int sampleRate, int channels,
                int profile) {
            mCodec = codec;
            mMediaType = mediaType;
            mBitrate = bitrate;
            mSampleRate = sampleRate;
            mChannels = channels;
            mProfile = profile;
        }
        public int getBitrate() {
            return mBitrate;
        }
        public int getChannels() {
            return mChannels;
        }
        public int getCodec() {
            return mCodec;
        }
        public String getMediaType() {
            return mMediaType;
        }
        public int getProfile() {
            return mProfile;
        }
        public int getSampleRate() {
            return mSampleRate;
        }
    }

    public static final class VideoProfile {
        public static final int HDR_DOLBY_VISION = 4;
        public static final int HDR_HDR10 = 2;
        public static final int HDR_HDR10PLUS = 3;
        public static final int HDR_HLG = 1;
        public static final int HDR_NONE = 0;
        public static final int YUV_420 = 0;
        public static final int YUV_422 = 1;
        public static final int YUV_444 = 2;
        private final int mCodec;
        private final String mMediaType;
        private final int mWidth;
        private final int mHeight;
        private final int mFrameRate;
        private final int mBitrate;
        private final int mProfile;

        VideoProfile(int codec, String mediaType, int width, int height, int frameRate,
                int bitrate, int profile) {
            mCodec = codec;
            mMediaType = mediaType;
            mWidth = width;
            mHeight = height;
            mFrameRate = frameRate;
            mBitrate = bitrate;
            mProfile = profile;
        }
        public int getBitDepth() {
            return 8;
        }
        public int getBitrate() {
            return mBitrate;
        }
        public int getChromaSubsampling() {
            return YUV_420;
        }
        public int getCodec() {
            return mCodec;
        }
        public int getFrameRate() {
            return mFrameRate;
        }
        public int getHdrFormat() {
            return HDR_NONE;
        }
        public int getHeight() {
            return mHeight;
        }
        public String getMediaType() {
            return mMediaType;
        }
        public int getProfile() {
            return mProfile;
        }
        public int getWidth() {
            return mWidth;
        }
    }
}
