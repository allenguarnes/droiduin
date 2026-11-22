package android.speech;

/** Speech recognition: no recognition service is installed, so none is available. */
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
    SpeechRecognizer() {
    }
    public void cancel() {
        throw new droiduin.NotImplemented("android.speech.SpeechRecognizer#cancel()");
    }
    public void checkRecognitionSupport(android.content.Intent p0, java.util.concurrent.Executor p1, android.speech.RecognitionSupportCallback p2) {
        throw new droiduin.NotImplemented("android.speech.SpeechRecognizer#checkRecognitionSupport(android.content.Intent,java.util.concurrent.Executor,android.speech.RecognitionSupportCallback)");
    }
    public static android.speech.SpeechRecognizer createOnDeviceSpeechRecognizer(android.content.Context p0) {
        throw new droiduin.NotImplemented("android.speech.SpeechRecognizer#createOnDeviceSpeechRecognizer(android.content.Context)");
    }
    public static android.speech.SpeechRecognizer createSpeechRecognizer(android.content.Context p0) {
        throw new droiduin.NotImplemented("android.speech.SpeechRecognizer#createSpeechRecognizer(android.content.Context)");
    }
    public static android.speech.SpeechRecognizer createSpeechRecognizer(android.content.Context p0, android.content.ComponentName p1) {
        throw new droiduin.NotImplemented("android.speech.SpeechRecognizer#createSpeechRecognizer(android.content.Context,android.content.ComponentName)");
    }
    public void destroy() {
        throw new droiduin.NotImplemented("android.speech.SpeechRecognizer#destroy()");
    }
    public static boolean isOnDeviceRecognitionAvailable(android.content.Context p0) {
        return false;
    }
    public static boolean isRecognitionAvailable(android.content.Context p0) {
        return false;
    }
    public void setRecognitionListener(android.speech.RecognitionListener p0) {
        throw new droiduin.NotImplemented("android.speech.SpeechRecognizer#setRecognitionListener(android.speech.RecognitionListener)");
    }
    public void startListening(android.content.Intent p0) {
        throw new droiduin.NotImplemented("android.speech.SpeechRecognizer#startListening(android.content.Intent)");
    }
    public void stopListening() {
        throw new droiduin.NotImplemented("android.speech.SpeechRecognizer#stopListening()");
    }
    public void triggerModelDownload(android.content.Intent p0) {
        throw new droiduin.NotImplemented("android.speech.SpeechRecognizer#triggerModelDownload(android.content.Intent)");
    }
    public void triggerModelDownload(android.content.Intent p0, java.util.concurrent.Executor p1, android.speech.ModelDownloadListener p2) {
        throw new droiduin.NotImplemented("android.speech.SpeechRecognizer#triggerModelDownload(android.content.Intent,java.util.concurrent.Executor,android.speech.ModelDownloadListener)");
    }
}
