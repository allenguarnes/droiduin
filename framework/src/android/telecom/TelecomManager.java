// Inert: no calls and no phone accounts; no default dialer. Started from the apigen stub.
package android.telecom;

public class TelecomManager {
    public static final String ACTION_CHANGE_DEFAULT_DIALER = "android.telecom.action.CHANGE_DEFAULT_DIALER";
    public static final String ACTION_CHANGE_PHONE_ACCOUNTS = "android.telecom.action.CHANGE_PHONE_ACCOUNTS";
    public static final String ACTION_CONFIGURE_PHONE_ACCOUNT = "android.telecom.action.CONFIGURE_PHONE_ACCOUNT";
    public static final String ACTION_DEFAULT_CALL_SCREENING_APP_CHANGED = "android.telecom.action.DEFAULT_CALL_SCREENING_APP_CHANGED";
    public static final String ACTION_DEFAULT_DIALER_CHANGED = "android.telecom.action.DEFAULT_DIALER_CHANGED";
    @Deprecated public static final String ACTION_INCOMING_CALL = "android.telecom.action.INCOMING_CALL";
    public static final String ACTION_PHONE_ACCOUNT_REGISTERED = "android.telecom.action.PHONE_ACCOUNT_REGISTERED";
    public static final String ACTION_PHONE_ACCOUNT_UNREGISTERED = "android.telecom.action.PHONE_ACCOUNT_UNREGISTERED";
    public static final String ACTION_POST_CALL = "android.telecom.action.POST_CALL";
    public static final String ACTION_SHOW_CALL_ACCESSIBILITY_SETTINGS = "android.telecom.action.SHOW_CALL_ACCESSIBILITY_SETTINGS";
    public static final String ACTION_SHOW_CALL_SETTINGS = "android.telecom.action.SHOW_CALL_SETTINGS";
    public static final String ACTION_SHOW_MISSED_CALLS_NOTIFICATION = "android.telecom.action.SHOW_MISSED_CALLS_NOTIFICATION";
    public static final String ACTION_SHOW_RESPOND_VIA_SMS_SETTINGS = "android.telecom.action.SHOW_RESPOND_VIA_SMS_SETTINGS";
    public static final char DTMF_CHARACTER_PAUSE = 44;
    public static final char DTMF_CHARACTER_WAIT = 59;
    public static final int DURATION_LONG = 3;
    public static final int DURATION_MEDIUM = 2;
    public static final int DURATION_SHORT = 1;
    public static final int DURATION_VERY_SHORT = 0;
    public static final String EXTRA_CALL_BACK_NUMBER = "android.telecom.extra.CALL_BACK_NUMBER";
    public static final String EXTRA_CALL_DISCONNECT_CAUSE = "android.telecom.extra.CALL_DISCONNECT_CAUSE";
    public static final String EXTRA_CALL_DISCONNECT_MESSAGE = "android.telecom.extra.CALL_DISCONNECT_MESSAGE";
    public static final String EXTRA_CALL_DURATION = "android.telecom.extra.CALL_DURATION";
    public static final String EXTRA_CALL_LOG_URI = "android.telecom.extra.CALL_LOG_URI";
    public static final String EXTRA_CALL_NETWORK_TYPE = "android.telecom.extra.CALL_NETWORK_TYPE";
    public static final String EXTRA_CALL_SUBJECT = "android.telecom.extra.CALL_SUBJECT";
    public static final String EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME = "android.telecom.extra.CHANGE_DEFAULT_DIALER_PACKAGE_NAME";
    public static final String EXTRA_DEFAULT_CALL_SCREENING_APP_COMPONENT_NAME = "android.telecom.extra.DEFAULT_CALL_SCREENING_APP_COMPONENT_NAME";
    public static final String EXTRA_DISCONNECT_CAUSE = "android.telecom.extra.DISCONNECT_CAUSE";
    public static final String EXTRA_HANDLE = "android.telecom.extra.HANDLE";
    public static final String EXTRA_HAS_PICTURE = "android.telecom.extra.HAS_PICTURE";
    public static final String EXTRA_INCOMING_CALL_ADDRESS = "android.telecom.extra.INCOMING_CALL_ADDRESS";
    public static final String EXTRA_INCOMING_CALL_EXTRAS = "android.telecom.extra.INCOMING_CALL_EXTRAS";
    public static final String EXTRA_INCOMING_VIDEO_STATE = "android.telecom.extra.INCOMING_VIDEO_STATE";
    public static final String EXTRA_IS_DEFAULT_CALL_SCREENING_APP = "android.telecom.extra.IS_DEFAULT_CALL_SCREENING_APP";
    public static final String EXTRA_LOCATION = "android.telecom.extra.LOCATION";
    public static final String EXTRA_NOTIFICATION_COUNT = "android.telecom.extra.NOTIFICATION_COUNT";
    public static final String EXTRA_NOTIFICATION_PHONE_NUMBER = "android.telecom.extra.NOTIFICATION_PHONE_NUMBER";
    public static final String EXTRA_OUTGOING_CALL_EXTRAS = "android.telecom.extra.OUTGOING_CALL_EXTRAS";
    public static final String EXTRA_OUTGOING_PICTURE = "android.telecom.extra.OUTGOING_PICTURE";
    public static final String EXTRA_PHONE_ACCOUNT_HANDLE = "android.telecom.extra.PHONE_ACCOUNT_HANDLE";
    public static final String EXTRA_PICTURE_URI = "android.telecom.extra.PICTURE_URI";
    public static final String EXTRA_PRIORITY = "android.telecom.extra.PRIORITY";
    public static final String EXTRA_START_CALL_WITH_RTT = "android.telecom.extra.START_CALL_WITH_RTT";
    public static final String EXTRA_START_CALL_WITH_SPEAKERPHONE = "android.telecom.extra.START_CALL_WITH_SPEAKERPHONE";
    public static final String EXTRA_START_CALL_WITH_VIDEO_STATE = "android.telecom.extra.START_CALL_WITH_VIDEO_STATE";
    public static final String EXTRA_USE_ASSISTED_DIALING = "android.telecom.extra.USE_ASSISTED_DIALING";
    public static final String GATEWAY_ORIGINAL_ADDRESS = "android.telecom.extra.GATEWAY_ORIGINAL_ADDRESS";
    public static final String GATEWAY_PROVIDER_PACKAGE = "android.telecom.extra.GATEWAY_PROVIDER_PACKAGE";
    public static final String METADATA_INCLUDE_EXTERNAL_CALLS = "android.telecom.INCLUDE_EXTERNAL_CALLS";
    public static final String METADATA_INCLUDE_SELF_MANAGED_CALLS = "android.telecom.INCLUDE_SELF_MANAGED_CALLS";
    public static final String METADATA_IN_CALL_SERVICE_CAR_MODE_UI = "android.telecom.IN_CALL_SERVICE_CAR_MODE_UI";
    public static final String METADATA_IN_CALL_SERVICE_RINGING = "android.telecom.IN_CALL_SERVICE_RINGING";
    public static final String METADATA_IN_CALL_SERVICE_UI = "android.telecom.IN_CALL_SERVICE_UI";
    public static final int PRESENTATION_ALLOWED = 1;
    public static final int PRESENTATION_PAYPHONE = 4;
    public static final int PRESENTATION_RESTRICTED = 2;
    public static final int PRESENTATION_UNAVAILABLE = 5;
    public static final int PRESENTATION_UNKNOWN = 3;
    public static final int PRIORITY_NORMAL = 0;
    public static final int PRIORITY_URGENT = 1;
    TelecomManager() {
    }

    private static final TelecomManager INSTANCE = new TelecomManager();

    /** The process-wide instance behind the {@code telecom} service. */
    @droiduin.Internal
    public static TelecomManager get() {
        return INSTANCE;
    }
    public void acceptHandover(android.net.Uri p0, int p1, android.telecom.PhoneAccountHandle p2) {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#acceptHandover(android.net.Uri,int,android.telecom.PhoneAccountHandle)");
    }
    @Deprecated public void acceptRingingCall() {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#acceptRingingCall()");
    }
    @Deprecated public void acceptRingingCall(int p0) {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#acceptRingingCall(int)");
    }
    public void addCall(android.telecom.CallAttributes p0, java.util.concurrent.Executor p1, android.os.OutcomeReceiver<android.telecom.CallControl, android.telecom.CallException> p2, android.telecom.CallControlCallback p3, android.telecom.CallEventCallback p4) {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#addCall(android.telecom.CallAttributes,java.util.concurrent.Executor,android.os.OutcomeReceiver,android.telecom.CallControlCallback,android.telecom.CallEventCallback)");
    }
    public void addNewIncomingCall(android.telecom.PhoneAccountHandle p0, android.os.Bundle p1) {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#addNewIncomingCall(android.telecom.PhoneAccountHandle,android.os.Bundle)");
    }
    public void addNewIncomingConference(android.telecom.PhoneAccountHandle p0, android.os.Bundle p1) {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#addNewIncomingConference(android.telecom.PhoneAccountHandle,android.os.Bundle)");
    }
    public void cancelMissedCallsNotification() {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#cancelMissedCallsNotification()");
    }
    public android.content.Intent createManageBlockedNumbersIntent() {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#createManageBlockedNumbersIntent()");
    }
    @Deprecated public boolean endCall() {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#endCall()");
    }
    public android.net.Uri getAdnUriForPhoneAccount(android.telecom.PhoneAccountHandle p0) {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#getAdnUriForPhoneAccount(android.telecom.PhoneAccountHandle)");
    }
    public java.util.List<android.telecom.PhoneAccountHandle> getCallCapablePhoneAccounts() {
        return java.util.Collections.emptyList();
    }
    public java.util.List<android.telecom.PhoneAccountHandle> getCallCapablePhoneAccountsAcrossProfiles() {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#getCallCapablePhoneAccountsAcrossProfiles()");
    }
    public String getDefaultDialerPackage() {
        return null;
    }
    public android.telecom.PhoneAccountHandle getDefaultOutgoingPhoneAccount(String p0) {
        return null;
    }
    @Deprecated public String getLine1Number(android.telecom.PhoneAccountHandle p0) {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#getLine1Number(android.telecom.PhoneAccountHandle)");
    }
    public java.util.List<android.telecom.PhoneAccountHandle> getOwnSelfManagedPhoneAccounts() {
        return java.util.Collections.emptyList();
    }
    public android.telecom.PhoneAccount getPhoneAccount(android.telecom.PhoneAccountHandle p0) {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#getPhoneAccount(android.telecom.PhoneAccountHandle)");
    }
    public java.util.List<android.telecom.PhoneAccount> getRegisteredPhoneAccounts() {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#getRegisteredPhoneAccounts()");
    }
    public java.util.List<android.telecom.PhoneAccountHandle> getSelfManagedPhoneAccounts() {
        return java.util.Collections.emptyList();
    }
    public android.telecom.PhoneAccountHandle getSimCallManager() {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#getSimCallManager()");
    }
    public android.telecom.PhoneAccountHandle getSimCallManagerForSubscription(int p0) {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#getSimCallManagerForSubscription(int)");
    }
    public String getSystemDialerPackage() {
        return null;
    }
    public android.telecom.PhoneAccountHandle getUserSelectedOutgoingPhoneAccount() {
        return null;
    }
    public String getVoiceMailNumber(android.telecom.PhoneAccountHandle p0) {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#getVoiceMailNumber(android.telecom.PhoneAccountHandle)");
    }
    public boolean handleMmi(String p0) {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#handleMmi(java.lang.String)");
    }
    public boolean handleMmi(String p0, android.telecom.PhoneAccountHandle p1) {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#handleMmi(java.lang.String,android.telecom.PhoneAccountHandle)");
    }
    public boolean hasManageOngoingCallsPermission() {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#hasManageOngoingCallsPermission()");
    }
    public boolean isInCall() {
        return false;
    }
    public boolean isInManagedCall() {
        return false;
    }
    public boolean isIncomingCallPermitted(android.telecom.PhoneAccountHandle p0) {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#isIncomingCallPermitted(android.telecom.PhoneAccountHandle)");
    }
    public boolean isOutgoingCallPermitted(android.telecom.PhoneAccountHandle p0) {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#isOutgoingCallPermitted(android.telecom.PhoneAccountHandle)");
    }
    public boolean isTtySupported() {
        return false;
    }
    public boolean isVoiceMailNumber(android.telecom.PhoneAccountHandle p0, String p1) {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#isVoiceMailNumber(android.telecom.PhoneAccountHandle,java.lang.String)");
    }
    public void placeCall(android.net.Uri p0, android.os.Bundle p1) {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#placeCall(android.net.Uri,android.os.Bundle)");
    }
    public void registerPhoneAccount(android.telecom.PhoneAccount p0) {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#registerPhoneAccount(android.telecom.PhoneAccount)");
    }
    public void showInCallScreen(boolean p0) {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#showInCallScreen(boolean)");
    }
    public void silenceRinger() {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#silenceRinger()");
    }
    public void startConference(java.util.List<android.net.Uri> p0, android.os.Bundle p1) {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#startConference(java.util.List,android.os.Bundle)");
    }
    public void unregisterPhoneAccount(android.telecom.PhoneAccountHandle p0) {
        throw new droiduin.NotImplemented("android.telecom.TelecomManager#unregisterPhoneAccount(android.telecom.PhoneAccountHandle)");
    }
}
