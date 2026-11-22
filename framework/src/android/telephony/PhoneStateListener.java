// Telephony is inert, so these callbacks are never called. Started from the apigen stub.
package android.telephony;

@Deprecated public class PhoneStateListener {
    @Deprecated public static final int LISTEN_ACTIVE_DATA_SUBSCRIPTION_ID_CHANGE = 4194304;
    @Deprecated public static final int LISTEN_BARRING_INFO = -2147483648;
    @Deprecated public static final int LISTEN_CALL_DISCONNECT_CAUSES = 33554432;
    @Deprecated public static final int LISTEN_CALL_FORWARDING_INDICATOR = 8;
    @Deprecated public static final int LISTEN_CALL_STATE = 32;
    @Deprecated public static final int LISTEN_CELL_INFO = 1024;
    @Deprecated public static final int LISTEN_CELL_LOCATION = 16;
    @Deprecated public static final int LISTEN_DATA_ACTIVITY = 128;
    @Deprecated public static final int LISTEN_DATA_CONNECTION_STATE = 64;
    @Deprecated public static final int LISTEN_DISPLAY_INFO_CHANGED = 1048576;
    @Deprecated public static final int LISTEN_EMERGENCY_NUMBER_LIST = 16777216;
    @Deprecated public static final int LISTEN_IMS_CALL_DISCONNECT_CAUSES = 134217728;
    @Deprecated public static final int LISTEN_MESSAGE_WAITING_INDICATOR = 4;
    @Deprecated public static final int LISTEN_NONE = 0;
    @Deprecated public static final int LISTEN_PRECISE_DATA_CONNECTION_STATE = 4096;
    @Deprecated public static final int LISTEN_REGISTRATION_FAILURE = 1073741824;
    @Deprecated public static final int LISTEN_SERVICE_STATE = 1;
    @Deprecated public static final int LISTEN_SIGNAL_STRENGTH = 2;
    @Deprecated public static final int LISTEN_SIGNAL_STRENGTHS = 256;
    @Deprecated public static final int LISTEN_USER_MOBILE_DATA_STATE = 524288;
    @Deprecated public PhoneStateListener() {
    }
    @Deprecated public PhoneStateListener(java.util.concurrent.Executor p0) {
    }
    @Deprecated public void onActiveDataSubscriptionIdChanged(int p0) {
    }
    @Deprecated public void onBarringInfoChanged(android.telephony.BarringInfo p0) {
    }
    @Deprecated public void onCallDisconnectCauseChanged(int p0, int p1) {
    }
    @Deprecated public void onCallForwardingIndicatorChanged(boolean p0) {
    }
    @Deprecated public void onCallStateChanged(int p0, String p1) {
    }
    @Deprecated public void onCellInfoChanged(java.util.List<android.telephony.CellInfo> p0) {
    }
    @Deprecated public void onCellLocationChanged(android.telephony.CellLocation p0) {
    }
    @Deprecated public void onDataActivity(int p0) {
    }
    @Deprecated public void onDataConnectionStateChanged(int p0) {
    }
    @Deprecated public void onDataConnectionStateChanged(int p0, int p1) {
    }
    @Deprecated public void onDisplayInfoChanged(android.telephony.TelephonyDisplayInfo p0) {
    }
    @Deprecated public void onEmergencyNumberListChanged(java.util.Map<java.lang.Integer, java.util.List<android.telephony.emergency.EmergencyNumber>> p0) {
    }
    @Deprecated public void onImsCallDisconnectCauseChanged(android.telephony.ims.ImsReasonInfo p0) {
    }
    @Deprecated public void onMessageWaitingIndicatorChanged(boolean p0) {
    }
    @Deprecated public void onPreciseDataConnectionStateChanged(android.telephony.PreciseDataConnectionState p0) {
    }
    @Deprecated public void onRegistrationFailed(android.telephony.CellIdentity p0, String p1, int p2, int p3, int p4) {
    }
    @Deprecated public void onServiceStateChanged(android.telephony.ServiceState p0) {
    }
    @Deprecated public void onSignalStrengthChanged(int p0) {
    }
    @Deprecated public void onSignalStrengthsChanged(android.telephony.SignalStrength p0) {
    }
    @Deprecated public void onUserMobileDataStateChanged(boolean p0) {
    }
}
