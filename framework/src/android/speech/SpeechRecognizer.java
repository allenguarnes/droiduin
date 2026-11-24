package android.speech;

/**
 * Speech recognition: no recognition service is installed, so none is available. As on an
 * AOSP device without one, recognizers can be created, and starting one (or checking support)
 * reports {@link #ERROR_CLIENT} to the listener on the main thread.
 */
public class SpeechRecognizer {
    public static final String CONFIDENCE_SCORES = "confidence_scores";
    public static final String DETECTED_LANGUAGE = "detected_language";
    public static final int ERROR_AUDIO = 3;
    public static final int ERROR_CANNOT_CHECK_SUPPORT = 14;
    public static final int ERROR_CANNOT_LISTEN_TO_DOWNLOAD_EVENTS = 15;
    public static final int ERROR_CLIENT = 5;
    public static final int ERROR_INSUFFICIENT_PERMISSIONS = 9;
    public static final int ERROR_LANGUAGE_NOT_SUPPORTED = 12;
    public static final int ERROR_LANGUAGE_UNAVAILABLE = 13;
    public static final int ERROR_NETWORK = 2;
    public static final int ERROR_NETWORK_TIMEOUT = 1;
    public static final int ERROR_NO_MATCH = 7;
    public static final int ERROR_RECOGNIZER_BUSY = 8;
    public static final int ERROR_SERVER = 4;
    public static final int ERROR_SERVER_DISCONNECTED = 11;
    public static final int ERROR_SPEECH_TIMEOUT = 6;
    public static final int ERROR_TOO_MANY_REQUESTS = 10;
    public static final String LANGUAGE_DETECTION_CONFIDENCE_LEVEL = "language_detection_confidence_level";
    public static final int LANGUAGE_DETECTION_CONFIDENCE_LEVEL_CONFIDENT = 2;
    public static final int LANGUAGE_DETECTION_CONFIDENCE_LEVEL_HIGHLY_CONFIDENT = 3;
    public static final int LANGUAGE_DETECTION_CONFIDENCE_LEVEL_NOT_CONFIDENT = 1;
    public static final int LANGUAGE_DETECTION_CONFIDENCE_LEVEL_UNKNOWN = 0;
    public static final String LANGUAGE_SWITCH_RESULT = "language_switch_result";
    public static final int LANGUAGE_SWITCH_RESULT_FAILED = 2;
    public static final int LANGUAGE_SWITCH_RESULT_NOT_ATTEMPTED = 0;
    public static final int LANGUAGE_SWITCH_RESULT_SKIPPED_NO_MODEL = 3;
    public static final int LANGUAGE_SWITCH_RESULT_SUCCEEDED = 1;
    public static final String RECOGNITION_PARTS = "recognition_parts";
    public static final String RESULTS_ALTERNATIVES = "results_alternatives";
    public static final String RESULTS_RECOGNITION = "results_recognition";
    public static final String TOP_LOCALE_ALTERNATIVES = "top_locale_alternatives";
    private final android.os.Handler mHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private volatile android.speech.RecognitionListener mListener;

    SpeechRecognizer() {
    }

    private static void checkIsCalledFromMainThread() {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            throw new RuntimeException(
                    "SpeechRecognizer should be used only from the application's main thread");
        }
    }

    /** AOSP connectToSystemService without a recognizer component: the listener gets ERROR_CLIENT. */
    private void reportNoService() {
        mHandler.post(() -> {
            android.speech.RecognitionListener l = mListener;
            if (l != null) {
                l.onError(ERROR_CLIENT);
            }
        });
    }
    public void cancel() {
        checkIsCalledFromMainThread();
    }
    public void checkRecognitionSupport(android.content.Intent p0, java.util.concurrent.Executor p1, android.speech.RecognitionSupportCallback p2) {
        java.util.Objects.requireNonNull(p0, "intent must not be null");
        java.util.Objects.requireNonNull(p2, "listener must not be null");
        reportNoService();
    }
    public static android.speech.SpeechRecognizer createOnDeviceSpeechRecognizer(android.content.Context p0) {
        throw new UnsupportedOperationException("On-device recognition is not available");
    }
    public static android.speech.SpeechRecognizer createSpeechRecognizer(android.content.Context p0) {
        return createSpeechRecognizer(p0, null);
    }
    public static android.speech.SpeechRecognizer createSpeechRecognizer(android.content.Context p0, android.content.ComponentName p1) {
        if (p0 == null) {
            throw new IllegalArgumentException("Context cannot be null");
        }
        checkIsCalledFromMainThread();
        return new SpeechRecognizer();
    }
    public void destroy() {
        mListener = null;
    }
    public static boolean isOnDeviceRecognitionAvailable(android.content.Context p0) {
        return false;
    }
    public static boolean isRecognitionAvailable(android.content.Context p0) {
        return false;
    }
    public void setRecognitionListener(android.speech.RecognitionListener p0) {
        checkIsCalledFromMainThread();
        mListener = p0;
    }
    public void startListening(android.content.Intent p0) {
        if (p0 == null) {
            throw new IllegalArgumentException("intent must not be null");
        }
        checkIsCalledFromMainThread();
        reportNoService();
    }
    public void stopListening() {
        checkIsCalledFromMainThread();
    }
    public void triggerModelDownload(android.content.Intent p0) {
        java.util.Objects.requireNonNull(p0, "intent must not be null");
        reportNoService();
    }
    public void triggerModelDownload(android.content.Intent p0, java.util.concurrent.Executor p1, android.speech.ModelDownloadListener p2) {
        java.util.Objects.requireNonNull(p0, "intent must not be null");
        reportNoService();
    }
}
