package android.media;

/**
 * Camcorder profiles: H.264 + AAC in MP4, for each standard size a camera has (exactly), when
 * the system FFmpeg has both encoders (MediaCodecList). Otherwise no camera has a profile:
 * hasProfile is false and get answers as AOSP does for a missing one. High-speed qualities have
 * none; time-lapse ones mirror the regular sizes.
 */
public class CamcorderProfile {
    public static final int QUALITY_1080P = 6;
    public static final int QUALITY_2160P = 8;
    public static final int QUALITY_2K = 12;
    public static final int QUALITY_480P = 4;
    public static final int QUALITY_4KDCI = 10;
    public static final int QUALITY_720P = 5;
    public static final int QUALITY_8KUHD = 13;
    public static final int QUALITY_CIF = 3;
    public static final int QUALITY_HIGH = 1;
    public static final int QUALITY_HIGH_SPEED_1080P = 2004;
    public static final int QUALITY_HIGH_SPEED_2160P = 2005;
    public static final int QUALITY_HIGH_SPEED_480P = 2002;
    public static final int QUALITY_HIGH_SPEED_4KDCI = 2008;
    public static final int QUALITY_HIGH_SPEED_720P = 2003;
    public static final int QUALITY_HIGH_SPEED_CIF = 2006;
    public static final int QUALITY_HIGH_SPEED_HIGH = 2001;
    public static final int QUALITY_HIGH_SPEED_LOW = 2000;
    public static final int QUALITY_HIGH_SPEED_VGA = 2007;
    public static final int QUALITY_LOW = 0;
    public static final int QUALITY_QCIF = 2;
    public static final int QUALITY_QHD = 11;
    public static final int QUALITY_QVGA = 7;
    public static final int QUALITY_TIME_LAPSE_1080P = 1006;
    public static final int QUALITY_TIME_LAPSE_2160P = 1008;
    public static final int QUALITY_TIME_LAPSE_2K = 1012;
    public static final int QUALITY_TIME_LAPSE_480P = 1004;
    public static final int QUALITY_TIME_LAPSE_4KDCI = 1010;
    public static final int QUALITY_TIME_LAPSE_720P = 1005;
    public static final int QUALITY_TIME_LAPSE_8KUHD = 1013;
    public static final int QUALITY_TIME_LAPSE_CIF = 1003;
    public static final int QUALITY_TIME_LAPSE_HIGH = 1001;
    public static final int QUALITY_TIME_LAPSE_LOW = 1000;
    public static final int QUALITY_TIME_LAPSE_QCIF = 1002;
    public static final int QUALITY_TIME_LAPSE_QHD = 1011;
    public static final int QUALITY_TIME_LAPSE_QVGA = 1007;
    public static final int QUALITY_TIME_LAPSE_VGA = 1009;
    public static final int QUALITY_VGA = 9;
    public int audioBitRate;
    public int audioChannels;
    public int audioCodec;
    public int audioSampleRate;
    public int duration;
    public int fileFormat;
    public int quality;
    public int videoBitRate;
    public int videoCodec;
    public int videoFrameHeight;
    public int videoFrameRate;
    public int videoFrameWidth;
    CamcorderProfile() {
    }

    /** Width and height of each quality from QUALITY_QCIF to QUALITY_8KUHD (index = quality). */
    private static final int[][] SIZES = {
        null, null, {176, 144}, {352, 288}, {720, 480}, {1280, 720}, {1920, 1080}, {320, 240},
        {3840, 2160}, {640, 480}, {4096, 2160}, {2560, 1440}, {2048, 1080}, {7680, 4320},
    };

    private static void checkQuality(int quality) {
        if (!((quality >= QUALITY_LOW && quality <= QUALITY_8KUHD)
                || (quality >= QUALITY_TIME_LAPSE_LOW && quality <= QUALITY_TIME_LAPSE_8KUHD)
                || (quality >= QUALITY_HIGH_SPEED_LOW
                        && quality <= QUALITY_HIGH_SPEED_4KDCI))) {
            throw new IllegalArgumentException("Unsupported quality level: " + quality);
        }
    }

    /** The camera {@code cameraId}, or null. */
    private static android.hardware.camera2.impl.Cameras.Info camera(int cameraId) {
        android.hardware.camera2.impl.Cameras.Info[] list =
                android.hardware.camera2.impl.Cameras.list();
        return cameraId >= 0 && cameraId < list.length ? list[cameraId] : null;
    }

    /** The camera's frame rates at the quality's size (index into its sizes), or -1. */
    private static int sizeIndex(android.hardware.camera2.impl.Cameras.Info cam, int quality) {
        int q = quality >= QUALITY_TIME_LAPSE_LOW && quality <= QUALITY_TIME_LAPSE_8KUHD
                ? quality - QUALITY_TIME_LAPSE_LOW : quality;
        if (q > QUALITY_8KUHD) {
            return -1; // high speed
        }
        if (q == QUALITY_LOW || q == QUALITY_HIGH) {
            int best = -1;
            long bestArea = 0;
            for (int i = QUALITY_QCIF; i <= QUALITY_8KUHD; i++) {
                int at = sizeIndex(cam, i);
                if (at < 0) {
                    continue;
                }
                long area = (long) cam.sizes[at].getWidth() * cam.sizes[at].getHeight();
                if (best < 0 || (q == QUALITY_HIGH ? area > bestArea : area < bestArea)) {
                    best = at;
                    bestArea = area;
                }
            }
            return best;
        }
        for (int i = 0; i < cam.sizes.length; i++) {
            if (cam.sizes[i].getWidth() == SIZES[q][0] && cam.sizes[i].getHeight() == SIZES[q][1]) {
                return i;
            }
        }
        return -1;
    }

    /** Both encoders a profile names exist. */
    private static boolean encoders() {
        return MediaCodecList.encoderForType(MediaFormat.MIMETYPE_VIDEO_AVC) != null
                && MediaCodecList.encoderForType(MediaFormat.MIMETYPE_AUDIO_AAC) != null;
    }

    /** The profile of camera {@code cameraId} at {@code quality}, or null. */
    private static CamcorderProfile make(int cameraId, int quality) {
        android.hardware.camera2.impl.Cameras.Info cam = camera(cameraId);
        int at = cam == null ? -1 : sizeIndex(cam, quality);
        if (at < 0 || !encoders()) {
            return null;
        }
        CamcorderProfile p = new CamcorderProfile();
        int[] rates = cam.fps[at];
        p.quality = quality;
        p.duration = 30;
        p.fileFormat = MediaRecorder.OutputFormat.MPEG_4;
        p.videoCodec = MediaRecorder.VideoEncoder.H264;
        p.videoFrameWidth = cam.sizes[at].getWidth();
        p.videoFrameHeight = cam.sizes[at].getHeight();
        p.videoFrameRate = Math.min(30, rates[rates.length - 1]);
        // About a quarter bit per pixel.
        p.videoBitRate = (int) Math.min(Integer.MAX_VALUE,
                (long) p.videoFrameWidth * p.videoFrameHeight * p.videoFrameRate / 4);
        p.audioCodec = MediaRecorder.AudioEncoder.AAC;
        p.audioBitRate = 128000;
        p.audioSampleRate = 48000;
        p.audioChannels = 1;
        return p;
    }

    /** The first back-facing camera's id, or -1 (the first camera faces the front). */
    private static int backCamera() {
        int count = android.hardware.Camera.getNumberOfCameras();
        android.hardware.Camera.CameraInfo info = new android.hardware.Camera.CameraInfo();
        for (int i = 0; i < count; i++) {
            android.hardware.Camera.getCameraInfo(i, info);
            if (info.facing == android.hardware.Camera.CameraInfo.CAMERA_FACING_BACK) {
                return i;
            }
        }
        return -1;
    }

    @Deprecated public static android.media.CamcorderProfile get(int p0) {
        int back = backCamera();
        return back < 0 ? null : get(back, p0);
    }
    @Deprecated public static android.media.CamcorderProfile get(int p0, int p1) {
        checkQuality(p1);
        CamcorderProfile p = make(p0, p1);
        if (p == null) {
            // AOSP's answer when the device lists no profile for the camera.
            throw new RuntimeException("Error retrieving camcorder profile params");
        }
        return p;
    }
    public static android.media.EncoderProfiles getAll(String p0, int p1) {
        checkQuality(p1);
        int id;
        try {
            id = Integer.parseInt(p0);
        } catch (NumberFormatException e) {
            return null;
        }
        CamcorderProfile p = make(id, p1);
        return p == null ? null : EncoderProfiles.of(p);
    }
    public static boolean hasProfile(int p0) {
        int back = backCamera();
        return back >= 0 && hasProfile(back, p0);
    }
    public static boolean hasProfile(int p0, int p1) {
        return make(p0, p1) != null;
    }
}
