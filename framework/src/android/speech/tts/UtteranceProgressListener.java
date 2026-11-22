package android.speech.tts;

/** Progress callbacks for utterances; the optional ones do nothing by default. */
public abstract class UtteranceProgressListener {
    public UtteranceProgressListener() {
    }
    public void onAudioAvailable(String p0, byte[] p1) {
    }
    public void onBeginSynthesis(String p0, int p1, int p2, int p3) {
    }
    public abstract void onDone(String p0);
    @Deprecated public abstract void onError(String p0);
    public void onError(String p0, int p1) {
        onError(p0);
    }
    public void onRangeStart(String p0, int p1, int p2, int p3) {
    }
    public abstract void onStart(String p0);
    public void onStop(String p0, boolean p1) {
    }
}
