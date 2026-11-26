package android.net.sip;

/**
 * SIP, as on an Android device without {@code FEATURE_SIP} (which droiduin never reports):
 * {@link #newInstance} returns null, so the instance members stay unimplemented.
 */

@Deprecated public class SipManager {
    @Deprecated public static final String EXTRA_CALL_ID = "android:sipCallID";
    @Deprecated public static final String EXTRA_OFFER_SD = "android:sipOfferSD";
    @Deprecated public static final int INCOMING_CALL_RESULT_CODE = 101;
    SipManager() {
    }
    @Deprecated public void close(String p0) throws android.net.sip.SipException {
        throw new droiduin.NotImplemented("android.net.sip.SipManager#close(java.lang.String)");
    }
    @Deprecated public android.net.sip.SipSession createSipSession(android.net.sip.SipProfile p0, android.net.sip.SipSession.Listener p1) throws android.net.sip.SipException {
        throw new droiduin.NotImplemented("android.net.sip.SipManager#createSipSession(android.net.sip.SipProfile,android.net.sip.SipSession.Listener)");
    }
    @Deprecated public static String getCallId(android.content.Intent p0) {
        throw new droiduin.NotImplemented("android.net.sip.SipManager#getCallId(android.content.Intent)");
    }
    @Deprecated public static String getOfferSessionDescription(android.content.Intent p0) {
        throw new droiduin.NotImplemented("android.net.sip.SipManager#getOfferSessionDescription(android.content.Intent)");
    }
    @Deprecated public android.net.sip.SipSession getSessionFor(android.content.Intent p0) throws android.net.sip.SipException {
        throw new droiduin.NotImplemented("android.net.sip.SipManager#getSessionFor(android.content.Intent)");
    }
    @Deprecated public static boolean isApiSupported(android.content.Context p0) {
        return p0.getPackageManager().hasSystemFeature(
                android.content.pm.PackageManager.FEATURE_SIP);
    }
    @Deprecated public static boolean isIncomingCallIntent(android.content.Intent p0) {
        throw new droiduin.NotImplemented("android.net.sip.SipManager#isIncomingCallIntent(android.content.Intent)");
    }
    @Deprecated public boolean isOpened(String p0) throws android.net.sip.SipException {
        throw new droiduin.NotImplemented("android.net.sip.SipManager#isOpened(java.lang.String)");
    }
    @Deprecated public boolean isRegistered(String p0) throws android.net.sip.SipException {
        throw new droiduin.NotImplemented("android.net.sip.SipManager#isRegistered(java.lang.String)");
    }
    @Deprecated public static boolean isSipWifiOnly(android.content.Context p0) {
        throw new droiduin.NotImplemented("android.net.sip.SipManager#isSipWifiOnly(android.content.Context)");
    }
    @Deprecated public static boolean isVoipSupported(android.content.Context p0) {
        return p0.getPackageManager().hasSystemFeature(
                android.content.pm.PackageManager.FEATURE_SIP_VOIP) && isApiSupported(p0);
    }
    @Deprecated public android.net.sip.SipAudioCall makeAudioCall(android.net.sip.SipProfile p0, android.net.sip.SipProfile p1, android.net.sip.SipAudioCall.Listener p2, int p3) throws android.net.sip.SipException {
        throw new droiduin.NotImplemented("android.net.sip.SipManager#makeAudioCall(android.net.sip.SipProfile,android.net.sip.SipProfile,android.net.sip.SipAudioCall.Listener,int)");
    }
    @Deprecated public android.net.sip.SipAudioCall makeAudioCall(String p0, String p1, android.net.sip.SipAudioCall.Listener p2, int p3) throws android.net.sip.SipException {
        throw new droiduin.NotImplemented("android.net.sip.SipManager#makeAudioCall(java.lang.String,java.lang.String,android.net.sip.SipAudioCall.Listener,int)");
    }
    @Deprecated public static android.net.sip.SipManager newInstance(android.content.Context p0) {
        return isApiSupported(p0) ? new SipManager() : null;
    }
    @Deprecated public void open(android.net.sip.SipProfile p0) throws android.net.sip.SipException {
        throw new droiduin.NotImplemented("android.net.sip.SipManager#open(android.net.sip.SipProfile)");
    }
    @Deprecated public void open(android.net.sip.SipProfile p0, android.app.PendingIntent p1, android.net.sip.SipRegistrationListener p2) throws android.net.sip.SipException {
        throw new droiduin.NotImplemented("android.net.sip.SipManager#open(android.net.sip.SipProfile,android.app.PendingIntent,android.net.sip.SipRegistrationListener)");
    }
    @Deprecated public void register(android.net.sip.SipProfile p0, int p1, android.net.sip.SipRegistrationListener p2) throws android.net.sip.SipException {
        throw new droiduin.NotImplemented("android.net.sip.SipManager#register(android.net.sip.SipProfile,int,android.net.sip.SipRegistrationListener)");
    }
    @Deprecated public void setRegistrationListener(String p0, android.net.sip.SipRegistrationListener p1) throws android.net.sip.SipException {
        throw new droiduin.NotImplemented("android.net.sip.SipManager#setRegistrationListener(java.lang.String,android.net.sip.SipRegistrationListener)");
    }
    @Deprecated public android.net.sip.SipAudioCall takeAudioCall(android.content.Intent p0, android.net.sip.SipAudioCall.Listener p1) throws android.net.sip.SipException {
        throw new droiduin.NotImplemented("android.net.sip.SipManager#takeAudioCall(android.content.Intent,android.net.sip.SipAudioCall.Listener)");
    }
    @Deprecated public void unregister(android.net.sip.SipProfile p0, android.net.sip.SipRegistrationListener p1) throws android.net.sip.SipException {
        throw new droiduin.NotImplemented("android.net.sip.SipManager#unregister(android.net.sip.SipProfile,android.net.sip.SipRegistrationListener)");
    }
}
