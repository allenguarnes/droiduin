package android.service.voice;

/**
 * An app's voice assistant service. No app can be the active assistant here: Droiduin has no
 * assistant role and no voice interaction manager, so {@link #isActiveService} says false
 * for any component. The rest is not implemented.
 */
public class VoiceInteractionService extends android.app.Service {
    public static final String SERVICE_INTERFACE = "android.service.voice.VoiceInteractionService";
    public static final String SERVICE_META_DATA = "android.voice_interaction";
    public VoiceInteractionService() {
        throw new droiduin.NotImplemented("android.service.voice.VoiceInteractionService#<init>()");
    }
    public int getDisabledShowContext() {
        throw new droiduin.NotImplemented("android.service.voice.VoiceInteractionService#getDisabledShowContext()");
    }
    public static boolean isActiveService(android.content.Context p0, android.content.ComponentName p1) {
        return false;
    }
    public android.os.IBinder onBind(android.content.Intent p0) {
        throw new droiduin.NotImplemented("android.service.voice.VoiceInteractionService#onBind(android.content.Intent)");
    }
    public java.util.Set<java.lang.String> onGetSupportedVoiceActions(java.util.Set<java.lang.String> p0) {
        throw new droiduin.NotImplemented("android.service.voice.VoiceInteractionService#onGetSupportedVoiceActions(java.util.Set)");
    }
    public void onLaunchVoiceAssistFromKeyguard() {
        throw new droiduin.NotImplemented("android.service.voice.VoiceInteractionService#onLaunchVoiceAssistFromKeyguard()");
    }
    public void onPrepareToShowSession(android.os.Bundle p0, int p1) {
        throw new droiduin.NotImplemented("android.service.voice.VoiceInteractionService#onPrepareToShowSession(android.os.Bundle,int)");
    }
    public void onReady() {
        throw new droiduin.NotImplemented("android.service.voice.VoiceInteractionService#onReady()");
    }
    public void onShowSessionFailed(android.os.Bundle p0) {
        throw new droiduin.NotImplemented("android.service.voice.VoiceInteractionService#onShowSessionFailed(android.os.Bundle)");
    }
    public void onShutdown() {
        throw new droiduin.NotImplemented("android.service.voice.VoiceInteractionService#onShutdown()");
    }
    public void setDisabledShowContext(int p0) {
        throw new droiduin.NotImplemented("android.service.voice.VoiceInteractionService#setDisabledShowContext(int)");
    }
    public final void setUiHints(android.os.Bundle p0) {
        throw new droiduin.NotImplemented("android.service.voice.VoiceInteractionService#setUiHints(android.os.Bundle)");
    }
    public void showSession(android.os.Bundle p0, int p1) {
        throw new droiduin.NotImplemented("android.service.voice.VoiceInteractionService#showSession(android.os.Bundle,int)");
    }
}
