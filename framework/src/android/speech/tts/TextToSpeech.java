package android.speech.tts;

/**
 * Speech synthesis on a machine with no engine installed, as Android behaves then: the init
 * listener hears {@link #ERROR}, no language or voice is available, and speaking fails with
 * {@link #ERROR}. Parameters, listeners and sound registrations are accepted.
 */
public class TextToSpeech {
    public static final String ACTION_TTS_QUEUE_PROCESSING_COMPLETED = "android.speech.tts.TTS_QUEUE_PROCESSING_COMPLETED";
    public static final int ERROR = -1;
    public static final int ERROR_INVALID_REQUEST = -8;
    public static final int ERROR_NETWORK = -6;
    public static final int ERROR_NETWORK_TIMEOUT = -7;
    public static final int ERROR_NOT_INSTALLED_YET = -9;
    public static final int ERROR_OUTPUT = -5;
    public static final int ERROR_SERVICE = -4;
    public static final int ERROR_SYNTHESIS = -3;
    public static final int LANG_AVAILABLE = 0;
    public static final int LANG_COUNTRY_AVAILABLE = 1;
    public static final int LANG_COUNTRY_VAR_AVAILABLE = 2;
    public static final int LANG_MISSING_DATA = -1;
    public static final int LANG_NOT_SUPPORTED = -2;
    public static final int QUEUE_ADD = 1;
    public static final int QUEUE_FLUSH = 0;
    public static final int STOPPED = -2;
    public static final int SUCCESS = 0;
    public TextToSpeech(android.content.Context p0, android.speech.tts.TextToSpeech.OnInitListener p1) {
        this(p0, p1, null);
    }
    public TextToSpeech(android.content.Context p0, android.speech.tts.TextToSpeech.OnInitListener p1, String p2) {
        // As AOSP when no engine can be bound: the listener hears ERROR before the constructor
        // returns.
        if (p1 != null) {
            p1.onInit(ERROR);
        }
    }
    public int addEarcon(String p0, String p1, int p2) {
        return SUCCESS;
    }
    @Deprecated public int addEarcon(String p0, String p1) {
        return SUCCESS;
    }
    public int addEarcon(String p0, java.io.File p1) {
        return SUCCESS;
    }
    public int addEarcon(String p0, android.net.Uri p1) {
        return SUCCESS;
    }
    public int addSpeech(String p0, String p1, int p2) {
        return SUCCESS;
    }
    public int addSpeech(CharSequence p0, String p1, int p2) {
        return SUCCESS;
    }
    public int addSpeech(String p0, String p1) {
        return SUCCESS;
    }
    public int addSpeech(CharSequence p0, java.io.File p1) {
        return SUCCESS;
    }
    public int addSpeech(CharSequence p0, android.net.Uri p1) {
        return SUCCESS;
    }
    @Deprecated public boolean areDefaultsEnforced() {
        return false;
    }
    public java.util.Set<java.util.Locale> getAvailableLanguages() {
        return null;
    }
    public String getDefaultEngine() {
        return null;
    }
    @Deprecated public java.util.Locale getDefaultLanguage() {
        return null;
    }
    public android.speech.tts.Voice getDefaultVoice() {
        return null;
    }
    public java.util.List<android.speech.tts.TextToSpeech.EngineInfo> getEngines() {
        return new java.util.ArrayList<>();
    }
    @Deprecated public java.util.Set<java.lang.String> getFeatures(java.util.Locale p0) {
        return null;
    }
    @Deprecated public java.util.Locale getLanguage() {
        return null;
    }
    public static int getMaxSpeechInputLength() {
        return 4000;
    }
    public android.speech.tts.Voice getVoice() {
        return null;
    }
    public java.util.Set<android.speech.tts.Voice> getVoices() {
        return null;
    }
    public int isLanguageAvailable(java.util.Locale p0) {
        return LANG_NOT_SUPPORTED;
    }
    public boolean isSpeaking() {
        return false;
    }
    public int playEarcon(String p0, int p1, android.os.Bundle p2, String p3) {
        return ERROR;
    }
    @Deprecated public int playEarcon(String p0, int p1, java.util.HashMap<java.lang.String, java.lang.String> p2) {
        return ERROR;
    }
    @Deprecated public int playSilence(long p0, int p1, java.util.HashMap<java.lang.String, java.lang.String> p2) {
        return ERROR;
    }
    public int playSilentUtterance(long p0, int p1, String p2) {
        return ERROR;
    }
    public int setAudioAttributes(android.media.AudioAttributes p0) {
        return p0 != null ? SUCCESS : ERROR;
    }
    @Deprecated public int setEngineByPackageName(String p0) {
        return ERROR;
    }
    public int setLanguage(java.util.Locale p0) {
        return LANG_NOT_SUPPORTED;
    }
    @Deprecated public int setOnUtteranceCompletedListener(android.speech.tts.TextToSpeech.OnUtteranceCompletedListener p0) {
        return SUCCESS;
    }
    public int setOnUtteranceProgressListener(android.speech.tts.UtteranceProgressListener p0) {
        return SUCCESS;
    }
    public int setPitch(float p0) {
        return p0 > 0 ? SUCCESS : ERROR;
    }
    public int setSpeechRate(float p0) {
        return p0 > 0 ? SUCCESS : ERROR;
    }
    public int setVoice(android.speech.tts.Voice p0) {
        return ERROR;
    }
    public void shutdown() {
    }
    public int speak(CharSequence p0, int p1, android.os.Bundle p2, String p3) {
        return ERROR;
    }
    @Deprecated public int speak(String p0, int p1, java.util.HashMap<java.lang.String, java.lang.String> p2) {
        return ERROR;
    }
    public int stop() {
        return ERROR;
    }
    public int synthesizeToFile(CharSequence p0, android.os.Bundle p1, android.os.ParcelFileDescriptor p2, String p3) {
        return ERROR;
    }
    public int synthesizeToFile(CharSequence p0, android.os.Bundle p1, java.io.File p2, String p3) {
        return ERROR;
    }
    @Deprecated public int synthesizeToFile(String p0, java.util.HashMap<java.lang.String, java.lang.String> p1, String p2) {
        return ERROR;
    }
    public class Engine {
        public static final String ACTION_CHECK_TTS_DATA = "android.speech.tts.engine.CHECK_TTS_DATA";
        public static final String ACTION_GET_SAMPLE_TEXT = "android.speech.tts.engine.GET_SAMPLE_TEXT";
        public static final String ACTION_INSTALL_TTS_DATA = "android.speech.tts.engine.INSTALL_TTS_DATA";
        public static final String ACTION_TTS_DATA_INSTALLED = "android.speech.tts.engine.TTS_DATA_INSTALLED";
        @Deprecated public static final int CHECK_VOICE_DATA_BAD_DATA = -1;
        public static final int CHECK_VOICE_DATA_FAIL = 0;
        @Deprecated public static final int CHECK_VOICE_DATA_MISSING_DATA = -2;
        @Deprecated public static final int CHECK_VOICE_DATA_MISSING_VOLUME = -3;
        public static final int CHECK_VOICE_DATA_PASS = 1;
        public static final int DEFAULT_STREAM = 3;
        public static final String EXTRA_AVAILABLE_VOICES = "availableVoices";
        @Deprecated public static final String EXTRA_CHECK_VOICE_DATA_FOR = "checkVoiceDataFor";
        public static final String EXTRA_SAMPLE_TEXT = "sampleText";
        @Deprecated public static final String EXTRA_TTS_DATA_INSTALLED = "dataInstalled";
        public static final String EXTRA_UNAVAILABLE_VOICES = "unavailableVoices";
        @Deprecated public static final String EXTRA_VOICE_DATA_FILES = "dataFiles";
        @Deprecated public static final String EXTRA_VOICE_DATA_FILES_INFO = "dataFilesInfo";
        @Deprecated public static final String EXTRA_VOICE_DATA_ROOT_DIRECTORY = "dataRoot";
        public static final String INTENT_ACTION_TTS_SERVICE = "android.intent.action.TTS_SERVICE";
        @Deprecated public static final String KEY_FEATURE_EMBEDDED_SYNTHESIS = "embeddedTts";
        public static final String KEY_FEATURE_NETWORK_RETRIES_COUNT = "networkRetriesCount";
        @Deprecated public static final String KEY_FEATURE_NETWORK_SYNTHESIS = "networkTts";
        public static final String KEY_FEATURE_NETWORK_TIMEOUT_MS = "networkTimeoutMs";
        public static final String KEY_FEATURE_NOT_INSTALLED = "notInstalled";
        public static final String KEY_PARAM_PAN = "pan";
        public static final String KEY_PARAM_SESSION_ID = "sessionId";
        public static final String KEY_PARAM_STREAM = "streamType";
        public static final String KEY_PARAM_UTTERANCE_ID = "utteranceId";
        public static final String KEY_PARAM_VOLUME = "volume";
        public static final String SERVICE_META_DATA = "android.speech.tts";
        public Engine() {
        }
    }
    public static class EngineInfo {
        public int icon;
        public String label;
        public String name;
        public EngineInfo() {
        }
    }
    public static interface OnInitListener {
        public void onInit(int p0);
    }
    @Deprecated public static interface OnUtteranceCompletedListener {
        @Deprecated public void onUtteranceCompleted(String p0);
    }
}
