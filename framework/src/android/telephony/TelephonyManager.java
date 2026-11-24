// Inert: a host without a modem. No SIM, no phone or SMS, no network operator; callbacks are
// accepted and never called. Device and subscriber identifiers follow AOSP's
// TelephonyPermissions: null for apps targeting API 28 or lower that hold READ_PHONE_STATE,
// a SecurityException otherwise (only privileged apps may read them). Started from the
// apigen stub.
package android.telephony;

public class TelephonyManager {
    public static final String ACTION_CARRIER_MESSAGING_CLIENT_SERVICE = "android.telephony.action.CARRIER_MESSAGING_CLIENT_SERVICE";
    public static final String ACTION_CARRIER_SIGNAL_DEFAULT_NETWORK_AVAILABLE = "android.telephony.action.CARRIER_SIGNAL_DEFAULT_NETWORK_AVAILABLE";
    public static final String ACTION_CARRIER_SIGNAL_PCO_VALUE = "android.telephony.action.CARRIER_SIGNAL_PCO_VALUE";
    public static final String ACTION_CARRIER_SIGNAL_REDIRECTED = "android.telephony.action.CARRIER_SIGNAL_REDIRECTED";
    public static final String ACTION_CARRIER_SIGNAL_REQUEST_NETWORK_FAILED = "android.telephony.action.CARRIER_SIGNAL_REQUEST_NETWORK_FAILED";
    public static final String ACTION_CARRIER_SIGNAL_RESET = "android.telephony.action.CARRIER_SIGNAL_RESET";
    public static final String ACTION_CONFIGURE_VOICEMAIL = "android.telephony.action.CONFIGURE_VOICEMAIL";
    public static final String ACTION_MULTI_SIM_CONFIG_CHANGED = "android.telephony.action.MULTI_SIM_CONFIG_CHANGED";
    public static final String ACTION_NETWORK_COUNTRY_CHANGED = "android.telephony.action.NETWORK_COUNTRY_CHANGED";
    public static final String ACTION_PHONE_STATE_CHANGED = "android.intent.action.PHONE_STATE";
    public static final String ACTION_RESET_MOBILE_NETWORK_SETTINGS = "android.telephony.action.RESET_MOBILE_NETWORK_SETTINGS";
    public static final String ACTION_RESPOND_VIA_MESSAGE = "android.intent.action.RESPOND_VIA_MESSAGE";
    public static final String ACTION_SECRET_CODE = "android.telephony.action.SECRET_CODE";
    public static final String ACTION_SHOW_VOICEMAIL_NOTIFICATION = "android.telephony.action.SHOW_VOICEMAIL_NOTIFICATION";
    public static final String ACTION_SUBSCRIPTION_CARRIER_IDENTITY_CHANGED = "android.telephony.action.SUBSCRIPTION_CARRIER_IDENTITY_CHANGED";
    public static final String ACTION_SUBSCRIPTION_SPECIFIC_CARRIER_IDENTITY_CHANGED = "android.telephony.action.SUBSCRIPTION_SPECIFIC_CARRIER_IDENTITY_CHANGED";
    public static final int ALLOWED_NETWORK_TYPES_REASON_CARRIER = 2;
    public static final int ALLOWED_NETWORK_TYPES_REASON_USER = 0;
    public static final int APPTYPE_CSIM = 4;
    public static final int APPTYPE_ISIM = 5;
    public static final int APPTYPE_RUIM = 3;
    public static final int APPTYPE_SIM = 1;
    public static final int APPTYPE_UNKNOWN = 0;
    public static final int APPTYPE_USIM = 2;
    public static final int AUTHTYPE_EAP_AKA = 129;
    public static final int AUTHTYPE_EAP_SIM = 128;
    public static final int AUTHTYPE_GBA_BOOTSTRAP = 132;
    public static final int AUTHTYPE_GBA_NAF_KEY_EXTERNAL = 133;
    public static final int CALL_COMPOSER_STATUS_BUSINESS_ONLY = 2;
    public static final int CALL_COMPOSER_STATUS_OFF = 0;
    public static final int CALL_COMPOSER_STATUS_ON = 1;
    public static final int CALL_STATE_IDLE = 0;
    public static final int CALL_STATE_OFFHOOK = 2;
    public static final int CALL_STATE_RINGING = 1;
    public static final String CAPABILITY_SLICING_CONFIG_SUPPORTED = "CAPABILITY_SLICING_CONFIG_SUPPORTED";
    public static final int CARRIER_RESTRICTION_STATUS_NOT_RESTRICTED = 1;
    public static final int CARRIER_RESTRICTION_STATUS_RESTRICTED = 2;
    public static final int CARRIER_RESTRICTION_STATUS_RESTRICTED_TO_CALLER = 3;
    public static final int CARRIER_RESTRICTION_STATUS_UNKNOWN = 0;
    @Deprecated public static final int CDMA_ROAMING_MODE_AFFILIATED = 1;
    @Deprecated public static final int CDMA_ROAMING_MODE_ANY = 2;
    @Deprecated public static final int CDMA_ROAMING_MODE_HOME = 0;
    @Deprecated public static final int CDMA_ROAMING_MODE_RADIO_DEFAULT = -1;
    public static final int DATA_ACTIVITY_DORMANT = 4;
    public static final int DATA_ACTIVITY_IN = 1;
    public static final int DATA_ACTIVITY_INOUT = 3;
    public static final int DATA_ACTIVITY_NONE = 0;
    public static final int DATA_ACTIVITY_OUT = 2;
    public static final int DATA_CONNECTED = 2;
    public static final int DATA_CONNECTING = 1;
    public static final int DATA_DISCONNECTED = 0;
    public static final int DATA_DISCONNECTING = 4;
    public static final int DATA_ENABLED_REASON_CARRIER = 2;
    public static final int DATA_ENABLED_REASON_OVERRIDE = 4;
    public static final int DATA_ENABLED_REASON_POLICY = 1;
    public static final int DATA_ENABLED_REASON_THERMAL = 3;
    public static final int DATA_ENABLED_REASON_UNKNOWN = -1;
    public static final int DATA_ENABLED_REASON_USER = 0;
    public static final int DATA_HANDOVER_IN_PROGRESS = 5;
    public static final int DATA_SUSPENDED = 3;
    public static final int DATA_UNKNOWN = -1;
    public static final int DEFAULT_PORT_INDEX = 0;
    @Deprecated public static final int ERI_FLASH = 2;
    @Deprecated public static final int ERI_OFF = 1;
    @Deprecated public static final int ERI_ON = 0;
    public static final String EVENT_DISPLAY_EMERGENCY_MESSAGE = "android.telephony.event.DISPLAY_EMERGENCY_MESSAGE";
    public static final String EXTRA_ACTIVE_SIM_SUPPORTED_COUNT = "android.telephony.extra.ACTIVE_SIM_SUPPORTED_COUNT";
    public static final String EXTRA_APN_PROTOCOL = "android.telephony.extra.APN_PROTOCOL";
    public static final String EXTRA_APN_TYPE = "android.telephony.extra.APN_TYPE";
    public static final String EXTRA_CALL_VOICEMAIL_INTENT = "android.telephony.extra.CALL_VOICEMAIL_INTENT";
    public static final String EXTRA_CARRIER_ID = "android.telephony.extra.CARRIER_ID";
    public static final String EXTRA_CARRIER_NAME = "android.telephony.extra.CARRIER_NAME";
    public static final String EXTRA_DATA_FAIL_CAUSE = "android.telephony.extra.DATA_FAIL_CAUSE";
    public static final String EXTRA_DEFAULT_NETWORK_AVAILABLE = "android.telephony.extra.DEFAULT_NETWORK_AVAILABLE";
    public static final String EXTRA_EMERGENCY_CALL_TO_SATELLITE_HANDOVER_TYPE = "android.telephony.extra.EMERGENCY_CALL_TO_SATELLITE_HANDOVER_TYPE";
    public static final String EXTRA_EMERGENCY_CALL_TO_SATELLITE_LAUNCH_INTENT = "android.telephony.extra.EMERGENCY_CALL_TO_SATELLITE_LAUNCH_INTENT";
    public static final String EXTRA_HIDE_PUBLIC_SETTINGS = "android.telephony.extra.HIDE_PUBLIC_SETTINGS";
    @Deprecated public static final String EXTRA_INCOMING_NUMBER = "incoming_number";
    public static final String EXTRA_IS_REFRESH = "android.telephony.extra.IS_REFRESH";
    public static final String EXTRA_LAST_KNOWN_NETWORK_COUNTRY = "android.telephony.extra.LAST_KNOWN_NETWORK_COUNTRY";
    public static final String EXTRA_LAUNCH_VOICEMAIL_SETTINGS_INTENT = "android.telephony.extra.LAUNCH_VOICEMAIL_SETTINGS_INTENT";
    public static final String EXTRA_NETWORK_COUNTRY = "android.telephony.extra.NETWORK_COUNTRY";
    public static final String EXTRA_NOTIFICATION_COUNT = "android.telephony.extra.NOTIFICATION_COUNT";
    public static final String EXTRA_PCO_ID = "android.telephony.extra.PCO_ID";
    public static final String EXTRA_PCO_VALUE = "android.telephony.extra.PCO_VALUE";
    public static final String EXTRA_PHONE_ACCOUNT_HANDLE = "android.telephony.extra.PHONE_ACCOUNT_HANDLE";
    public static final String EXTRA_REDIRECTION_URL = "android.telephony.extra.REDIRECTION_URL";
    public static final String EXTRA_SPECIFIC_CARRIER_ID = "android.telephony.extra.SPECIFIC_CARRIER_ID";
    public static final String EXTRA_SPECIFIC_CARRIER_NAME = "android.telephony.extra.SPECIFIC_CARRIER_NAME";
    public static final String EXTRA_STATE = "state";
    public static final String EXTRA_STATE_IDLE = null;
    public static final String EXTRA_STATE_OFFHOOK = null;
    public static final String EXTRA_STATE_RINGING = null;
    public static final String EXTRA_SUBSCRIPTION_ID = "android.telephony.extra.SUBSCRIPTION_ID";
    public static final String EXTRA_VOICEMAIL_NUMBER = "android.telephony.extra.VOICEMAIL_NUMBER";
    public static final int INCLUDE_LOCATION_DATA_COARSE = 1;
    public static final int INCLUDE_LOCATION_DATA_FINE = 2;
    public static final int INCLUDE_LOCATION_DATA_NONE = 0;
    public static final String METADATA_HIDE_VOICEMAIL_SETTINGS_MENU = "android.telephony.HIDE_VOICEMAIL_SETTINGS_MENU";
    public static final int MULTISIM_ALLOWED = 0;
    public static final int MULTISIM_NOT_SUPPORTED_BY_CARRIER = 2;
    public static final int MULTISIM_NOT_SUPPORTED_BY_HARDWARE = 1;
    public static final int NETWORK_SELECTION_MODE_AUTO = 1;
    public static final int NETWORK_SELECTION_MODE_MANUAL = 2;
    public static final int NETWORK_SELECTION_MODE_UNKNOWN = 0;
    @Deprecated public static final int NETWORK_TYPE_1xRTT = 7;
    public static final long NETWORK_TYPE_BITMASK_1xRTT = 64L;
    @Deprecated public static final long NETWORK_TYPE_BITMASK_CDMA = 8L;
    public static final long NETWORK_TYPE_BITMASK_EDGE = 2L;
    @Deprecated public static final long NETWORK_TYPE_BITMASK_EHRPD = 8192L;
    public static final long NETWORK_TYPE_BITMASK_EVDO_0 = 16L;
    public static final long NETWORK_TYPE_BITMASK_EVDO_A = 32L;
    public static final long NETWORK_TYPE_BITMASK_EVDO_B = 2048L;
    public static final long NETWORK_TYPE_BITMASK_GPRS = 1L;
    public static final long NETWORK_TYPE_BITMASK_GSM = 32768L;
    public static final long NETWORK_TYPE_BITMASK_HSDPA = 128L;
    public static final long NETWORK_TYPE_BITMASK_HSPA = 512L;
    public static final long NETWORK_TYPE_BITMASK_HSPAP = 16384L;
    public static final long NETWORK_TYPE_BITMASK_HSUPA = 256L;
    public static final long NETWORK_TYPE_BITMASK_IWLAN = 131072L;
    public static final long NETWORK_TYPE_BITMASK_LTE = 4096L;
    @Deprecated public static final long NETWORK_TYPE_BITMASK_LTE_CA = 262144L;
    public static final long NETWORK_TYPE_BITMASK_NB_IOT_NTN = 1048576L;
    public static final long NETWORK_TYPE_BITMASK_NR = 524288L;
    public static final long NETWORK_TYPE_BITMASK_TD_SCDMA = 65536L;
    public static final long NETWORK_TYPE_BITMASK_UMTS = 4L;
    public static final long NETWORK_TYPE_BITMASK_UNKNOWN = 0L;
    @Deprecated public static final int NETWORK_TYPE_CDMA = 4;
    public static final int NETWORK_TYPE_EDGE = 2;
    @Deprecated public static final int NETWORK_TYPE_EHRPD = 14;
    @Deprecated public static final int NETWORK_TYPE_EVDO_0 = 5;
    @Deprecated public static final int NETWORK_TYPE_EVDO_A = 6;
    @Deprecated public static final int NETWORK_TYPE_EVDO_B = 12;
    public static final int NETWORK_TYPE_GPRS = 1;
    public static final int NETWORK_TYPE_GSM = 16;
    public static final int NETWORK_TYPE_HSDPA = 8;
    public static final int NETWORK_TYPE_HSPA = 10;
    public static final int NETWORK_TYPE_HSPAP = 15;
    public static final int NETWORK_TYPE_HSUPA = 9;
    @Deprecated public static final int NETWORK_TYPE_IDEN = 11;
    public static final int NETWORK_TYPE_IWLAN = 18;
    public static final int NETWORK_TYPE_LTE = 13;
    public static final int NETWORK_TYPE_NB_IOT_NTN = 21;
    public static final int NETWORK_TYPE_NR = 20;
    public static final int NETWORK_TYPE_TD_SCDMA = 17;
    public static final int NETWORK_TYPE_UMTS = 3;
    public static final int NETWORK_TYPE_UNKNOWN = 0;
    @Deprecated public static final int PHONE_TYPE_CDMA = 2;
    public static final int PHONE_TYPE_GSM = 1;
    public static final int PHONE_TYPE_NONE = 0;
    public static final int PHONE_TYPE_SIP = 3;
    public static final int PREMIUM_CAPABILITY_PRIORITIZE_LATENCY = 34;
    public static final int PURCHASE_PREMIUM_CAPABILITY_RESULT_ALREADY_IN_PROGRESS = 4;
    public static final int PURCHASE_PREMIUM_CAPABILITY_RESULT_ALREADY_PURCHASED = 3;
    public static final int PURCHASE_PREMIUM_CAPABILITY_RESULT_CARRIER_DISABLED = 7;
    public static final int PURCHASE_PREMIUM_CAPABILITY_RESULT_CARRIER_ERROR = 8;
    public static final int PURCHASE_PREMIUM_CAPABILITY_RESULT_ENTITLEMENT_CHECK_FAILED = 13;
    public static final int PURCHASE_PREMIUM_CAPABILITY_RESULT_FEATURE_NOT_SUPPORTED = 10;
    public static final int PURCHASE_PREMIUM_CAPABILITY_RESULT_NETWORK_NOT_AVAILABLE = 12;
    public static final int PURCHASE_PREMIUM_CAPABILITY_RESULT_NOT_DEFAULT_DATA_SUBSCRIPTION = 14;
    public static final int PURCHASE_PREMIUM_CAPABILITY_RESULT_NOT_FOREGROUND = 5;
    public static final int PURCHASE_PREMIUM_CAPABILITY_RESULT_PENDING_NETWORK_SETUP = 15;
    public static final int PURCHASE_PREMIUM_CAPABILITY_RESULT_REQUEST_FAILED = 11;
    public static final int PURCHASE_PREMIUM_CAPABILITY_RESULT_SUCCESS = 1;
    public static final int PURCHASE_PREMIUM_CAPABILITY_RESULT_THROTTLED = 2;
    public static final int PURCHASE_PREMIUM_CAPABILITY_RESULT_TIMEOUT = 9;
    public static final int PURCHASE_PREMIUM_CAPABILITY_RESULT_USER_CANCELED = 6;
    public static final int PURCHASE_PREMIUM_CAPABILITY_RESULT_USER_DISABLED = 16;
    public static final int SET_OPPORTUNISTIC_SUB_INACTIVE_SUBSCRIPTION = 2;
    public static final int SET_OPPORTUNISTIC_SUB_NO_OPPORTUNISTIC_SUB_AVAILABLE = 3;
    public static final int SET_OPPORTUNISTIC_SUB_REMOTE_SERVICE_EXCEPTION = 4;
    public static final int SET_OPPORTUNISTIC_SUB_SUCCESS = 0;
    public static final int SET_OPPORTUNISTIC_SUB_VALIDATION_FAILED = 1;
    public static final int SIM_STATE_ABSENT = 1;
    public static final int SIM_STATE_CARD_IO_ERROR = 8;
    public static final int SIM_STATE_CARD_RESTRICTED = 9;
    public static final int SIM_STATE_NETWORK_LOCKED = 4;
    public static final int SIM_STATE_NOT_READY = 6;
    public static final int SIM_STATE_PERM_DISABLED = 7;
    public static final int SIM_STATE_PIN_REQUIRED = 2;
    public static final int SIM_STATE_PUK_REQUIRED = 3;
    public static final int SIM_STATE_READY = 5;
    public static final int SIM_STATE_UNKNOWN = 0;
    public static final int UNINITIALIZED_CARD_ID = -2;
    public static final int UNKNOWN_CARRIER_ID = -1;
    public static final int UNSUPPORTED_CARD_ID = -1;
    public static final int UPDATE_AVAILABLE_NETWORKS_ABORTED = 2;
    public static final int UPDATE_AVAILABLE_NETWORKS_DISABLE_MODEM_FAIL = 5;
    public static final int UPDATE_AVAILABLE_NETWORKS_ENABLE_MODEM_FAIL = 6;
    public static final int UPDATE_AVAILABLE_NETWORKS_INVALID_ARGUMENTS = 3;
    public static final int UPDATE_AVAILABLE_NETWORKS_MULTIPLE_NETWORKS_NOT_SUPPORTED = 7;
    public static final int UPDATE_AVAILABLE_NETWORKS_NO_CARRIER_PRIVILEGE = 4;
    public static final int UPDATE_AVAILABLE_NETWORKS_NO_OPPORTUNISTIC_SUB_AVAILABLE = 8;
    public static final int UPDATE_AVAILABLE_NETWORKS_REMOTE_SERVICE_EXCEPTION = 9;
    public static final int UPDATE_AVAILABLE_NETWORKS_SERVICE_IS_DISABLED = 10;
    public static final int UPDATE_AVAILABLE_NETWORKS_SUCCESS = 0;
    public static final int UPDATE_AVAILABLE_NETWORKS_UNKNOWN_FAILURE = 1;
    public static final int USSD_ERROR_SERVICE_UNAVAIL = -2;
    public static final int USSD_RETURN_FAILURE = -1;
    public static final String VVM_TYPE_CVVM = "vvm_type_cvvm";
    public static final String VVM_TYPE_OMTP = "vvm_type_omtp";
    TelephonyManager() {
    }

    private static final TelephonyManager INSTANCE = new TelephonyManager();

    /** A network type's name, as AOSP's hidden {@code getNetworkTypeName} (for toString). */
    static String getNetworkTypeName(int type) {
        switch (type) {
            case NETWORK_TYPE_GPRS:
                return "GPRS";
            case NETWORK_TYPE_EDGE:
                return "EDGE";
            case NETWORK_TYPE_UMTS:
                return "UMTS";
            case NETWORK_TYPE_HSDPA:
                return "HSDPA";
            case NETWORK_TYPE_HSUPA:
                return "HSUPA";
            case NETWORK_TYPE_HSPA:
                return "HSPA";
            case NETWORK_TYPE_CDMA:
                return "CDMA";
            case NETWORK_TYPE_EVDO_0:
                return "CDMA - EvDo rev. 0";
            case NETWORK_TYPE_EVDO_A:
                return "CDMA - EvDo rev. A";
            case NETWORK_TYPE_EVDO_B:
                return "CDMA - EvDo rev. B";
            case NETWORK_TYPE_1xRTT:
                return "CDMA - 1xRTT";
            case NETWORK_TYPE_LTE:
                return "LTE";
            case NETWORK_TYPE_EHRPD:
                return "CDMA - eHRPD";
            case NETWORK_TYPE_IDEN:
                return "iDEN";
            case NETWORK_TYPE_HSPAP:
                return "HSPA+";
            case NETWORK_TYPE_GSM:
                return "GSM";
            case NETWORK_TYPE_TD_SCDMA:
                return "TD_SCDMA";
            case NETWORK_TYPE_IWLAN:
                return "IWLAN";
            case NETWORK_TYPE_NR:
                return "NR";
            case NETWORK_TYPE_UNKNOWN:
                return "UNKNOWN";
            case NETWORK_TYPE_NB_IOT_NTN:
                return "NB_IOT_NTN";
            case 19: // NETWORK_TYPE_LTE_CA (hidden)
                return "LTE_CA";
            default:
                return "UNKNOWN(" + type + ")";
        }
    }

    /**
     * A device or subscriber identifier: privileged apps only, as AOSP's
     * {@code TelephonyPermissions.checkReadDeviceIdentifiers}. Apps targeting API 28 or lower
     * that hold READ_PHONE_STATE get null (what such apps got on Android 10 and later);
     * others get a SecurityException.
     */
    static String deviceIdentifier(String method) {
        android.content.Context app = droiduin.app.Services.application();
        if (app != null && app.getApplicationInfo().targetSdkVersion < 29
                && app.checkSelfPermission(android.Manifest.permission.READ_PHONE_STATE)
                == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return null;
        }
        throw new SecurityException(method + ": The uid " + android.os.Process.myUid()
                + " does not meet the requirements to access device identifiers.");
    }

    /** The process-wide instance behind the {@code phone} service. */
    @droiduin.Internal
    public static TelephonyManager get() {
        return INSTANCE;
    }
    public boolean canChangeDtmfToneLength() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#canChangeDtmfToneLength()");
    }
    public void clearSignalStrengthUpdateRequest(android.telephony.SignalStrengthUpdateRequest p0) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#clearSignalStrengthUpdateRequest(android.telephony.SignalStrengthUpdateRequest)");
    }
    public android.telephony.TelephonyManager createForPhoneAccountHandle(android.telecom.PhoneAccountHandle p0) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#createForPhoneAccountHandle(android.telecom.PhoneAccountHandle)");
    }
    public android.telephony.TelephonyManager createForSubscriptionId(int p0) {
        return this;
    }
    public boolean doesSwitchMultiSimConfigTriggerReboot() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#doesSwitchMultiSimConfigTriggerReboot()");
    }
    public int getActiveModemCount() {
        return 0;
    }
    public java.util.List<android.telephony.CellInfo> getAllCellInfo() {
        return java.util.Collections.emptyList(); // no cellular radio
    }
    public long getAllowedNetworkTypesForReason(int p0) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getAllowedNetworkTypesForReason(int)");
    }
    public int getCallComposerStatus() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getCallComposerStatus()");
    }
    @Deprecated public int getCallState() {
        return CALL_STATE_IDLE;
    }
    public int getCallStateForSubscription() {
        return CALL_STATE_IDLE;
    }
    public int getCardIdForDefaultEuicc() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getCardIdForDefaultEuicc()");
    }
    public android.os.PersistableBundle getCarrierConfig() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getCarrierConfig()");
    }
    public int getCarrierIdFromSimMccMnc() {
        return UNKNOWN_CARRIER_ID;
    }
    public void getCarrierRestrictionStatus(java.util.concurrent.Executor p0, java.util.function.Consumer<java.lang.Integer> p1) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getCarrierRestrictionStatus(java.util.concurrent.Executor,java.util.function.Consumer)");
    }
    @Deprecated public android.telephony.CellLocation getCellLocation() {
        return null; // unknown: no cell
    }
    public int getDataActivity() {
        return DATA_ACTIVITY_NONE;
    }
    public int getDataNetworkType() {
        return NETWORK_TYPE_UNKNOWN;
    }
    public int getDataState() {
        return DATA_DISCONNECTED;
    }
    @Deprecated public String getDeviceId() {
        return deviceIdentifier("getDeviceId");
    }
    @Deprecated public String getDeviceId(int p0) {
        return deviceIdentifier("getDeviceId");
    }
    public String getDeviceSoftwareVersion() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getDeviceSoftwareVersion()");
    }
    public java.util.Map<java.lang.Integer, java.util.List<android.telephony.emergency.EmergencyNumber>> getEmergencyNumberList() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getEmergencyNumberList()");
    }
    public java.util.Map<java.lang.Integer, java.util.List<android.telephony.emergency.EmergencyNumber>> getEmergencyNumberList(int p0) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getEmergencyNumberList(int)");
    }
    public java.util.List<java.lang.String> getEquivalentHomePlmns() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getEquivalentHomePlmns()");
    }
    public String[] getForbiddenPlmns() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getForbiddenPlmns()");
    }
    public String getGroupIdLevel1() {
        return deviceIdentifier("getGroupIdLevel1");
    }
    public String getIccAuthentication(int p0, int p1, String p2) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getIccAuthentication(int,int,java.lang.String)");
    }
    public String getImei() {
        return deviceIdentifier("getImei");
    }
    public String getImei(int p0) {
        return deviceIdentifier("getImei");
    }
    @Deprecated public String getLine1Number() {
        return null;
    }
    public String getManualNetworkSelectionPlmn() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getManualNetworkSelectionPlmn()");
    }
    @Deprecated public String getManufacturerCode() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getManufacturerCode()");
    }
    @Deprecated public String getManufacturerCode(int p0) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getManufacturerCode(int)");
    }
    public static long getMaximumCallComposerPictureSize() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getMaximumCallComposerPictureSize()");
    }
    @Deprecated public String getMeid() {
        return deviceIdentifier("getMeid");
    }
    @Deprecated public String getMeid(int p0) {
        return deviceIdentifier("getMeid");
    }
    public String getMmsUAProfUrl() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getMmsUAProfUrl()");
    }
    public String getMmsUserAgent() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getMmsUserAgent()");
    }
    public String getNai() {
        return deviceIdentifier("getNai");
    }
    public String getNetworkCountryIso() {
        return java.util.Locale.getDefault().getCountry().toLowerCase(java.util.Locale.ROOT);
    }
    public String getNetworkCountryIso(int p0) {
        return java.util.Locale.getDefault().getCountry().toLowerCase(java.util.Locale.ROOT);
    }
    public String getNetworkOperator() {
        return "";
    }
    public String getNetworkOperatorName() {
        return "";
    }
    public int getNetworkSelectionMode() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getNetworkSelectionMode()");
    }
    public void getNetworkSlicingConfiguration(java.util.concurrent.Executor p0, android.os.OutcomeReceiver<android.telephony.data.NetworkSlicingConfig, android.telephony.TelephonyManager.NetworkSlicingException> p1) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getNetworkSlicingConfiguration(java.util.concurrent.Executor,android.os.OutcomeReceiver)");
    }
    public String getNetworkSpecifier() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getNetworkSpecifier()");
    }
    @Deprecated public int getNetworkType() {
        return NETWORK_TYPE_UNKNOWN;
    }
    public android.telecom.PhoneAccountHandle getPhoneAccountHandle() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getPhoneAccountHandle()");
    }
    @Deprecated public int getPhoneCount() {
        return 0;
    }
    public int getPhoneType() {
        return PHONE_TYPE_NONE;
    }
    public int getPreferredOpportunisticDataSubscription() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getPreferredOpportunisticDataSubscription()");
    }
    public String getPrimaryImei() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getPrimaryImei()");
    }
    public android.telephony.ServiceState getServiceState() {
        return null; // no phone for any subscription
    }
    public android.telephony.ServiceState getServiceState(int p0) {
        return null;
    }
    public android.telephony.SignalStrength getSignalStrength() {
        return null; // no radio
    }
    public int getSimCarrierId() {
        return UNKNOWN_CARRIER_ID;
    }
    public CharSequence getSimCarrierIdName() {
        return null;
    }
    public String getSimCountryIso() {
        return "";
    }
    public String getSimOperator() {
        return "";
    }
    public String getSimOperatorName() {
        return "";
    }
    public String getSimSerialNumber() {
        return deviceIdentifier("getSimSerialNumber");
    }
    public int getSimSpecificCarrierId() {
        return UNKNOWN_CARRIER_ID;
    }
    public CharSequence getSimSpecificCarrierIdName() {
        return null;
    }
    public int getSimState() {
        return SIM_STATE_ABSENT;
    }
    public int getSimState(int p0) {
        return SIM_STATE_ABSENT;
    }
    public String getSubscriberId() {
        return deviceIdentifier("getSubscriberId");
    }
    public int getSubscriptionId() {
        return SubscriptionManager.INVALID_SUBSCRIPTION_ID;
    }
    public int getSubscriptionId(android.telecom.PhoneAccountHandle p0) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getSubscriptionId(android.telecom.PhoneAccountHandle)");
    }
    public int getSupportedModemCount() {
        return 0;
    }
    public long getSupportedRadioAccessFamily() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getSupportedRadioAccessFamily()");
    }
    public String getTypeAllocationCode() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getTypeAllocationCode()");
    }
    public String getTypeAllocationCode(int p0) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getTypeAllocationCode(int)");
    }
    public java.util.List<android.telephony.UiccCardInfo> getUiccCardsInfo() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getUiccCardsInfo()");
    }
    public String getVisualVoicemailPackageName() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getVisualVoicemailPackageName()");
    }
    public String getVoiceMailAlphaTag() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getVoiceMailAlphaTag()");
    }
    public String getVoiceMailNumber() {
        return null;
    }
    public int getVoiceNetworkType() {
        return NETWORK_TYPE_UNKNOWN;
    }
    public android.net.Uri getVoicemailRingtoneUri(android.telecom.PhoneAccountHandle p0) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#getVoicemailRingtoneUri(android.telecom.PhoneAccountHandle)");
    }
    public boolean hasCarrierPrivileges() {
        return false; // no SIM, no carrier
    }
    public boolean hasIccCard() {
        return false;
    }
    public boolean iccCloseLogicalChannel(int p0) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#iccCloseLogicalChannel(int)");
    }
    public byte[] iccExchangeSimIO(int p0, int p1, int p2, int p3, int p4, String p5) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#iccExchangeSimIO(int,int,int,int,int,java.lang.String)");
    }
    @Deprecated public android.telephony.IccOpenLogicalChannelResponse iccOpenLogicalChannel(String p0) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#iccOpenLogicalChannel(java.lang.String)");
    }
    public android.telephony.IccOpenLogicalChannelResponse iccOpenLogicalChannel(String p0, int p1) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#iccOpenLogicalChannel(java.lang.String,int)");
    }
    public String iccTransmitApduBasicChannel(int p0, int p1, int p2, int p3, int p4, String p5) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#iccTransmitApduBasicChannel(int,int,int,int,int,java.lang.String)");
    }
    public String iccTransmitApduLogicalChannel(int p0, int p1, int p2, int p3, int p4, int p5, String p6) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#iccTransmitApduLogicalChannel(int,int,int,int,int,int,java.lang.String)");
    }
    public boolean isConcurrentVoiceAndDataSupported() {
        return false;
    }
    public boolean isDataCapable() {
        return false; // no modem
    }
    public boolean isDataConnectionAllowed() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#isDataConnectionAllowed()");
    }
    public boolean isDataEnabled() {
        return false;
    }
    public boolean isDataEnabledForReason(int p0) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#isDataEnabledForReason(int)");
    }
    public boolean isDataRoamingEnabled() {
        return false;
    }
    public boolean isDeviceSmsCapable() {
        return false; // no cellular radio
    }
    public boolean isDeviceVoiceCapable() {
        return false;
    }
    public boolean isEmergencyNumber(String p0) {
        if (p0 == null) {
            throw new NullPointerException("number is null");
        }
        return false; // no phone: no emergency number list
    }
    public boolean isHearingAidCompatibilitySupported() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#isHearingAidCompatibilitySupported()");
    }
    public boolean isManualNetworkSelectionAllowed() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#isManualNetworkSelectionAllowed()");
    }
    public boolean isModemEnabledForSlot(int p0) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#isModemEnabledForSlot(int)");
    }
    public int isMultiSimSupported() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#isMultiSimSupported()");
    }
    public boolean isNetworkRoaming() {
        return false;
    }
    public boolean isPremiumCapabilityAvailableForPurchase(int p0) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#isPremiumCapabilityAvailableForPurchase(int)");
    }
    public boolean isRadioInterfaceCapabilitySupported(String p0) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#isRadioInterfaceCapabilitySupported(java.lang.String)");
    }
    public boolean isRttSupported() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#isRttSupported()");
    }
    @Deprecated public boolean isSmsCapable() {
        return false;
    }
    @Deprecated public boolean isTtyModeSupported() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#isTtyModeSupported()");
    }
    @Deprecated public boolean isVoiceCapable() {
        return false;
    }
    public boolean isVoicemailVibrationEnabled(android.telecom.PhoneAccountHandle p0) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#isVoicemailVibrationEnabled(android.telecom.PhoneAccountHandle)");
    }
    public boolean isWorldPhone() {
        return false;
    }
    @Deprecated public void listen(android.telephony.PhoneStateListener p0, int p1) {
    }
    public void purchasePremiumCapability(int p0, java.util.concurrent.Executor p1, java.util.function.Consumer<java.lang.Integer> p2) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#purchasePremiumCapability(int,java.util.concurrent.Executor,java.util.function.Consumer)");
    }
    public void rebootModem() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#rebootModem()");
    }
    public void registerTelephonyCallback(java.util.concurrent.Executor p0, android.telephony.TelephonyCallback p1) {
    }
    public void registerTelephonyCallback(int p0, java.util.concurrent.Executor p1, android.telephony.TelephonyCallback p2) {
    }
    /** Answers at once with no cells, as {@link #getAllCellInfo}: there is no radio. */
    public void requestCellInfoUpdate(java.util.concurrent.Executor p0, android.telephony.TelephonyManager.CellInfoCallback p1) {
        p0.execute(() -> p1.onCellInfo(java.util.Collections.emptyList()));
    }
    public android.telephony.NetworkScan requestNetworkScan(android.telephony.NetworkScanRequest p0, java.util.concurrent.Executor p1, android.telephony.TelephonyScanManager.NetworkScanCallback p2) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#requestNetworkScan(android.telephony.NetworkScanRequest,java.util.concurrent.Executor,android.telephony.TelephonyScanManager.NetworkScanCallback)");
    }
    public android.telephony.NetworkScan requestNetworkScan(int p0, android.telephony.NetworkScanRequest p1, java.util.concurrent.Executor p2, android.telephony.TelephonyScanManager.NetworkScanCallback p3) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#requestNetworkScan(int,android.telephony.NetworkScanRequest,java.util.concurrent.Executor,android.telephony.TelephonyScanManager.NetworkScanCallback)");
    }
    public void sendDialerSpecialCode(String p0) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#sendDialerSpecialCode(java.lang.String)");
    }
    public String sendEnvelopeWithStatus(String p0) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#sendEnvelopeWithStatus(java.lang.String)");
    }
    public void sendUssdRequest(String p0, android.telephony.TelephonyManager.UssdResponseCallback p1, android.os.Handler p2) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#sendUssdRequest(java.lang.String,android.telephony.TelephonyManager.UssdResponseCallback,android.os.Handler)");
    }
    public void sendVisualVoicemailSms(String p0, int p1, String p2, android.app.PendingIntent p3) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#sendVisualVoicemailSms(java.lang.String,int,java.lang.String,android.app.PendingIntent)");
    }
    public void setAllowedNetworkTypesForReason(int p0, long p1) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#setAllowedNetworkTypesForReason(int,long)");
    }
    public void setCallComposerStatus(int p0) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#setCallComposerStatus(int)");
    }
    @Deprecated public void setDataEnabled(boolean p0) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#setDataEnabled(boolean)");
    }
    public void setDataEnabledForReason(int p0, boolean p1) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#setDataEnabledForReason(int,boolean)");
    }
    public int setForbiddenPlmns(java.util.List<java.lang.String> p0) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#setForbiddenPlmns(java.util.List)");
    }
    @Deprecated public boolean setLine1NumberForDisplay(String p0, String p1) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#setLine1NumberForDisplay(java.lang.String,java.lang.String)");
    }
    public void setNetworkSelectionModeAutomatic() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#setNetworkSelectionModeAutomatic()");
    }
    public boolean setNetworkSelectionModeManual(String p0, boolean p1) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#setNetworkSelectionModeManual(java.lang.String,boolean)");
    }
    public boolean setNetworkSelectionModeManual(String p0, boolean p1, int p2) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#setNetworkSelectionModeManual(java.lang.String,boolean,int)");
    }
    public boolean setOperatorBrandOverride(String p0) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#setOperatorBrandOverride(java.lang.String)");
    }
    public boolean setPreferredNetworkTypeToGlobal() {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#setPreferredNetworkTypeToGlobal()");
    }
    public void setPreferredOpportunisticDataSubscription(int p0, boolean p1, java.util.concurrent.Executor p2, java.util.function.Consumer<java.lang.Integer> p3) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#setPreferredOpportunisticDataSubscription(int,boolean,java.util.concurrent.Executor,java.util.function.Consumer)");
    }
    public void setSignalStrengthUpdateRequest(android.telephony.SignalStrengthUpdateRequest p0) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#setSignalStrengthUpdateRequest(android.telephony.SignalStrengthUpdateRequest)");
    }
    public void setVisualVoicemailSmsFilterSettings(android.telephony.VisualVoicemailSmsFilterSettings p0) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#setVisualVoicemailSmsFilterSettings(android.telephony.VisualVoicemailSmsFilterSettings)");
    }
    public boolean setVoiceMailNumber(String p0, String p1) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#setVoiceMailNumber(java.lang.String,java.lang.String)");
    }
    @Deprecated public void setVoicemailRingtoneUri(android.telecom.PhoneAccountHandle p0, android.net.Uri p1) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#setVoicemailRingtoneUri(android.telecom.PhoneAccountHandle,android.net.Uri)");
    }
    @Deprecated public void setVoicemailVibrationEnabled(android.telecom.PhoneAccountHandle p0, boolean p1) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#setVoicemailVibrationEnabled(android.telecom.PhoneAccountHandle,boolean)");
    }
    public void switchMultiSimConfig(int p0) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#switchMultiSimConfig(int)");
    }
    public void unregisterTelephonyCallback(android.telephony.TelephonyCallback p0) {
    }
    public void updateAvailableNetworks(java.util.List<android.telephony.AvailableNetworkInfo> p0, java.util.concurrent.Executor p1, java.util.function.Consumer<java.lang.Integer> p2) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#updateAvailableNetworks(java.util.List,java.util.concurrent.Executor,java.util.function.Consumer)");
    }
    public void uploadCallComposerPicture(java.nio.file.Path p0, String p1, java.util.concurrent.Executor p2, android.os.OutcomeReceiver<android.os.ParcelUuid, android.telephony.TelephonyManager.CallComposerException> p3) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#uploadCallComposerPicture(java.nio.file.Path,java.lang.String,java.util.concurrent.Executor,android.os.OutcomeReceiver)");
    }
    public void uploadCallComposerPicture(java.io.InputStream p0, String p1, java.util.concurrent.Executor p2, android.os.OutcomeReceiver<android.os.ParcelUuid, android.telephony.TelephonyManager.CallComposerException> p3) {
        throw new droiduin.NotImplemented("android.telephony.TelephonyManager#uploadCallComposerPicture(java.io.InputStream,java.lang.String,java.util.concurrent.Executor,android.os.OutcomeReceiver)");
    }
    public static class CallComposerException extends java.lang.Exception {
        public static final int ERROR_AUTHENTICATION_FAILED = 3;
        public static final int ERROR_FILE_TOO_LARGE = 2;
        public static final int ERROR_INPUT_CLOSED = 4;
        public static final int ERROR_IO_EXCEPTION = 5;
        public static final int ERROR_NETWORK_UNAVAILABLE = 6;
        public static final int ERROR_REMOTE_END_CLOSED = 1;
        public static final int ERROR_UNKNOWN = 0;
        public CallComposerException(int p0, java.io.IOException p1) {
            throw new droiduin.NotImplemented("android.telephony.TelephonyManager.CallComposerException#<init>(int,java.io.IOException)");
        }
        public int getErrorCode() {
            throw new droiduin.NotImplemented("android.telephony.TelephonyManager.CallComposerException#getErrorCode()");
        }
        public java.io.IOException getIOException() {
            throw new droiduin.NotImplemented("android.telephony.TelephonyManager.CallComposerException#getIOException()");
        }
    }
    public abstract static class CellInfoCallback {
        public static final int ERROR_MODEM_ERROR = 2;
        public static final int ERROR_TIMEOUT = 1;
        public CellInfoCallback() {
        }
        public abstract void onCellInfo(java.util.List<android.telephony.CellInfo> p0);
        public void onError(int p0, Throwable p1) {
        }
    }
    public class ModemErrorException extends android.telephony.TelephonyManager.NetworkSlicingException {
        ModemErrorException() {
        }
    }
    public static class NetworkSlicingException extends java.lang.Exception {
        NetworkSlicingException() {
        }
    }
    public class TimeoutException extends android.telephony.TelephonyManager.NetworkSlicingException {
        TimeoutException() {
        }
    }
    public abstract static class UssdResponseCallback {
        public UssdResponseCallback() {
        }
        public void onReceiveUssdResponse(android.telephony.TelephonyManager p0, String p1, CharSequence p2) {
        }
        public void onReceiveUssdResponseFailed(android.telephony.TelephonyManager p0, String p1, int p2) {
        }
    }
}
