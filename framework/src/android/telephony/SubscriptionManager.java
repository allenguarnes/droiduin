// Inert: no SIM, so no active subscriptions and every default subscription id is invalid;
// listeners are accepted and never called. Started from the apigen stub.
package android.telephony;

public class SubscriptionManager {
    public static final String ACTION_DEFAULT_SMS_SUBSCRIPTION_CHANGED = "android.telephony.action.DEFAULT_SMS_SUBSCRIPTION_CHANGED";
    public static final String ACTION_DEFAULT_SUBSCRIPTION_CHANGED = "android.telephony.action.DEFAULT_SUBSCRIPTION_CHANGED";
    public static final String ACTION_MANAGE_SUBSCRIPTION_PLANS = "android.telephony.action.MANAGE_SUBSCRIPTION_PLANS";
    public static final String ACTION_REFRESH_SUBSCRIPTION_PLANS = "android.telephony.action.REFRESH_SUBSCRIPTION_PLANS";
    public static final int D2D_SHARING_ALL = 3;
    public static final int D2D_SHARING_ALL_CONTACTS = 1;
    public static final int D2D_SHARING_DISABLED = 0;
    public static final int D2D_SHARING_SELECTED_CONTACTS = 2;
    public static final String D2D_STATUS_SHARING = "d2d_sharing_status";
    public static final String D2D_STATUS_SHARING_SELECTED_CONTACTS = "d2d_sharing_contacts";
    public static final int DATA_ROAMING_DISABLE = 0;
    public static final int DATA_ROAMING_ENABLE = 1;
    public static final int DEFAULT_SUBSCRIPTION_ID = 2147483647;
    public static final String EXTRA_SLOT_INDEX = "android.telephony.extra.SLOT_INDEX";
    public static final String EXTRA_SUBSCRIPTION_INDEX = "android.telephony.extra.SUBSCRIPTION_INDEX";
    public static final int INVALID_SIM_SLOT_INDEX = -1;
    public static final int INVALID_SUBSCRIPTION_ID = -1;
    public static final int PHONE_NUMBER_SOURCE_CARRIER = 2;
    public static final int PHONE_NUMBER_SOURCE_IMS = 3;
    public static final int PHONE_NUMBER_SOURCE_UICC = 1;
    public static final int SERVICE_CAPABILITY_DATA = 3;
    public static final int SERVICE_CAPABILITY_SMS = 2;
    public static final int SERVICE_CAPABILITY_VOICE = 1;
    public static final int SUBSCRIPTION_TYPE_LOCAL_SIM = 0;
    public static final int SUBSCRIPTION_TYPE_REMOTE_SIM = 1;
    public static final int USAGE_SETTING_DATA_CENTRIC = 2;
    public static final int USAGE_SETTING_DEFAULT = 0;
    public static final int USAGE_SETTING_UNKNOWN = -1;
    public static final int USAGE_SETTING_VOICE_CENTRIC = 1;
    SubscriptionManager() {
    }

    private static final SubscriptionManager INSTANCE = new SubscriptionManager();

    /** The process-wide instance behind the {@code telephony_subscription_service} service. */
    @droiduin.Internal
    public static SubscriptionManager get() {
        return INSTANCE;
    }
    public void addOnOpportunisticSubscriptionsChangedListener(java.util.concurrent.Executor p0, android.telephony.SubscriptionManager.OnOpportunisticSubscriptionsChangedListener p1) {
    }
    @Deprecated public void addOnSubscriptionsChangedListener(android.telephony.SubscriptionManager.OnSubscriptionsChangedListener p0) {
    }
    public void addOnSubscriptionsChangedListener(java.util.concurrent.Executor p0, android.telephony.SubscriptionManager.OnSubscriptionsChangedListener p1) {
    }
    public void addSubscriptionsIntoGroup(java.util.List<java.lang.Integer> p0, android.os.ParcelUuid p1) {
        throw new droiduin.NotImplemented("android.telephony.SubscriptionManager#addSubscriptionsIntoGroup(java.util.List,android.os.ParcelUuid)");
    }
    public boolean canManageSubscription(android.telephony.SubscriptionInfo p0) {
        throw new droiduin.NotImplemented("android.telephony.SubscriptionManager#canManageSubscription(android.telephony.SubscriptionInfo)");
    }
    public android.telephony.SubscriptionManager createForAllUserProfiles() {
        throw new droiduin.NotImplemented("android.telephony.SubscriptionManager#createForAllUserProfiles()");
    }
    public android.os.ParcelUuid createSubscriptionGroup(java.util.List<java.lang.Integer> p0) {
        throw new droiduin.NotImplemented("android.telephony.SubscriptionManager#createSubscriptionGroup(java.util.List)");
    }
    @Deprecated public static android.telephony.SubscriptionManager from(android.content.Context p0) {
        return (SubscriptionManager) p0.getSystemService(android.content.Context.TELEPHONY_SUBSCRIPTION_SERVICE);
    }
    public java.util.List<android.telephony.SubscriptionInfo> getAccessibleSubscriptionInfoList() {
        return null;
    }
    public static int getActiveDataSubscriptionId() {
        return INVALID_SUBSCRIPTION_ID;
    }
    public android.telephony.SubscriptionInfo getActiveSubscriptionInfo(int p0) {
        return null;
    }
    public int getActiveSubscriptionInfoCount() {
        return 0;
    }
    public int getActiveSubscriptionInfoCountMax() {
        return 0;
    }
    public android.telephony.SubscriptionInfo getActiveSubscriptionInfoForSimSlotIndex(int p0) {
        return null;
    }
    public java.util.List<android.telephony.SubscriptionInfo> getActiveSubscriptionInfoList() {
        return java.util.Collections.emptyList();
    }
    public java.util.List<android.telephony.SubscriptionInfo> getAllSubscriptionInfoList() {
        throw new droiduin.NotImplemented("android.telephony.SubscriptionManager#getAllSubscriptionInfoList()");
    }
    public java.util.List<android.telephony.SubscriptionInfo> getCompleteActiveSubscriptionInfoList() {
        return java.util.Collections.emptyList();
    }
    public static int getDefaultDataSubscriptionId() {
        return INVALID_SUBSCRIPTION_ID;
    }
    public static int getDefaultSmsSubscriptionId() {
        return INVALID_SUBSCRIPTION_ID;
    }
    public static int getDefaultSubscriptionId() {
        return INVALID_SUBSCRIPTION_ID;
    }
    public static int getDefaultVoiceSubscriptionId() {
        return INVALID_SUBSCRIPTION_ID;
    }
    public java.util.List<android.net.Uri> getDeviceToDeviceStatusSharingContacts(int p0) {
        throw new droiduin.NotImplemented("android.telephony.SubscriptionManager#getDeviceToDeviceStatusSharingContacts(int)");
    }
    public int getDeviceToDeviceStatusSharingPreference(int p0) {
        throw new droiduin.NotImplemented("android.telephony.SubscriptionManager#getDeviceToDeviceStatusSharingPreference(int)");
    }
    public java.util.List<android.telephony.SubscriptionInfo> getOpportunisticSubscriptions() {
        throw new droiduin.NotImplemented("android.telephony.SubscriptionManager#getOpportunisticSubscriptions()");
    }
    public String getPhoneNumber(int p0, int p1) {
        // No subscription has a number. Reading one needs READ_PHONE_NUMBERS or READ_SMS (or
        // READ_PHONE_STATE before API 30), as AOSP's TelephonyPermissions.checkReadPhoneNumber.
        android.content.Context app = droiduin.app.Services.application();
        if (app != null && (granted(app, android.Manifest.permission.READ_PHONE_NUMBERS)
                || granted(app, android.Manifest.permission.READ_SMS)
                || (app.getApplicationInfo().targetSdkVersion < 30
                        && granted(app, android.Manifest.permission.READ_PHONE_STATE)))) {
            return "";
        }
        throw new SecurityException("getPhoneNumber: Neither user " + android.os.Process.myUid()
                + " nor current process has android.permission.READ_PHONE_NUMBERS.");
    }
    public String getPhoneNumber(int p0) {
        // No subscription has a number. Reading one needs READ_PHONE_NUMBERS or READ_SMS (or
        // READ_PHONE_STATE before API 30), as AOSP's TelephonyPermissions.checkReadPhoneNumber.
        android.content.Context app = droiduin.app.Services.application();
        if (app != null && (granted(app, android.Manifest.permission.READ_PHONE_NUMBERS)
                || granted(app, android.Manifest.permission.READ_SMS)
                || (app.getApplicationInfo().targetSdkVersion < 30
                        && granted(app, android.Manifest.permission.READ_PHONE_STATE)))) {
            return "";
        }
        throw new SecurityException("getPhoneNumber: Neither user " + android.os.Process.myUid()
                + " nor current process has android.permission.READ_PHONE_NUMBERS.");
    }
    public static int getSlotIndex(int p0) {
        return INVALID_SIM_SLOT_INDEX;
    }
    public static int getSubscriptionId(int p0) {
        return INVALID_SUBSCRIPTION_ID;
    }
    @Deprecated public int[] getSubscriptionIds(int p0) {
        return null;
    }
    public java.util.List<android.telephony.SubscriptionPlan> getSubscriptionPlans(int p0) {
        throw new droiduin.NotImplemented("android.telephony.SubscriptionManager#getSubscriptionPlans(int)");
    }
    public java.util.List<android.telephony.SubscriptionInfo> getSubscriptionsInGroup(android.os.ParcelUuid p0) {
        throw new droiduin.NotImplemented("android.telephony.SubscriptionManager#getSubscriptionsInGroup(android.os.ParcelUuid)");
    }
    public boolean isActiveSubscriptionId(int p0) {
        return false;
    }
    public boolean isNetworkRoaming(int p0) {
        throw new droiduin.NotImplemented("android.telephony.SubscriptionManager#isNetworkRoaming(int)");
    }
    public boolean isSubscriptionAssociatedWithUser(int p0) {
        throw new droiduin.NotImplemented("android.telephony.SubscriptionManager#isSubscriptionAssociatedWithUser(int)");
    }
    public static boolean isUsableSubscriptionId(int p0) {
        return false;
    }
    public static boolean isValidSubscriptionId(int p0) {
        return p0 > INVALID_SUBSCRIPTION_ID;
    }
    public void removeOnOpportunisticSubscriptionsChangedListener(android.telephony.SubscriptionManager.OnOpportunisticSubscriptionsChangedListener p0) {
    }
    public void removeOnSubscriptionsChangedListener(android.telephony.SubscriptionManager.OnSubscriptionsChangedListener p0) {
    }
    public void removeSubscriptionsFromGroup(java.util.List<java.lang.Integer> p0, android.os.ParcelUuid p1) {
        throw new droiduin.NotImplemented("android.telephony.SubscriptionManager#removeSubscriptionsFromGroup(java.util.List,android.os.ParcelUuid)");
    }
    public void setCarrierPhoneNumber(int p0, String p1) {
        throw new droiduin.NotImplemented("android.telephony.SubscriptionManager#setCarrierPhoneNumber(int,java.lang.String)");
    }
    public void setDeviceToDeviceStatusSharingContacts(int p0, java.util.List<android.net.Uri> p1) {
        throw new droiduin.NotImplemented("android.telephony.SubscriptionManager#setDeviceToDeviceStatusSharingContacts(int,java.util.List)");
    }
    public void setDeviceToDeviceStatusSharingPreference(int p0, int p1) {
        throw new droiduin.NotImplemented("android.telephony.SubscriptionManager#setDeviceToDeviceStatusSharingPreference(int,int)");
    }
    public boolean setOpportunistic(boolean p0, int p1) {
        throw new droiduin.NotImplemented("android.telephony.SubscriptionManager#setOpportunistic(boolean,int)");
    }
    public void setSubscriptionOverrideCongested(int p0, boolean p1, long p2) {
        throw new droiduin.NotImplemented("android.telephony.SubscriptionManager#setSubscriptionOverrideCongested(int,boolean,long)");
    }
    public void setSubscriptionOverrideCongested(int p0, boolean p1, int[] p2, long p3) {
        throw new droiduin.NotImplemented("android.telephony.SubscriptionManager#setSubscriptionOverrideCongested(int,boolean,int[],long)");
    }
    public void setSubscriptionOverrideUnmetered(int p0, boolean p1, long p2) {
        throw new droiduin.NotImplemented("android.telephony.SubscriptionManager#setSubscriptionOverrideUnmetered(int,boolean,long)");
    }
    public void setSubscriptionOverrideUnmetered(int p0, boolean p1, int[] p2, long p3) {
        throw new droiduin.NotImplemented("android.telephony.SubscriptionManager#setSubscriptionOverrideUnmetered(int,boolean,int[],long)");
    }
    @Deprecated public void setSubscriptionPlans(int p0, java.util.List<android.telephony.SubscriptionPlan> p1) {
        throw new droiduin.NotImplemented("android.telephony.SubscriptionManager#setSubscriptionPlans(int,java.util.List)");
    }
    public void setSubscriptionPlans(int p0, java.util.List<android.telephony.SubscriptionPlan> p1, long p2) {
        throw new droiduin.NotImplemented("android.telephony.SubscriptionManager#setSubscriptionPlans(int,java.util.List,long)");
    }
    @Deprecated public void switchToSubscription(int p0, android.app.PendingIntent p1) {
        throw new droiduin.NotImplemented("android.telephony.SubscriptionManager#switchToSubscription(int,android.app.PendingIntent)");
    }
    public static class OnOpportunisticSubscriptionsChangedListener {
        public OnOpportunisticSubscriptionsChangedListener() {
        }
        public void onOpportunisticSubscriptionsChanged() {
        }
    }
    public static class OnSubscriptionsChangedListener {
        public OnSubscriptionsChangedListener() {
        }
        public void onSubscriptionsChanged() {
        }
    }

    private static boolean granted(android.content.Context app, String permission) {
        return app.checkSelfPermission(permission)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }
}
