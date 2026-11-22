// Telephony is inert, so callbacks are never called. Started from the apigen stub.
package android.telephony;

public class TelephonyCallback {
    public TelephonyCallback() {
    }
    public static interface ActiveDataSubscriptionIdListener {
        public void onActiveDataSubscriptionIdChanged(int p0);
    }
    public static interface BarringInfoListener {
        public void onBarringInfoChanged(android.telephony.BarringInfo p0);
    }
    public static interface CallDisconnectCauseListener {
        public void onCallDisconnectCauseChanged(int p0, int p1);
    }
    public static interface CallForwardingIndicatorListener {
        public void onCallForwardingIndicatorChanged(boolean p0);
    }
    public static interface CallStateListener {
        public void onCallStateChanged(int p0);
    }
    public static interface CarrierNetworkListener {
        public void onCarrierNetworkChange(boolean p0);
    }
    public static interface CellInfoListener {
        public void onCellInfoChanged(java.util.List<android.telephony.CellInfo> p0);
    }
    public static interface CellLocationListener {
        public void onCellLocationChanged(android.telephony.CellLocation p0);
    }
    public static interface DataActivationStateListener {
        public void onDataActivationStateChanged(int p0);
    }
    public static interface DataActivityListener {
        public void onDataActivity(int p0);
    }
    public static interface DataConnectionStateListener {
        public void onDataConnectionStateChanged(int p0, int p1);
    }
    public static interface DisplayInfoListener {
        public void onDisplayInfoChanged(android.telephony.TelephonyDisplayInfo p0);
    }
    public static interface EmergencyNumberListListener {
        public void onEmergencyNumberListChanged(java.util.Map<java.lang.Integer, java.util.List<android.telephony.emergency.EmergencyNumber>> p0);
    }
    public static interface ImsCallDisconnectCauseListener {
        public void onImsCallDisconnectCauseChanged(android.telephony.ims.ImsReasonInfo p0);
    }
    public static interface MessageWaitingIndicatorListener {
        public void onMessageWaitingIndicatorChanged(boolean p0);
    }
    public static interface PhysicalChannelConfigListener {
        public void onPhysicalChannelConfigChanged(java.util.List<android.telephony.PhysicalChannelConfig> p0);
    }
    public static interface PreciseDataConnectionStateListener {
        public void onPreciseDataConnectionStateChanged(android.telephony.PreciseDataConnectionState p0);
    }
    public static interface RegistrationFailedListener {
        public void onRegistrationFailed(android.telephony.CellIdentity p0, String p1, int p2, int p3, int p4);
    }
    public static interface ServiceStateListener {
        public void onServiceStateChanged(android.telephony.ServiceState p0);
    }
    public static interface SignalStrengthsListener {
        public void onSignalStrengthsChanged(android.telephony.SignalStrength p0);
    }
    public static interface UserMobileDataStateListener {
        public void onUserMobileDataStateChanged(boolean p0);
    }
}
