package android.app.admin;

/**
 * The {@code device_policy} service, inert: the device is unmanaged (no device admins, device
 * or profile owner), nothing is disabled, storage counts as encrypted per user and no password
 * quality is required. Other members throw {@link droiduin.NotImplemented}.
 */
public class DevicePolicyManager {
    private static final DevicePolicyManager INSTANCE = new DevicePolicyManager();

    public static final String ACTION_ADD_DEVICE_ADMIN = "android.app.action.ADD_DEVICE_ADMIN";
    public static final String ACTION_ADMIN_POLICY_COMPLIANCE = "android.app.action.ADMIN_POLICY_COMPLIANCE";
    public static final String ACTION_APPLICATION_DELEGATION_SCOPES_CHANGED = "android.app.action.APPLICATION_DELEGATION_SCOPES_CHANGED";
    public static final String ACTION_CHECK_POLICY_COMPLIANCE = "android.app.action.CHECK_POLICY_COMPLIANCE";
    public static final String ACTION_DEVICE_ADMIN_SERVICE = "android.app.action.DEVICE_ADMIN_SERVICE";
    public static final String ACTION_DEVICE_FINANCING_STATE_CHANGED = "android.app.admin.action.DEVICE_FINANCING_STATE_CHANGED";
    public static final String ACTION_DEVICE_OWNER_CHANGED = "android.app.action.DEVICE_OWNER_CHANGED";
    public static final String ACTION_DEVICE_POLICY_RESOURCE_UPDATED = "android.app.action.DEVICE_POLICY_RESOURCE_UPDATED";
    public static final String ACTION_GET_PROVISIONING_MODE = "android.app.action.GET_PROVISIONING_MODE";
    public static final String ACTION_MANAGED_PROFILE_PROVISIONED = "android.app.action.MANAGED_PROFILE_PROVISIONED";
    public static final String ACTION_PROFILE_OWNER_CHANGED = "android.app.action.PROFILE_OWNER_CHANGED";
    public static final String ACTION_PROVISIONING_SUCCESSFUL = "android.app.action.PROVISIONING_SUCCESSFUL";
    @Deprecated public static final String ACTION_PROVISION_MANAGED_DEVICE = "android.app.action.PROVISION_MANAGED_DEVICE";
    public static final String ACTION_PROVISION_MANAGED_PROFILE = "android.app.action.PROVISION_MANAGED_PROFILE";
    public static final String ACTION_SET_NEW_PARENT_PROFILE_PASSWORD = "android.app.action.SET_NEW_PARENT_PROFILE_PASSWORD";
    public static final String ACTION_SET_NEW_PASSWORD = "android.app.action.SET_NEW_PASSWORD";
    public static final String ACTION_START_ENCRYPTION = "android.app.action.START_ENCRYPTION";
    public static final String ACTION_SYSTEM_UPDATE_POLICY_CHANGED = "android.app.action.SYSTEM_UPDATE_POLICY_CHANGED";
    public static final int APP_FUNCTIONS_DISABLED = 1;
    public static final int APP_FUNCTIONS_DISABLED_CROSS_PROFILE = 2;
    public static final int APP_FUNCTIONS_NOT_CONTROLLED_BY_POLICY = 0;
    public static final int AUTO_TIME_DISABLED = 1;
    public static final int AUTO_TIME_ENABLED = 2;
    public static final int AUTO_TIME_NOT_CONTROLLED_BY_POLICY = 0;
    public static final int AUTO_TIME_ZONE_DISABLED = 1;
    public static final int AUTO_TIME_ZONE_ENABLED = 2;
    public static final int AUTO_TIME_ZONE_NOT_CONTROLLED_BY_POLICY = 0;
    public static final int CONTENT_PROTECTION_DISABLED = 1;
    public static final int CONTENT_PROTECTION_ENABLED = 2;
    public static final int CONTENT_PROTECTION_NOT_CONTROLLED_BY_POLICY = 0;
    public static final String DELEGATION_APP_RESTRICTIONS = "delegation-app-restrictions";
    public static final String DELEGATION_BLOCK_UNINSTALL = "delegation-block-uninstall";
    public static final String DELEGATION_CERT_INSTALL = "delegation-cert-install";
    public static final String DELEGATION_CERT_SELECTION = "delegation-cert-selection";
    public static final String DELEGATION_ENABLE_SYSTEM_APP = "delegation-enable-system-app";
    public static final String DELEGATION_INSTALL_EXISTING_PACKAGE = "delegation-install-existing-package";
    public static final String DELEGATION_KEEP_UNINSTALLED_PACKAGES = "delegation-keep-uninstalled-packages";
    public static final String DELEGATION_NETWORK_LOGGING = "delegation-network-logging";
    public static final String DELEGATION_PACKAGE_ACCESS = "delegation-package-access";
    public static final String DELEGATION_PERMISSION_GRANT = "delegation-permission-grant";
    public static final String DELEGATION_SECURITY_LOGGING = "delegation-security-logging";
    @Deprecated public static final int ENCRYPTION_STATUS_ACTIVATING = 2;
    public static final int ENCRYPTION_STATUS_ACTIVE = 3;
    public static final int ENCRYPTION_STATUS_ACTIVE_DEFAULT_KEY = 4;
    public static final int ENCRYPTION_STATUS_ACTIVE_PER_USER = 5;
    public static final int ENCRYPTION_STATUS_INACTIVE = 1;
    public static final int ENCRYPTION_STATUS_UNSUPPORTED = 0;
    public static final String EXTRA_ADD_EXPLANATION = "android.app.extra.ADD_EXPLANATION";
    public static final String EXTRA_DELEGATION_SCOPES = "android.app.extra.DELEGATION_SCOPES";
    public static final String EXTRA_DEVICE_ADMIN = "android.app.extra.DEVICE_ADMIN";
    public static final String EXTRA_DEVICE_PASSWORD_REQUIREMENT_ONLY = "android.app.extra.DEVICE_PASSWORD_REQUIREMENT_ONLY";
    public static final String EXTRA_PASSWORD_COMPLEXITY = "android.app.extra.PASSWORD_COMPLEXITY";
    public static final String EXTRA_PROVISIONING_ACCOUNT_TO_MIGRATE = "android.app.extra.PROVISIONING_ACCOUNT_TO_MIGRATE";
    public static final String EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE = "android.app.extra.PROVISIONING_ADMIN_EXTRAS_BUNDLE";
    public static final String EXTRA_PROVISIONING_ALLOWED_PROVISIONING_MODES = "android.app.extra.PROVISIONING_ALLOWED_PROVISIONING_MODES";
    public static final String EXTRA_PROVISIONING_ALLOW_OFFLINE = "android.app.extra.PROVISIONING_ALLOW_OFFLINE";
    public static final String EXTRA_PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME = "android.app.extra.PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME";
    public static final String EXTRA_PROVISIONING_DEVICE_ADMIN_MINIMUM_VERSION_CODE = "android.app.extra.PROVISIONING_DEVICE_ADMIN_MINIMUM_VERSION_CODE";
    public static final String EXTRA_PROVISIONING_DEVICE_ADMIN_PACKAGE_CHECKSUM = "android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_CHECKSUM";
    public static final String EXTRA_PROVISIONING_DEVICE_ADMIN_PACKAGE_DOWNLOAD_COOKIE_HEADER = "android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_DOWNLOAD_COOKIE_HEADER";
    public static final String EXTRA_PROVISIONING_DEVICE_ADMIN_PACKAGE_DOWNLOAD_LOCATION = "android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_DOWNLOAD_LOCATION";
    @Deprecated public static final String EXTRA_PROVISIONING_DEVICE_ADMIN_PACKAGE_NAME = "android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_NAME";
    public static final String EXTRA_PROVISIONING_DEVICE_ADMIN_SIGNATURE_CHECKSUM = "android.app.extra.PROVISIONING_DEVICE_ADMIN_SIGNATURE_CHECKSUM";
    public static final String EXTRA_PROVISIONING_DISCLAIMERS = "android.app.extra.PROVISIONING_DISCLAIMERS";
    public static final String EXTRA_PROVISIONING_DISCLAIMER_CONTENT = "android.app.extra.PROVISIONING_DISCLAIMER_CONTENT";
    public static final String EXTRA_PROVISIONING_DISCLAIMER_HEADER = "android.app.extra.PROVISIONING_DISCLAIMER_HEADER";
    @Deprecated public static final String EXTRA_PROVISIONING_EMAIL_ADDRESS = "android.app.extra.PROVISIONING_EMAIL_ADDRESS";
    public static final String EXTRA_PROVISIONING_IMEI = "android.app.extra.PROVISIONING_IMEI";
    public static final String EXTRA_PROVISIONING_KEEP_ACCOUNT_ON_MIGRATION = "android.app.extra.PROVISIONING_KEEP_ACCOUNT_ON_MIGRATION";
    @Deprecated public static final String EXTRA_PROVISIONING_KEEP_SCREEN_ON = "android.app.extra.PROVISIONING_KEEP_SCREEN_ON";
    public static final String EXTRA_PROVISIONING_LEAVE_ALL_SYSTEM_APPS_ENABLED = "android.app.extra.PROVISIONING_LEAVE_ALL_SYSTEM_APPS_ENABLED";
    public static final String EXTRA_PROVISIONING_LOCALE = "android.app.extra.PROVISIONING_LOCALE";
    public static final String EXTRA_PROVISIONING_LOCAL_TIME = "android.app.extra.PROVISIONING_LOCAL_TIME";
    @Deprecated public static final String EXTRA_PROVISIONING_LOGO_URI = "android.app.extra.PROVISIONING_LOGO_URI";
    @Deprecated public static final String EXTRA_PROVISIONING_MAIN_COLOR = "android.app.extra.PROVISIONING_MAIN_COLOR";
    public static final String EXTRA_PROVISIONING_MODE = "android.app.extra.PROVISIONING_MODE";
    public static final String EXTRA_PROVISIONING_SENSORS_PERMISSION_GRANT_OPT_OUT = "android.app.extra.PROVISIONING_SENSORS_PERMISSION_GRANT_OPT_OUT";
    public static final String EXTRA_PROVISIONING_SERIAL_NUMBER = "android.app.extra.PROVISIONING_SERIAL_NUMBER";
    public static final String EXTRA_PROVISIONING_SHOULD_LAUNCH_RESULT_INTENT = "android.app.extra.PROVISIONING_SHOULD_LAUNCH_RESULT_INTENT";
    public static final String EXTRA_PROVISIONING_SKIP_EDUCATION_SCREENS = "android.app.extra.PROVISIONING_SKIP_EDUCATION_SCREENS";
    public static final String EXTRA_PROVISIONING_SKIP_ENCRYPTION = "android.app.extra.PROVISIONING_SKIP_ENCRYPTION";
    @Deprecated public static final String EXTRA_PROVISIONING_SKIP_USER_CONSENT = "android.app.extra.PROVISIONING_SKIP_USER_CONSENT";
    public static final String EXTRA_PROVISIONING_TIME_ZONE = "android.app.extra.PROVISIONING_TIME_ZONE";
    public static final String EXTRA_PROVISIONING_USE_MOBILE_DATA = "android.app.extra.PROVISIONING_USE_MOBILE_DATA";
    public static final String EXTRA_PROVISIONING_WIFI_ANONYMOUS_IDENTITY = "android.app.extra.PROVISIONING_WIFI_ANONYMOUS_IDENTITY";
    public static final String EXTRA_PROVISIONING_WIFI_CA_CERTIFICATE = "android.app.extra.PROVISIONING_WIFI_CA_CERTIFICATE";
    public static final String EXTRA_PROVISIONING_WIFI_DOMAIN = "android.app.extra.PROVISIONING_WIFI_DOMAIN";
    public static final String EXTRA_PROVISIONING_WIFI_EAP_METHOD = "android.app.extra.PROVISIONING_WIFI_EAP_METHOD";
    public static final String EXTRA_PROVISIONING_WIFI_HIDDEN = "android.app.extra.PROVISIONING_WIFI_HIDDEN";
    public static final String EXTRA_PROVISIONING_WIFI_IDENTITY = "android.app.extra.PROVISIONING_WIFI_IDENTITY";
    public static final String EXTRA_PROVISIONING_WIFI_PAC_URL = "android.app.extra.PROVISIONING_WIFI_PAC_URL";
    public static final String EXTRA_PROVISIONING_WIFI_PASSWORD = "android.app.extra.PROVISIONING_WIFI_PASSWORD";
    public static final String EXTRA_PROVISIONING_WIFI_PHASE2_AUTH = "android.app.extra.PROVISIONING_WIFI_PHASE2_AUTH";
    public static final String EXTRA_PROVISIONING_WIFI_PROXY_BYPASS = "android.app.extra.PROVISIONING_WIFI_PROXY_BYPASS";
    public static final String EXTRA_PROVISIONING_WIFI_PROXY_HOST = "android.app.extra.PROVISIONING_WIFI_PROXY_HOST";
    public static final String EXTRA_PROVISIONING_WIFI_PROXY_PORT = "android.app.extra.PROVISIONING_WIFI_PROXY_PORT";
    public static final String EXTRA_PROVISIONING_WIFI_SECURITY_TYPE = "android.app.extra.PROVISIONING_WIFI_SECURITY_TYPE";
    public static final String EXTRA_PROVISIONING_WIFI_SSID = "android.app.extra.PROVISIONING_WIFI_SSID";
    public static final String EXTRA_PROVISIONING_WIFI_USER_CERTIFICATE = "android.app.extra.PROVISIONING_WIFI_USER_CERTIFICATE";
    public static final String EXTRA_RESOURCE_IDS = "android.app.extra.RESOURCE_IDS";
    public static final String EXTRA_RESOURCE_TYPE = "android.app.extra.RESOURCE_TYPE";
    public static final int EXTRA_RESOURCE_TYPE_DRAWABLE = 1;
    public static final int EXTRA_RESOURCE_TYPE_STRING = 2;
    public static final String EXTRA_RESULT_LAUNCH_INTENT = "android.app.extra.RESULT_LAUNCH_INTENT";
    public static final int FLAG_EVICT_CREDENTIAL_ENCRYPTION_KEY = 1;
    public static final int FLAG_MANAGED_CAN_ACCESS_PARENT = 2;
    public static final int FLAG_PARENT_CAN_ACCESS_MANAGED = 1;
    public static final int ID_TYPE_BASE_INFO = 1;
    public static final int ID_TYPE_IMEI = 4;
    public static final int ID_TYPE_INDIVIDUAL_ATTESTATION = 16;
    public static final int ID_TYPE_MEID = 8;
    public static final int ID_TYPE_SERIAL = 2;
    public static final int INSTALLKEY_REQUEST_CREDENTIALS_ACCESS = 1;
    public static final int INSTALLKEY_SET_USER_SELECTABLE = 2;
    public static final int KEYGUARD_DISABLE_BIOMETRICS = 416;
    public static final int KEYGUARD_DISABLE_FACE = 128;
    public static final int KEYGUARD_DISABLE_FEATURES_ALL = 2147483647;
    public static final int KEYGUARD_DISABLE_FEATURES_NONE = 0;
    public static final int KEYGUARD_DISABLE_FINGERPRINT = 32;
    public static final int KEYGUARD_DISABLE_IRIS = 256;
    @Deprecated public static final int KEYGUARD_DISABLE_REMOTE_INPUT = 64;
    public static final int KEYGUARD_DISABLE_SECURE_CAMERA = 2;
    public static final int KEYGUARD_DISABLE_SECURE_NOTIFICATIONS = 4;
    public static final int KEYGUARD_DISABLE_SHORTCUTS_ALL = 512;
    public static final int KEYGUARD_DISABLE_TRUST_AGENTS = 16;
    public static final int KEYGUARD_DISABLE_UNREDACTED_NOTIFICATIONS = 8;
    public static final int KEYGUARD_DISABLE_WIDGETS_ALL = 1;
    public static final int LEAVE_ALL_SYSTEM_APPS_ENABLED = 16;
    public static final int LOCK_TASK_FEATURE_BLOCK_ACTIVITY_START_IN_TASK = 64;
    public static final int LOCK_TASK_FEATURE_GLOBAL_ACTIONS = 16;
    public static final int LOCK_TASK_FEATURE_HOME = 4;
    public static final int LOCK_TASK_FEATURE_KEYGUARD = 32;
    public static final int LOCK_TASK_FEATURE_NONE = 0;
    public static final int LOCK_TASK_FEATURE_NOTIFICATIONS = 2;
    public static final int LOCK_TASK_FEATURE_OVERVIEW = 8;
    public static final int LOCK_TASK_FEATURE_SYSTEM_INFO = 1;
    public static final int MAKE_USER_EPHEMERAL = 2;
    public static final String MIME_TYPE_PROVISIONING_NFC = "application/com.android.managedprovisioning";
    public static final int MTE_DISABLED = 2;
    public static final int MTE_ENABLED = 1;
    public static final int MTE_NOT_CONTROLLED_BY_POLICY = 0;
    public static final int NEARBY_STREAMING_DISABLED = 1;
    public static final int NEARBY_STREAMING_ENABLED = 2;
    public static final int NEARBY_STREAMING_NOT_CONTROLLED_BY_POLICY = 0;
    public static final int NEARBY_STREAMING_SAME_MANAGED_ACCOUNT_ONLY = 3;
    public static final int OPERATION_SAFETY_REASON_DRIVING_DISTRACTION = 1;
    public static final int PASSWORD_COMPLEXITY_HIGH = 327680;
    public static final int PASSWORD_COMPLEXITY_LOW = 65536;
    public static final int PASSWORD_COMPLEXITY_MEDIUM = 196608;
    public static final int PASSWORD_COMPLEXITY_NONE = 0;
    public static final int PASSWORD_QUALITY_ALPHABETIC = 262144;
    public static final int PASSWORD_QUALITY_ALPHANUMERIC = 327680;
    public static final int PASSWORD_QUALITY_BIOMETRIC_WEAK = 32768;
    public static final int PASSWORD_QUALITY_COMPLEX = 393216;
    public static final int PASSWORD_QUALITY_NUMERIC = 131072;
    public static final int PASSWORD_QUALITY_NUMERIC_COMPLEX = 196608;
    public static final int PASSWORD_QUALITY_SOMETHING = 65536;
    public static final int PASSWORD_QUALITY_UNSPECIFIED = 0;
    public static final int PERMISSION_GRANT_STATE_DEFAULT = 0;
    public static final int PERMISSION_GRANT_STATE_DENIED = 2;
    public static final int PERMISSION_GRANT_STATE_GRANTED = 1;
    public static final int PERMISSION_POLICY_AUTO_DENY = 2;
    public static final int PERMISSION_POLICY_AUTO_GRANT = 1;
    public static final int PERMISSION_POLICY_PROMPT = 0;
    public static final int PERSONAL_APPS_NOT_SUSPENDED = 0;
    public static final int PERSONAL_APPS_SUSPENDED_EXPLICITLY = 1;
    public static final int PERSONAL_APPS_SUSPENDED_PROFILE_TIMEOUT = 2;
    public static final String POLICY_DISABLE_CAMERA = "policy_disable_camera";
    public static final String POLICY_DISABLE_SCREEN_CAPTURE = "policy_disable_screen_capture";
    public static final int PRIVATE_DNS_MODE_OFF = 1;
    public static final int PRIVATE_DNS_MODE_OPPORTUNISTIC = 2;
    public static final int PRIVATE_DNS_MODE_PROVIDER_HOSTNAME = 3;
    public static final int PRIVATE_DNS_MODE_UNKNOWN = 0;
    public static final int PRIVATE_DNS_SET_ERROR_FAILURE_SETTING = 2;
    public static final int PRIVATE_DNS_SET_ERROR_HOST_NOT_SERVING = 1;
    public static final int PRIVATE_DNS_SET_NO_ERROR = 0;
    public static final int PROVISIONING_MODE_FULLY_MANAGED_DEVICE = 1;
    public static final int PROVISIONING_MODE_MANAGED_PROFILE = 2;
    public static final int PROVISIONING_MODE_MANAGED_PROFILE_ON_PERSONAL_DEVICE = 3;
    public static final int RESET_PASSWORD_DO_NOT_ASK_CREDENTIALS_ON_BOOT = 2;
    public static final int RESET_PASSWORD_REQUIRE_ENTRY = 1;
    public static final int SKIP_SETUP_WIZARD = 1;
    public static final int WIFI_SECURITY_ENTERPRISE_192 = 3;
    public static final int WIFI_SECURITY_ENTERPRISE_EAP = 2;
    public static final int WIFI_SECURITY_OPEN = 0;
    public static final int WIFI_SECURITY_PERSONAL = 1;
    public static final int WIPE_EUICC = 4;
    public static final int WIPE_EXTERNAL_STORAGE = 1;
    public static final int WIPE_RESET_PROTECTION_DATA = 2;
    public static final int WIPE_SILENTLY = 8;
    DevicePolicyManager() {
    }

    /** The process's device policy service. */
    @droiduin.Internal
    public static DevicePolicyManager get() {
        return INSTANCE;
    }
    public void acknowledgeDeviceCompliant() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#acknowledgeDeviceCompliant()");
    }
    public void addCrossProfileIntentFilter(android.content.ComponentName p0, android.content.IntentFilter p1, int p2) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#addCrossProfileIntentFilter(android.content.ComponentName,android.content.IntentFilter,int)");
    }
    public boolean addCrossProfileWidgetProvider(android.content.ComponentName p0, String p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#addCrossProfileWidgetProvider(android.content.ComponentName,java.lang.String)");
    }
    public int addOverrideApn(android.content.ComponentName p0, android.telephony.data.ApnSetting p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#addOverrideApn(android.content.ComponentName,android.telephony.data.ApnSetting)");
    }
    public void addPersistentPreferredActivity(android.content.ComponentName p0, android.content.IntentFilter p1, android.content.ComponentName p2) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#addPersistentPreferredActivity(android.content.ComponentName,android.content.IntentFilter,android.content.ComponentName)");
    }
    public void addUserRestriction(android.content.ComponentName p0, String p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#addUserRestriction(android.content.ComponentName,java.lang.String)");
    }
    public void addUserRestrictionGlobally(String p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#addUserRestrictionGlobally(java.lang.String)");
    }
    public boolean bindDeviceAdminServiceAsUser(android.content.ComponentName p0, android.content.Intent p1, android.content.ServiceConnection p2, int p3, android.os.UserHandle p4) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#bindDeviceAdminServiceAsUser(android.content.ComponentName,android.content.Intent,android.content.ServiceConnection,int,android.os.UserHandle)");
    }
    public boolean bindDeviceAdminServiceAsUser(android.content.ComponentName p0, android.content.Intent p1, android.content.ServiceConnection p2, android.content.Context.BindServiceFlags p3, android.os.UserHandle p4) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#bindDeviceAdminServiceAsUser(android.content.ComponentName,android.content.Intent,android.content.ServiceConnection,android.content.Context.BindServiceFlags,android.os.UserHandle)");
    }
    public boolean canAdminGrantSensorsPermissions() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#canAdminGrantSensorsPermissions()");
    }
    public boolean canUsbDataSignalingBeDisabled() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#canUsbDataSignalingBeDisabled()");
    }
    public void clearApplicationUserData(android.content.ComponentName p0, String p1, java.util.concurrent.Executor p2, android.app.admin.DevicePolicyManager.OnClearApplicationUserDataListener p3) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#clearApplicationUserData(android.content.ComponentName,java.lang.String,java.util.concurrent.Executor,android.app.admin.DevicePolicyManager.OnClearApplicationUserDataListener)");
    }
    public void clearCrossProfileIntentFilters(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#clearCrossProfileIntentFilters(android.content.ComponentName)");
    }
    @Deprecated public void clearDeviceOwnerApp(String p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#clearDeviceOwnerApp(java.lang.String)");
    }
    public void clearPackagePersistentPreferredActivities(android.content.ComponentName p0, String p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#clearPackagePersistentPreferredActivities(android.content.ComponentName,java.lang.String)");
    }
    @Deprecated public void clearProfileOwner(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#clearProfileOwner(android.content.ComponentName)");
    }
    public boolean clearResetPasswordToken(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#clearResetPasswordToken(android.content.ComponentName)");
    }
    public void clearUserRestriction(android.content.ComponentName p0, String p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#clearUserRestriction(android.content.ComponentName,java.lang.String)");
    }
    public android.content.Intent createAdminSupportIntent(String p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#createAdminSupportIntent(java.lang.String)");
    }
    public android.os.UserHandle createAndManageUser(android.content.ComponentName p0, String p1, android.content.ComponentName p2, android.os.PersistableBundle p3, int p4) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#createAndManageUser(android.content.ComponentName,java.lang.String,android.content.ComponentName,android.os.PersistableBundle,int)");
    }
    public void enableSystemApp(android.content.ComponentName p0, String p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#enableSystemApp(android.content.ComponentName,java.lang.String)");
    }
    public int enableSystemApp(android.content.ComponentName p0, android.content.Intent p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#enableSystemApp(android.content.ComponentName,android.content.Intent)");
    }
    public android.security.AttestedKeyPair generateKeyPair(android.content.ComponentName p0, String p1, android.security.keystore.KeyGenParameterSpec p2, int p3) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#generateKeyPair(android.content.ComponentName,java.lang.String,android.security.keystore.KeyGenParameterSpec,int)");
    }
    public String[] getAccountTypesWithManagementDisabled() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getAccountTypesWithManagementDisabled()");
    }
    public java.util.List<android.content.ComponentName> getActiveAdmins() {
        return null; // as Android with no active admins
    }
    public java.util.Set<java.lang.String> getAffiliationIds(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getAffiliationIds(android.content.ComponentName)");
    }
    public java.util.Set<java.lang.String> getAlwaysOnVpnLockdownWhitelist(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getAlwaysOnVpnLockdownWhitelist(android.content.ComponentName)");
    }
    public String getAlwaysOnVpnPackage(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getAlwaysOnVpnPackage(android.content.ComponentName)");
    }
    public int getAppFunctionsPolicy() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getAppFunctionsPolicy()");
    }
    public android.os.Bundle getApplicationRestrictions(android.content.ComponentName p0, String p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getApplicationRestrictions(android.content.ComponentName,java.lang.String)");
    }
    @Deprecated public String getApplicationRestrictionsManagingPackage(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getApplicationRestrictionsManagingPackage(android.content.ComponentName)");
    }
    public boolean getAutoTimeEnabled(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getAutoTimeEnabled(android.content.ComponentName)");
    }
    public int getAutoTimePolicy() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getAutoTimePolicy()");
    }
    @Deprecated public boolean getAutoTimeRequired() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getAutoTimeRequired()");
    }
    public boolean getAutoTimeZoneEnabled(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getAutoTimeZoneEnabled(android.content.ComponentName)");
    }
    public int getAutoTimeZonePolicy() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getAutoTimeZonePolicy()");
    }
    public java.util.List<android.os.UserHandle> getBindDeviceAdminTargetUsers(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getBindDeviceAdminTargetUsers(android.content.ComponentName)");
    }
    public boolean getBluetoothContactSharingDisabled(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getBluetoothContactSharingDisabled(android.content.ComponentName)");
    }
    public boolean getCameraDisabled(android.content.ComponentName p0) {
        return false;
    }
    @Deprecated public String getCertInstallerPackage(android.content.ComponentName p0) throws java.lang.SecurityException {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getCertInstallerPackage(android.content.ComponentName)");
    }
    public int getContentProtectionPolicy(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getContentProtectionPolicy(android.content.ComponentName)");
    }
    public android.app.admin.PackagePolicy getCredentialManagerPolicy() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getCredentialManagerPolicy()");
    }
    @Deprecated public java.util.Set<java.lang.String> getCrossProfileCalendarPackages(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getCrossProfileCalendarPackages(android.content.ComponentName)");
    }
    @Deprecated public boolean getCrossProfileCallerIdDisabled(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getCrossProfileCallerIdDisabled(android.content.ComponentName)");
    }
    @Deprecated public boolean getCrossProfileContactsSearchDisabled(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getCrossProfileContactsSearchDisabled(android.content.ComponentName)");
    }
    public java.util.Set<java.lang.String> getCrossProfilePackages(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getCrossProfilePackages(android.content.ComponentName)");
    }
    public java.util.List<java.lang.String> getCrossProfileWidgetProviders(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getCrossProfileWidgetProviders(android.content.ComponentName)");
    }
    public int getCurrentFailedPasswordAttempts() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getCurrentFailedPasswordAttempts()");
    }
    public java.util.List<java.lang.String> getDelegatePackages(android.content.ComponentName p0, String p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getDelegatePackages(android.content.ComponentName,java.lang.String)");
    }
    public java.util.List<java.lang.String> getDelegatedScopes(android.content.ComponentName p0, String p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getDelegatedScopes(android.content.ComponentName,java.lang.String)");
    }
    public CharSequence getDeviceOwnerLockScreenInfo() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getDeviceOwnerLockScreenInfo()");
    }
    public String getDevicePolicyManagementRoleHolderPackage() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getDevicePolicyManagementRoleHolderPackage()");
    }
    public CharSequence getEndUserSessionMessage(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getEndUserSessionMessage(android.content.ComponentName)");
    }
    public String getEnrollmentSpecificId() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getEnrollmentSpecificId()");
    }
    public android.app.admin.FactoryResetProtectionPolicy getFactoryResetProtectionPolicy(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getFactoryResetProtectionPolicy(android.content.ComponentName)");
    }
    public String getGlobalPrivateDnsHost(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getGlobalPrivateDnsHost(android.content.ComponentName)");
    }
    public int getGlobalPrivateDnsMode(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getGlobalPrivateDnsMode(android.content.ComponentName)");
    }
    public java.util.List<byte[]> getInstalledCaCerts(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getInstalledCaCerts(android.content.ComponentName)");
    }
    public java.util.List<java.lang.String> getKeepUninstalledPackages(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getKeepUninstalledPackages(android.content.ComponentName)");
    }
    public java.util.Map<java.lang.Integer, java.util.Set<java.lang.String>> getKeyPairGrants(String p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getKeyPairGrants(java.lang.String)");
    }
    public int getKeyguardDisabledFeatures(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getKeyguardDisabledFeatures(android.content.ComponentName)");
    }
    public int getLockTaskFeatures(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getLockTaskFeatures(android.content.ComponentName)");
    }
    public String[] getLockTaskPackages(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getLockTaskPackages(android.content.ComponentName)");
    }
    public CharSequence getLongSupportMessage(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getLongSupportMessage(android.content.ComponentName)");
    }
    public android.app.admin.PackagePolicy getManagedProfileCallerIdAccessPolicy() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getManagedProfileCallerIdAccessPolicy()");
    }
    public android.app.admin.PackagePolicy getManagedProfileContactsAccessPolicy() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getManagedProfileContactsAccessPolicy()");
    }
    public long getManagedProfileMaximumTimeOff(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getManagedProfileMaximumTimeOff(android.content.ComponentName)");
    }
    public android.app.admin.ManagedSubscriptionsPolicy getManagedSubscriptionsPolicy() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getManagedSubscriptionsPolicy()");
    }
    public int getMaximumFailedPasswordsForWipe(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getMaximumFailedPasswordsForWipe(android.content.ComponentName)");
    }
    public long getMaximumTimeToLock(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getMaximumTimeToLock(android.content.ComponentName)");
    }
    public java.util.List<java.lang.String> getMeteredDataDisabledPackages(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getMeteredDataDisabledPackages(android.content.ComponentName)");
    }
    public int getMinimumRequiredWifiSecurityLevel() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getMinimumRequiredWifiSecurityLevel()");
    }
    public int getMtePolicy() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getMtePolicy()");
    }
    public int getNearbyAppStreamingPolicy() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getNearbyAppStreamingPolicy()");
    }
    public int getNearbyNotificationStreamingPolicy() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getNearbyNotificationStreamingPolicy()");
    }
    @Deprecated public int getOrganizationColor(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getOrganizationColor(android.content.ComponentName)");
    }
    public CharSequence getOrganizationName(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getOrganizationName(android.content.ComponentName)");
    }
    public java.util.List<android.telephony.data.ApnSetting> getOverrideApns(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getOverrideApns(android.content.ComponentName)");
    }
    public android.app.admin.DevicePolicyManager getParentProfileInstance(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getParentProfileInstance(android.content.ComponentName)");
    }
    public int getPasswordComplexity() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getPasswordComplexity()");
    }
    public long getPasswordExpiration(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getPasswordExpiration(android.content.ComponentName)");
    }
    public long getPasswordExpirationTimeout(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getPasswordExpirationTimeout(android.content.ComponentName)");
    }
    public int getPasswordHistoryLength(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getPasswordHistoryLength(android.content.ComponentName)");
    }
    public int getPasswordMaximumLength(int p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getPasswordMaximumLength(int)");
    }
    @Deprecated public int getPasswordMinimumLength(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getPasswordMinimumLength(android.content.ComponentName)");
    }
    @Deprecated public int getPasswordMinimumLetters(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getPasswordMinimumLetters(android.content.ComponentName)");
    }
    @Deprecated public int getPasswordMinimumLowerCase(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getPasswordMinimumLowerCase(android.content.ComponentName)");
    }
    @Deprecated public int getPasswordMinimumNonLetter(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getPasswordMinimumNonLetter(android.content.ComponentName)");
    }
    @Deprecated public int getPasswordMinimumNumeric(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getPasswordMinimumNumeric(android.content.ComponentName)");
    }
    @Deprecated public int getPasswordMinimumSymbols(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getPasswordMinimumSymbols(android.content.ComponentName)");
    }
    @Deprecated public int getPasswordMinimumUpperCase(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getPasswordMinimumUpperCase(android.content.ComponentName)");
    }
    @Deprecated public int getPasswordQuality(android.content.ComponentName p0) {
        return PASSWORD_QUALITY_UNSPECIFIED;
    }
    public android.app.admin.SystemUpdateInfo getPendingSystemUpdate(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getPendingSystemUpdate(android.content.ComponentName)");
    }
    public int getPermissionGrantState(android.content.ComponentName p0, String p1, String p2) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getPermissionGrantState(android.content.ComponentName,java.lang.String,java.lang.String)");
    }
    public int getPermissionPolicy(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getPermissionPolicy(android.content.ComponentName)");
    }
    public java.util.List<java.lang.String> getPermittedAccessibilityServices(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getPermittedAccessibilityServices(android.content.ComponentName)");
    }
    public java.util.List<java.lang.String> getPermittedCrossProfileNotificationListeners(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getPermittedCrossProfileNotificationListeners(android.content.ComponentName)");
    }
    public java.util.List<java.lang.String> getPermittedInputMethods(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getPermittedInputMethods(android.content.ComponentName)");
    }
    public int getPersonalAppsSuspendedReasons(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getPersonalAppsSuspendedReasons(android.content.ComponentName)");
    }
    public java.util.List<android.app.admin.PreferentialNetworkServiceConfig> getPreferentialNetworkServiceConfigs() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getPreferentialNetworkServiceConfigs()");
    }
    public int getRequiredPasswordComplexity() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getRequiredPasswordComplexity()");
    }
    public long getRequiredStrongAuthTimeout(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getRequiredStrongAuthTimeout(android.content.ComponentName)");
    }
    public android.app.admin.DevicePolicyResourcesManager getResources() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getResources()");
    }
    public boolean getScreenCaptureDisabled(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getScreenCaptureDisabled(android.content.ComponentName)");
    }
    public java.util.List<android.os.UserHandle> getSecondaryUsers(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getSecondaryUsers(android.content.ComponentName)");
    }
    public CharSequence getShortSupportMessage(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getShortSupportMessage(android.content.ComponentName)");
    }
    public CharSequence getStartUserSessionMessage(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getStartUserSessionMessage(android.content.ComponentName)");
    }
    @Deprecated public boolean getStorageEncryption(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getStorageEncryption(android.content.ComponentName)");
    }
    public int getStorageEncryptionStatus() {
        return ENCRYPTION_STATUS_ACTIVE_PER_USER;
    }
    public java.util.Set<java.lang.Integer> getSubscriptionIds() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getSubscriptionIds()");
    }
    public android.app.admin.SystemUpdatePolicy getSystemUpdatePolicy() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getSystemUpdatePolicy()");
    }
    public android.os.PersistableBundle getTransferOwnershipBundle() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getTransferOwnershipBundle()");
    }
    public java.util.List<android.os.PersistableBundle> getTrustAgentConfiguration(android.content.ComponentName p0, android.content.ComponentName p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getTrustAgentConfiguration(android.content.ComponentName,android.content.ComponentName)");
    }
    public java.util.List<java.lang.String> getUserControlDisabledPackages(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getUserControlDisabledPackages(android.content.ComponentName)");
    }
    public android.os.Bundle getUserRestrictions(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getUserRestrictions(android.content.ComponentName)");
    }
    public android.os.Bundle getUserRestrictionsGlobally() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getUserRestrictionsGlobally()");
    }
    public String getWifiMacAddress(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getWifiMacAddress(android.content.ComponentName)");
    }
    public android.app.admin.WifiSsidPolicy getWifiSsidPolicy() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#getWifiSsidPolicy()");
    }
    public boolean grantKeyPairToApp(android.content.ComponentName p0, String p1, String p2) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#grantKeyPairToApp(android.content.ComponentName,java.lang.String,java.lang.String)");
    }
    public boolean grantKeyPairToWifiAuth(String p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#grantKeyPairToWifiAuth(java.lang.String)");
    }
    public boolean hasCaCertInstalled(android.content.ComponentName p0, byte[] p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#hasCaCertInstalled(android.content.ComponentName,byte[])");
    }
    public boolean hasGrantedPolicy(android.content.ComponentName p0, int p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#hasGrantedPolicy(android.content.ComponentName,int)");
    }
    public boolean hasKeyPair(String p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#hasKeyPair(java.lang.String)");
    }
    public boolean hasLockdownAdminConfiguredNetworks(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#hasLockdownAdminConfiguredNetworks(android.content.ComponentName)");
    }
    public boolean installCaCert(android.content.ComponentName p0, byte[] p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#installCaCert(android.content.ComponentName,byte[])");
    }
    public boolean installExistingPackage(android.content.ComponentName p0, String p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#installExistingPackage(android.content.ComponentName,java.lang.String)");
    }
    public boolean installKeyPair(android.content.ComponentName p0, java.security.PrivateKey p1, java.security.cert.Certificate p2, String p3) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#installKeyPair(android.content.ComponentName,java.security.PrivateKey,java.security.cert.Certificate,java.lang.String)");
    }
    public boolean installKeyPair(android.content.ComponentName p0, java.security.PrivateKey p1, java.security.cert.Certificate[] p2, String p3, boolean p4) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#installKeyPair(android.content.ComponentName,java.security.PrivateKey,java.security.cert.Certificate[],java.lang.String,boolean)");
    }
    public boolean installKeyPair(android.content.ComponentName p0, java.security.PrivateKey p1, java.security.cert.Certificate[] p2, String p3, int p4) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#installKeyPair(android.content.ComponentName,java.security.PrivateKey,java.security.cert.Certificate[],java.lang.String,int)");
    }
    public void installSystemUpdate(android.content.ComponentName p0, android.net.Uri p1, java.util.concurrent.Executor p2, android.app.admin.DevicePolicyManager.InstallSystemUpdateCallback p3) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#installSystemUpdate(android.content.ComponentName,android.net.Uri,java.util.concurrent.Executor,android.app.admin.DevicePolicyManager.InstallSystemUpdateCallback)");
    }
    public boolean isActivePasswordSufficient() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isActivePasswordSufficient()");
    }
    public boolean isActivePasswordSufficientForDeviceRequirement() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isActivePasswordSufficientForDeviceRequirement()");
    }
    public boolean isAdminActive(android.content.ComponentName p0) {
        return false;
    }
    public boolean isAffiliatedUser() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isAffiliatedUser()");
    }
    public boolean isAlwaysOnVpnLockdownEnabled(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isAlwaysOnVpnLockdownEnabled(android.content.ComponentName)");
    }
    public boolean isApplicationHidden(android.content.ComponentName p0, String p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isApplicationHidden(android.content.ComponentName,java.lang.String)");
    }
    public boolean isBackupServiceEnabled(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isBackupServiceEnabled(android.content.ComponentName)");
    }
    @Deprecated public boolean isCallerApplicationRestrictionsManagingPackage() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isCallerApplicationRestrictionsManagingPackage()");
    }
    public boolean isCommonCriteriaModeEnabled(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isCommonCriteriaModeEnabled(android.content.ComponentName)");
    }
    public boolean isComplianceAcknowledgementRequired() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isComplianceAcknowledgementRequired()");
    }
    public boolean isDeviceFinanced() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isDeviceFinanced()");
    }
    public boolean isDeviceIdAttestationSupported() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isDeviceIdAttestationSupported()");
    }
    public boolean isDeviceOwnerApp(String p0) {
        return false;
    }
    public boolean isEphemeralUser(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isEphemeralUser(android.content.ComponentName)");
    }
    public boolean isKeyPairGrantedToWifiAuth(String p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isKeyPairGrantedToWifiAuth(java.lang.String)");
    }
    public boolean isLockTaskPermitted(String p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isLockTaskPermitted(java.lang.String)");
    }
    public boolean isLogoutEnabled() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isLogoutEnabled()");
    }
    public boolean isManagedProfile(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isManagedProfile(android.content.ComponentName)");
    }
    public boolean isMasterVolumeMuted(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isMasterVolumeMuted(android.content.ComponentName)");
    }
    public static boolean isMtePolicyEnforced() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isMtePolicyEnforced()");
    }
    public boolean isNetworkLoggingEnabled(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isNetworkLoggingEnabled(android.content.ComponentName)");
    }
    public boolean isOrganizationOwnedDeviceWithManagedProfile() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isOrganizationOwnedDeviceWithManagedProfile()");
    }
    public boolean isOverrideApnEnabled(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isOverrideApnEnabled(android.content.ComponentName)");
    }
    public boolean isPackageSuspended(android.content.ComponentName p0, String p1) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isPackageSuspended(android.content.ComponentName,java.lang.String)");
    }
    public boolean isPreferentialNetworkServiceEnabled() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isPreferentialNetworkServiceEnabled()");
    }
    public boolean isProfileOwnerApp(String p0) {
        return false;
    }
    public boolean isProvisioningAllowed(String p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isProvisioningAllowed(java.lang.String)");
    }
    public boolean isResetPasswordTokenActive(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isResetPasswordTokenActive(android.content.ComponentName)");
    }
    public boolean isSafeOperation(int p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isSafeOperation(int)");
    }
    public boolean isSecurityLoggingEnabled(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isSecurityLoggingEnabled(android.content.ComponentName)");
    }
    public boolean isStatusBarDisabled() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isStatusBarDisabled()");
    }
    public boolean isUninstallBlocked(android.content.ComponentName p0, String p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isUninstallBlocked(android.content.ComponentName,java.lang.String)");
    }
    public boolean isUniqueDeviceAttestationSupported() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isUniqueDeviceAttestationSupported()");
    }
    public boolean isUsbDataSignalingEnabled() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isUsbDataSignalingEnabled()");
    }
    public boolean isUsingUnifiedPassword(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#isUsingUnifiedPassword(android.content.ComponentName)");
    }
    public java.util.List<android.os.UserHandle> listForegroundAffiliatedUsers() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#listForegroundAffiliatedUsers()");
    }
    public void lockNow() {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#lockNow()");
    }
    public void lockNow(int p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#lockNow(int)");
    }
    public int logoutUser(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#logoutUser(android.content.ComponentName)");
    }
    public void reboot(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#reboot(android.content.ComponentName)");
    }
    public void removeActiveAdmin(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#removeActiveAdmin(android.content.ComponentName)");
    }
    public boolean removeCrossProfileWidgetProvider(android.content.ComponentName p0, String p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#removeCrossProfileWidgetProvider(android.content.ComponentName,java.lang.String)");
    }
    public boolean removeKeyPair(android.content.ComponentName p0, String p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#removeKeyPair(android.content.ComponentName,java.lang.String)");
    }
    public boolean removeOverrideApn(android.content.ComponentName p0, int p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#removeOverrideApn(android.content.ComponentName,int)");
    }
    public boolean removeUser(android.content.ComponentName p0, android.os.UserHandle p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#removeUser(android.content.ComponentName,android.os.UserHandle)");
    }
    public boolean requestBugreport(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#requestBugreport(android.content.ComponentName)");
    }
    @Deprecated public boolean resetPassword(String p0, int p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#resetPassword(java.lang.String,int)");
    }
    public boolean resetPasswordWithToken(android.content.ComponentName p0, String p1, byte[] p2, int p3) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#resetPasswordWithToken(android.content.ComponentName,java.lang.String,byte[],int)");
    }
    public java.util.List<android.app.admin.NetworkEvent> retrieveNetworkLogs(android.content.ComponentName p0, long p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#retrieveNetworkLogs(android.content.ComponentName,long)");
    }
    public java.util.List<android.app.admin.SecurityLog.SecurityEvent> retrievePreRebootSecurityLogs(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#retrievePreRebootSecurityLogs(android.content.ComponentName)");
    }
    public java.util.List<android.app.admin.SecurityLog.SecurityEvent> retrieveSecurityLogs(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#retrieveSecurityLogs(android.content.ComponentName)");
    }
    public boolean revokeKeyPairFromApp(android.content.ComponentName p0, String p1, String p2) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#revokeKeyPairFromApp(android.content.ComponentName,java.lang.String,java.lang.String)");
    }
    public boolean revokeKeyPairFromWifiAuth(String p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#revokeKeyPairFromWifiAuth(java.lang.String)");
    }
    public void setAccountManagementDisabled(android.content.ComponentName p0, String p1, boolean p2) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setAccountManagementDisabled(android.content.ComponentName,java.lang.String,boolean)");
    }
    public void setAffiliationIds(android.content.ComponentName p0, java.util.Set<java.lang.String> p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setAffiliationIds(android.content.ComponentName,java.util.Set)");
    }
    public void setAlwaysOnVpnPackage(android.content.ComponentName p0, String p1, boolean p2) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setAlwaysOnVpnPackage(android.content.ComponentName,java.lang.String,boolean)");
    }
    public void setAlwaysOnVpnPackage(android.content.ComponentName p0, String p1, boolean p2, java.util.Set<java.lang.String> p3) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setAlwaysOnVpnPackage(android.content.ComponentName,java.lang.String,boolean,java.util.Set)");
    }
    public void setAppFunctionsPolicy(int p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setAppFunctionsPolicy(int)");
    }
    public boolean setApplicationHidden(android.content.ComponentName p0, String p1, boolean p2) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setApplicationHidden(android.content.ComponentName,java.lang.String,boolean)");
    }
    public void setApplicationRestrictions(android.content.ComponentName p0, String p1, android.os.Bundle p2) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setApplicationRestrictions(android.content.ComponentName,java.lang.String,android.os.Bundle)");
    }
    @Deprecated public void setApplicationRestrictionsManagingPackage(android.content.ComponentName p0, String p1) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setApplicationRestrictionsManagingPackage(android.content.ComponentName,java.lang.String)");
    }
    public void setAutoTimeEnabled(android.content.ComponentName p0, boolean p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setAutoTimeEnabled(android.content.ComponentName,boolean)");
    }
    public void setAutoTimePolicy(int p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setAutoTimePolicy(int)");
    }
    @Deprecated public void setAutoTimeRequired(android.content.ComponentName p0, boolean p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setAutoTimeRequired(android.content.ComponentName,boolean)");
    }
    public void setAutoTimeZoneEnabled(android.content.ComponentName p0, boolean p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setAutoTimeZoneEnabled(android.content.ComponentName,boolean)");
    }
    public void setAutoTimeZonePolicy(int p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setAutoTimeZonePolicy(int)");
    }
    public void setBackupServiceEnabled(android.content.ComponentName p0, boolean p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setBackupServiceEnabled(android.content.ComponentName,boolean)");
    }
    public void setBluetoothContactSharingDisabled(android.content.ComponentName p0, boolean p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setBluetoothContactSharingDisabled(android.content.ComponentName,boolean)");
    }
    public void setCameraDisabled(android.content.ComponentName p0, boolean p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setCameraDisabled(android.content.ComponentName,boolean)");
    }
    @Deprecated public void setCertInstallerPackage(android.content.ComponentName p0, String p1) throws java.lang.SecurityException {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setCertInstallerPackage(android.content.ComponentName,java.lang.String)");
    }
    public void setCommonCriteriaModeEnabled(android.content.ComponentName p0, boolean p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setCommonCriteriaModeEnabled(android.content.ComponentName,boolean)");
    }
    public void setConfiguredNetworksLockdownState(android.content.ComponentName p0, boolean p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setConfiguredNetworksLockdownState(android.content.ComponentName,boolean)");
    }
    public void setContentProtectionPolicy(android.content.ComponentName p0, int p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setContentProtectionPolicy(android.content.ComponentName,int)");
    }
    public void setCredentialManagerPolicy(android.app.admin.PackagePolicy p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setCredentialManagerPolicy(android.app.admin.PackagePolicy)");
    }
    @Deprecated public void setCrossProfileCalendarPackages(android.content.ComponentName p0, java.util.Set<java.lang.String> p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setCrossProfileCalendarPackages(android.content.ComponentName,java.util.Set)");
    }
    @Deprecated public void setCrossProfileCallerIdDisabled(android.content.ComponentName p0, boolean p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setCrossProfileCallerIdDisabled(android.content.ComponentName,boolean)");
    }
    @Deprecated public void setCrossProfileContactsSearchDisabled(android.content.ComponentName p0, boolean p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setCrossProfileContactsSearchDisabled(android.content.ComponentName,boolean)");
    }
    public void setCrossProfilePackages(android.content.ComponentName p0, java.util.Set<java.lang.String> p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setCrossProfilePackages(android.content.ComponentName,java.util.Set)");
    }
    public void setDefaultDialerApplication(String p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setDefaultDialerApplication(java.lang.String)");
    }
    public void setDefaultSmsApplication(android.content.ComponentName p0, String p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setDefaultSmsApplication(android.content.ComponentName,java.lang.String)");
    }
    public void setDelegatedScopes(android.content.ComponentName p0, String p1, java.util.List<java.lang.String> p2) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setDelegatedScopes(android.content.ComponentName,java.lang.String,java.util.List)");
    }
    public void setDeviceOwnerLockScreenInfo(android.content.ComponentName p0, CharSequence p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setDeviceOwnerLockScreenInfo(android.content.ComponentName,java.lang.CharSequence)");
    }
    public void setEndUserSessionMessage(android.content.ComponentName p0, CharSequence p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setEndUserSessionMessage(android.content.ComponentName,java.lang.CharSequence)");
    }
    public void setFactoryResetProtectionPolicy(android.content.ComponentName p0, android.app.admin.FactoryResetProtectionPolicy p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setFactoryResetProtectionPolicy(android.content.ComponentName,android.app.admin.FactoryResetProtectionPolicy)");
    }
    public int setGlobalPrivateDnsModeOpportunistic(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setGlobalPrivateDnsModeOpportunistic(android.content.ComponentName)");
    }
    public int setGlobalPrivateDnsModeSpecifiedHost(android.content.ComponentName p0, String p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setGlobalPrivateDnsModeSpecifiedHost(android.content.ComponentName,java.lang.String)");
    }
    public void setGlobalSetting(android.content.ComponentName p0, String p1, String p2) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setGlobalSetting(android.content.ComponentName,java.lang.String,java.lang.String)");
    }
    public void setKeepUninstalledPackages(android.content.ComponentName p0, java.util.List<java.lang.String> p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setKeepUninstalledPackages(android.content.ComponentName,java.util.List)");
    }
    public boolean setKeyPairCertificate(android.content.ComponentName p0, String p1, java.util.List<java.security.cert.Certificate> p2, boolean p3) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setKeyPairCertificate(android.content.ComponentName,java.lang.String,java.util.List,boolean)");
    }
    public boolean setKeyguardDisabled(android.content.ComponentName p0, boolean p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setKeyguardDisabled(android.content.ComponentName,boolean)");
    }
    public void setKeyguardDisabledFeatures(android.content.ComponentName p0, int p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setKeyguardDisabledFeatures(android.content.ComponentName,int)");
    }
    public void setLocationEnabled(android.content.ComponentName p0, boolean p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setLocationEnabled(android.content.ComponentName,boolean)");
    }
    public void setLockTaskFeatures(android.content.ComponentName p0, int p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setLockTaskFeatures(android.content.ComponentName,int)");
    }
    public void setLockTaskPackages(android.content.ComponentName p0, String[] p1) throws java.lang.SecurityException {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setLockTaskPackages(android.content.ComponentName,java.lang.String[])");
    }
    public void setLogoutEnabled(android.content.ComponentName p0, boolean p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setLogoutEnabled(android.content.ComponentName,boolean)");
    }
    public void setLongSupportMessage(android.content.ComponentName p0, CharSequence p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setLongSupportMessage(android.content.ComponentName,java.lang.CharSequence)");
    }
    public void setManagedProfileCallerIdAccessPolicy(android.app.admin.PackagePolicy p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setManagedProfileCallerIdAccessPolicy(android.app.admin.PackagePolicy)");
    }
    public void setManagedProfileContactsAccessPolicy(android.app.admin.PackagePolicy p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setManagedProfileContactsAccessPolicy(android.app.admin.PackagePolicy)");
    }
    public void setManagedProfileMaximumTimeOff(android.content.ComponentName p0, long p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setManagedProfileMaximumTimeOff(android.content.ComponentName,long)");
    }
    public void setManagedSubscriptionsPolicy(android.app.admin.ManagedSubscriptionsPolicy p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setManagedSubscriptionsPolicy(android.app.admin.ManagedSubscriptionsPolicy)");
    }
    public void setMasterVolumeMuted(android.content.ComponentName p0, boolean p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setMasterVolumeMuted(android.content.ComponentName,boolean)");
    }
    public void setMaximumFailedPasswordsForWipe(android.content.ComponentName p0, int p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setMaximumFailedPasswordsForWipe(android.content.ComponentName,int)");
    }
    public void setMaximumTimeToLock(android.content.ComponentName p0, long p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setMaximumTimeToLock(android.content.ComponentName,long)");
    }
    public java.util.List<java.lang.String> setMeteredDataDisabledPackages(android.content.ComponentName p0, java.util.List<java.lang.String> p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setMeteredDataDisabledPackages(android.content.ComponentName,java.util.List)");
    }
    public void setMinimumRequiredWifiSecurityLevel(int p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setMinimumRequiredWifiSecurityLevel(int)");
    }
    public void setMtePolicy(int p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setMtePolicy(int)");
    }
    public void setNearbyAppStreamingPolicy(int p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setNearbyAppStreamingPolicy(int)");
    }
    public void setNearbyNotificationStreamingPolicy(int p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setNearbyNotificationStreamingPolicy(int)");
    }
    public void setNetworkLoggingEnabled(android.content.ComponentName p0, boolean p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setNetworkLoggingEnabled(android.content.ComponentName,boolean)");
    }
    @Deprecated public void setOrganizationColor(android.content.ComponentName p0, int p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setOrganizationColor(android.content.ComponentName,int)");
    }
    public void setOrganizationId(String p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setOrganizationId(java.lang.String)");
    }
    public void setOrganizationName(android.content.ComponentName p0, CharSequence p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setOrganizationName(android.content.ComponentName,java.lang.CharSequence)");
    }
    public void setOverrideApnsEnabled(android.content.ComponentName p0, boolean p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setOverrideApnsEnabled(android.content.ComponentName,boolean)");
    }
    public String[] setPackagesSuspended(android.content.ComponentName p0, String[] p1, boolean p2) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setPackagesSuspended(android.content.ComponentName,java.lang.String[],boolean)");
    }
    public void setPasswordExpirationTimeout(android.content.ComponentName p0, long p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setPasswordExpirationTimeout(android.content.ComponentName,long)");
    }
    public void setPasswordHistoryLength(android.content.ComponentName p0, int p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setPasswordHistoryLength(android.content.ComponentName,int)");
    }
    @Deprecated public void setPasswordMinimumLength(android.content.ComponentName p0, int p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setPasswordMinimumLength(android.content.ComponentName,int)");
    }
    @Deprecated public void setPasswordMinimumLetters(android.content.ComponentName p0, int p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setPasswordMinimumLetters(android.content.ComponentName,int)");
    }
    @Deprecated public void setPasswordMinimumLowerCase(android.content.ComponentName p0, int p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setPasswordMinimumLowerCase(android.content.ComponentName,int)");
    }
    @Deprecated public void setPasswordMinimumNonLetter(android.content.ComponentName p0, int p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setPasswordMinimumNonLetter(android.content.ComponentName,int)");
    }
    @Deprecated public void setPasswordMinimumNumeric(android.content.ComponentName p0, int p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setPasswordMinimumNumeric(android.content.ComponentName,int)");
    }
    @Deprecated public void setPasswordMinimumSymbols(android.content.ComponentName p0, int p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setPasswordMinimumSymbols(android.content.ComponentName,int)");
    }
    @Deprecated public void setPasswordMinimumUpperCase(android.content.ComponentName p0, int p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setPasswordMinimumUpperCase(android.content.ComponentName,int)");
    }
    @Deprecated public void setPasswordQuality(android.content.ComponentName p0, int p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setPasswordQuality(android.content.ComponentName,int)");
    }
    public boolean setPermissionGrantState(android.content.ComponentName p0, String p1, String p2, int p3) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setPermissionGrantState(android.content.ComponentName,java.lang.String,java.lang.String,int)");
    }
    public void setPermissionPolicy(android.content.ComponentName p0, int p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setPermissionPolicy(android.content.ComponentName,int)");
    }
    public boolean setPermittedAccessibilityServices(android.content.ComponentName p0, java.util.List<java.lang.String> p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setPermittedAccessibilityServices(android.content.ComponentName,java.util.List)");
    }
    public boolean setPermittedCrossProfileNotificationListeners(android.content.ComponentName p0, java.util.List<java.lang.String> p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setPermittedCrossProfileNotificationListeners(android.content.ComponentName,java.util.List)");
    }
    public boolean setPermittedInputMethods(android.content.ComponentName p0, java.util.List<java.lang.String> p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setPermittedInputMethods(android.content.ComponentName,java.util.List)");
    }
    public void setPersonalAppsSuspended(android.content.ComponentName p0, boolean p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setPersonalAppsSuspended(android.content.ComponentName,boolean)");
    }
    public void setPreferentialNetworkServiceConfigs(java.util.List<android.app.admin.PreferentialNetworkServiceConfig> p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setPreferentialNetworkServiceConfigs(java.util.List)");
    }
    public void setPreferentialNetworkServiceEnabled(boolean p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setPreferentialNetworkServiceEnabled(boolean)");
    }
    public void setProfileEnabled(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setProfileEnabled(android.content.ComponentName)");
    }
    public void setProfileName(android.content.ComponentName p0, String p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setProfileName(android.content.ComponentName,java.lang.String)");
    }
    public void setRecommendedGlobalProxy(android.content.ComponentName p0, android.net.ProxyInfo p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setRecommendedGlobalProxy(android.content.ComponentName,android.net.ProxyInfo)");
    }
    public void setRequiredPasswordComplexity(int p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setRequiredPasswordComplexity(int)");
    }
    public void setRequiredStrongAuthTimeout(android.content.ComponentName p0, long p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setRequiredStrongAuthTimeout(android.content.ComponentName,long)");
    }
    public boolean setResetPasswordToken(android.content.ComponentName p0, byte[] p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setResetPasswordToken(android.content.ComponentName,byte[])");
    }
    public void setRestrictionsProvider(android.content.ComponentName p0, android.content.ComponentName p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setRestrictionsProvider(android.content.ComponentName,android.content.ComponentName)");
    }
    public void setScreenCaptureDisabled(android.content.ComponentName p0, boolean p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setScreenCaptureDisabled(android.content.ComponentName,boolean)");
    }
    public void setSecureSetting(android.content.ComponentName p0, String p1, String p2) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setSecureSetting(android.content.ComponentName,java.lang.String,java.lang.String)");
    }
    public void setSecurityLoggingEnabled(android.content.ComponentName p0, boolean p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setSecurityLoggingEnabled(android.content.ComponentName,boolean)");
    }
    public void setShortSupportMessage(android.content.ComponentName p0, CharSequence p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setShortSupportMessage(android.content.ComponentName,java.lang.CharSequence)");
    }
    public void setStartUserSessionMessage(android.content.ComponentName p0, CharSequence p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setStartUserSessionMessage(android.content.ComponentName,java.lang.CharSequence)");
    }
    public boolean setStatusBarDisabled(android.content.ComponentName p0, boolean p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setStatusBarDisabled(android.content.ComponentName,boolean)");
    }
    @Deprecated public int setStorageEncryption(android.content.ComponentName p0, boolean p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setStorageEncryption(android.content.ComponentName,boolean)");
    }
    public void setSystemSetting(android.content.ComponentName p0, String p1, String p2) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setSystemSetting(android.content.ComponentName,java.lang.String,java.lang.String)");
    }
    public void setSystemUpdatePolicy(android.content.ComponentName p0, android.app.admin.SystemUpdatePolicy p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setSystemUpdatePolicy(android.content.ComponentName,android.app.admin.SystemUpdatePolicy)");
    }
    public boolean setTime(android.content.ComponentName p0, long p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setTime(android.content.ComponentName,long)");
    }
    public boolean setTimeZone(android.content.ComponentName p0, String p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setTimeZone(android.content.ComponentName,java.lang.String)");
    }
    public void setTrustAgentConfiguration(android.content.ComponentName p0, android.content.ComponentName p1, android.os.PersistableBundle p2) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setTrustAgentConfiguration(android.content.ComponentName,android.content.ComponentName,android.os.PersistableBundle)");
    }
    public void setUninstallBlocked(android.content.ComponentName p0, String p1, boolean p2) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setUninstallBlocked(android.content.ComponentName,java.lang.String,boolean)");
    }
    public void setUsbDataSignalingEnabled(boolean p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setUsbDataSignalingEnabled(boolean)");
    }
    public void setUserControlDisabledPackages(android.content.ComponentName p0, java.util.List<java.lang.String> p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setUserControlDisabledPackages(android.content.ComponentName,java.util.List)");
    }
    public void setUserIcon(android.content.ComponentName p0, android.graphics.Bitmap p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setUserIcon(android.content.ComponentName,android.graphics.Bitmap)");
    }
    public void setWifiSsidPolicy(android.app.admin.WifiSsidPolicy p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#setWifiSsidPolicy(android.app.admin.WifiSsidPolicy)");
    }
    public int startUserInBackground(android.content.ComponentName p0, android.os.UserHandle p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#startUserInBackground(android.content.ComponentName,android.os.UserHandle)");
    }
    public int stopUser(android.content.ComponentName p0, android.os.UserHandle p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#stopUser(android.content.ComponentName,android.os.UserHandle)");
    }
    public boolean switchUser(android.content.ComponentName p0, android.os.UserHandle p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#switchUser(android.content.ComponentName,android.os.UserHandle)");
    }
    public void transferOwnership(android.content.ComponentName p0, android.content.ComponentName p1, android.os.PersistableBundle p2) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#transferOwnership(android.content.ComponentName,android.content.ComponentName,android.os.PersistableBundle)");
    }
    public void uninstallAllUserCaCerts(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#uninstallAllUserCaCerts(android.content.ComponentName)");
    }
    public void uninstallCaCert(android.content.ComponentName p0, byte[] p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#uninstallCaCert(android.content.ComponentName,byte[])");
    }
    public boolean updateOverrideApn(android.content.ComponentName p0, int p1, android.telephony.data.ApnSetting p2) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#updateOverrideApn(android.content.ComponentName,int,android.telephony.data.ApnSetting)");
    }
    public void wipeData(int p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#wipeData(int)");
    }
    public void wipeData(int p0, CharSequence p1) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#wipeData(int,java.lang.CharSequence)");
    }
    public void wipeDevice(int p0) {
        throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager#wipeDevice(int)");
    }
    public abstract static class InstallSystemUpdateCallback {
        public static final int UPDATE_ERROR_BATTERY_LOW = 5;
        public static final int UPDATE_ERROR_FILE_NOT_FOUND = 4;
        public static final int UPDATE_ERROR_INCORRECT_OS_VERSION = 2;
        public static final int UPDATE_ERROR_UNKNOWN = 1;
        public static final int UPDATE_ERROR_UPDATE_FILE_INVALID = 3;
        public InstallSystemUpdateCallback() {
        }
        public void onInstallUpdateError(int p0, String p1) {
            throw new droiduin.NotImplemented("android.app.admin.DevicePolicyManager.InstallSystemUpdateCallback#onInstallUpdateError(int,java.lang.String)");
        }
    }
    public static interface OnClearApplicationUserDataListener {
        public void onApplicationUserDataCleared(String p0, boolean p1);
    }
}
