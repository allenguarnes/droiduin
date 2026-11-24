package android.hardware.camera2;

/** Camera failures: the reason code, as AOSP's. */
public class CameraAccessException extends android.util.AndroidException {
    public static final int CAMERA_DISABLED = 1;
    public static final int CAMERA_DISCONNECTED = 2;
    public static final int CAMERA_ERROR = 3;
    public static final int CAMERA_IN_USE = 4;
    public static final int MAX_CAMERAS_IN_USE = 5;

    private final int mReason;

    public CameraAccessException(int problem) {
        this(problem, null, null);
    }

    public CameraAccessException(int problem, String message) {
        this(problem, message, null);
    }

    public CameraAccessException(int problem, String message, Throwable cause) {
        super(message != null ? message : describe(problem), cause);
        mReason = problem;
    }

    public CameraAccessException(int problem, Throwable cause) {
        this(problem, null, cause);
    }

    public final int getReason() {
        return mReason;
    }

    private static String describe(int problem) {
        switch (problem) {
            case CAMERA_DISABLED:
                return "The camera is disabled";
            case CAMERA_DISCONNECTED:
                return "The camera device is no longer available";
            case CAMERA_IN_USE:
                return "The camera device is in use";
            case MAX_CAMERAS_IN_USE:
                return "The maximum number of cameras are open";
            default:
                return "The camera device has encountered an error";
        }
    }
}
