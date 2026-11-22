package android.os;

/**
 * The one user Droiduin has: user 0, the unlocked, running, foreground system user and admin,
 * no profiles, no restrictions. Its name is Android's default for user 0 ("Owner"), not the
 * host login. Creating, switching or managing users throws {@link droiduin.NotImplemented}.
 */
public class UserManager {
    public static final String ALLOW_PARENT_PROFILE_APP_LINKING = "allow_parent_profile_app_linking";
    @Deprecated public static final String DISALLOW_ADD_MANAGED_PROFILE = "no_add_managed_profile";
    public static final String DISALLOW_ADD_PRIVATE_PROFILE = "no_add_private_profile";
    public static final String DISALLOW_ADD_USER = "no_add_user";
    public static final String DISALLOW_ADD_WIFI_CONFIG = "no_add_wifi_config";
    public static final String DISALLOW_ADJUST_VOLUME = "no_adjust_volume";
    public static final String DISALLOW_AIRPLANE_MODE = "no_airplane_mode";
    public static final String DISALLOW_AMBIENT_DISPLAY = "no_ambient_display";
    public static final String DISALLOW_APPS_CONTROL = "no_control_apps";
    public static final String DISALLOW_ASSIST_CONTENT = "no_assist_content";
    public static final String DISALLOW_AUTOFILL = "no_autofill";
    public static final String DISALLOW_BLUETOOTH = "no_bluetooth";
    public static final String DISALLOW_BLUETOOTH_SHARING = "no_bluetooth_sharing";
    public static final String DISALLOW_CAMERA_TOGGLE = "disallow_camera_toggle";
    public static final String DISALLOW_CELLULAR_2G = "no_cellular_2g";
    public static final String DISALLOW_CHANGE_NEAR_FIELD_COMMUNICATION_RADIO = "no_change_near_field_communication_radio";
    public static final String DISALLOW_CHANGE_WIFI_STATE = "no_change_wifi_state";
    public static final String DISALLOW_CONFIG_BLUETOOTH = "no_config_bluetooth";
    public static final String DISALLOW_CONFIG_BRIGHTNESS = "no_config_brightness";
    public static final String DISALLOW_CONFIG_CELL_BROADCASTS = "no_config_cell_broadcasts";
    public static final String DISALLOW_CONFIG_CREDENTIALS = "no_config_credentials";
    public static final String DISALLOW_CONFIG_DATE_TIME = "no_config_date_time";
    public static final String DISALLOW_CONFIG_DEFAULT_APPS = "disallow_config_default_apps";
    public static final String DISALLOW_CONFIG_LOCALE = "no_config_locale";
    public static final String DISALLOW_CONFIG_LOCATION = "no_config_location";
    public static final String DISALLOW_CONFIG_MOBILE_NETWORKS = "no_config_mobile_networks";
    public static final String DISALLOW_CONFIG_PRIVATE_DNS = "disallow_config_private_dns";
    public static final String DISALLOW_CONFIG_SCREEN_TIMEOUT = "no_config_screen_timeout";
    public static final String DISALLOW_CONFIG_TETHERING = "no_config_tethering";
    public static final String DISALLOW_CONFIG_VPN = "no_config_vpn";
    public static final String DISALLOW_CONFIG_WIFI = "no_config_wifi";
    public static final String DISALLOW_CONTENT_CAPTURE = "no_content_capture";
    public static final String DISALLOW_CONTENT_SUGGESTIONS = "no_content_suggestions";
    public static final String DISALLOW_CREATE_WINDOWS = "no_create_windows";
    public static final String DISALLOW_CROSS_PROFILE_COPY_PASTE = "no_cross_profile_copy_paste";
    public static final String DISALLOW_DATA_ROAMING = "no_data_roaming";
    public static final String DISALLOW_DEBUGGING_FEATURES = "no_debugging_features";
    public static final String DISALLOW_FACTORY_RESET = "no_factory_reset";
    public static final String DISALLOW_FUN = "no_fun";
    public static final String DISALLOW_GRANT_ADMIN = "no_grant_admin";
    public static final String DISALLOW_INSTALL_APPS = "no_install_apps";
    public static final String DISALLOW_INSTALL_UNKNOWN_SOURCES = "no_install_unknown_sources";
    public static final String DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY = "no_install_unknown_sources_globally";
    public static final String DISALLOW_MICROPHONE_TOGGLE = "disallow_microphone_toggle";
    public static final String DISALLOW_MODIFY_ACCOUNTS = "no_modify_accounts";
    public static final String DISALLOW_MOUNT_PHYSICAL_MEDIA = "no_physical_media";
    public static final String DISALLOW_NEAR_FIELD_COMMUNICATION_RADIO = "no_near_field_communication_radio";
    public static final String DISALLOW_NETWORK_RESET = "no_network_reset";
    public static final String DISALLOW_OUTGOING_BEAM = "no_outgoing_beam";
    public static final String DISALLOW_OUTGOING_CALLS = "no_outgoing_calls";
    public static final String DISALLOW_PRINTING = "no_printing";
    @Deprecated public static final String DISALLOW_REMOVE_MANAGED_PROFILE = "no_remove_managed_profile";
    public static final String DISALLOW_REMOVE_USER = "no_remove_user";
    public static final String DISALLOW_SAFE_BOOT = "no_safe_boot";
    public static final String DISALLOW_SET_USER_ICON = "no_set_user_icon";
    public static final String DISALLOW_SET_WALLPAPER = "no_set_wallpaper";
    public static final String DISALLOW_SHARE_INTO_MANAGED_PROFILE = "no_sharing_into_profile";
    public static final String DISALLOW_SHARE_LOCATION = "no_share_location";
    public static final String DISALLOW_SHARING_ADMIN_CONFIGURED_WIFI = "no_sharing_admin_configured_wifi";
    public static final String DISALLOW_SIM_GLOBALLY = "no_sim_globally";
    public static final String DISALLOW_SMS = "no_sms";
    public static final String DISALLOW_SYSTEM_ERROR_DIALOGS = "no_system_error_dialogs";
    public static final String DISALLOW_THREAD_NETWORK = "no_thread_network";
    public static final String DISALLOW_ULTRA_WIDEBAND_RADIO = "no_ultra_wideband_radio";
    public static final String DISALLOW_UNIFIED_PASSWORD = "no_unified_password";
    public static final String DISALLOW_UNINSTALL_APPS = "no_uninstall_apps";
    public static final String DISALLOW_UNMUTE_MICROPHONE = "no_unmute_microphone";
    public static final String DISALLOW_USB_FILE_TRANSFER = "no_usb_file_transfer";
    public static final String DISALLOW_USER_SWITCH = "no_user_switch";
    public static final String DISALLOW_WIFI_DIRECT = "no_wifi_direct";
    public static final String DISALLOW_WIFI_TETHERING = "no_wifi_tethering";
    public static final String ENSURE_VERIFY_APPS = "ensure_verify_apps";
    public static final String KEY_RESTRICTIONS_PENDING = "restrictions_pending";
    public static final int QUIET_MODE_DISABLE_ONLY_IF_CREDENTIAL_NOT_REQUIRED = 1;
    public static final int USER_CREATION_FAILED_NOT_PERMITTED = 1;
    public static final int USER_CREATION_FAILED_NO_MORE_USERS = 2;
    public static final int USER_OPERATION_ERROR_CURRENT_USER = 4;
    public static final int USER_OPERATION_ERROR_LOW_STORAGE = 5;
    public static final int USER_OPERATION_ERROR_MANAGED_PROFILE = 2;
    public static final int USER_OPERATION_ERROR_MAX_RUNNING_USERS = 3;
    public static final int USER_OPERATION_ERROR_MAX_USERS = 6;
    public static final int USER_OPERATION_ERROR_UNKNOWN = 1;
    public static final int USER_OPERATION_SUCCESS = 0;
    public static final String USER_TYPE_PROFILE_CLONE = "android.os.usertype.profile.CLONE";
    public static final String USER_TYPE_PROFILE_MANAGED = "android.os.usertype.profile.MANAGED";
    public static final String USER_TYPE_PROFILE_PRIVATE = "android.os.usertype.profile.PRIVATE";
    private static final UserManager INSTANCE = new UserManager();

    UserManager() {
    }

    @droiduin.Internal
    public static UserManager get() {
        return INSTANCE;
    }

    private static boolean isMe(UserHandle user) {
        return Process.myUserHandle().equals(user);
    }
    public static android.content.Intent createUserCreationIntent(String p0, String p1, String p2, android.os.PersistableBundle p3) {
        throw new droiduin.NotImplemented("android.os.UserManager#createUserCreationIntent(java.lang.String,java.lang.String,java.lang.String,android.os.PersistableBundle)");
    }
    public android.os.Bundle getApplicationRestrictions(String p0) {
        return new android.os.Bundle();
    }
    public long getSerialNumberForUser(android.os.UserHandle p0) {
        return isMe(p0) ? 0 : -1;
    }
    public int getUserCount() {
        return 1;
    }
    public long getUserCreationTime(android.os.UserHandle p0) {
        throw new droiduin.NotImplemented("android.os.UserManager#getUserCreationTime(android.os.UserHandle)");
    }
    public android.os.UserHandle getUserForSerialNumber(long p0) {
        return p0 == 0 ? Process.myUserHandle() : null;
    }
    public String getUserName() {
        return "Owner";
    }
    public java.util.List<android.os.UserHandle> getUserProfiles() {
        return java.util.List.of(Process.myUserHandle());
    }
    public android.os.Bundle getUserRestrictions() {
        return new android.os.Bundle();
    }
    public android.os.Bundle getUserRestrictions(android.os.UserHandle p0) {
        return new android.os.Bundle();
    }
    public boolean hasUserRestriction(String p0) {
        return false;
    }
    public boolean isAdminUser() {
        return true;
    }
    public boolean isCommunalProfile() {
        return false;
    }
    public boolean isDemoUser() {
        return false;
    }
    public boolean isForegroundUserAdmin() {
        return true;
    }
    public static boolean isHeadlessSystemUserMode() {
        return false;
    }
    public boolean isManagedProfile() {
        return false;
    }
    public boolean isProfile() {
        return false;
    }
    public boolean isQuietModeEnabled(android.os.UserHandle p0) {
        return false;
    }
    public boolean isSystemUser() {
        return true;
    }
    public boolean isUserAGoat() {
        return false;
    }
    public boolean isUserForeground() {
        return true;
    }
    public boolean isUserRunning(android.os.UserHandle p0) {
        return isMe(p0);
    }
    public boolean isUserRunningOrStopping(android.os.UserHandle p0) {
        return isMe(p0);
    }
    public boolean isUserUnlocked() {
        return true;
    }
    public boolean isUserUnlocked(android.os.UserHandle p0) {
        return isMe(p0);
    }
    public boolean requestQuietModeEnabled(boolean p0, android.os.UserHandle p1) {
        throw new droiduin.NotImplemented("android.os.UserManager#requestQuietModeEnabled(boolean,android.os.UserHandle)");
    }
    public boolean requestQuietModeEnabled(boolean p0, android.os.UserHandle p1, int p2) {
        throw new droiduin.NotImplemented("android.os.UserManager#requestQuietModeEnabled(boolean,android.os.UserHandle,int)");
    }
    @Deprecated public boolean setRestrictionsChallenge(String p0) {
        throw new droiduin.NotImplemented("android.os.UserManager#setRestrictionsChallenge(java.lang.String)");
    }
    @Deprecated public void setUserRestriction(String p0, boolean p1) {
        throw new droiduin.NotImplemented("android.os.UserManager#setUserRestriction(java.lang.String,boolean)");
    }
    @Deprecated public void setUserRestrictions(android.os.Bundle p0) {
        throw new droiduin.NotImplemented("android.os.UserManager#setUserRestrictions(android.os.Bundle)");
    }
    @Deprecated public void setUserRestrictions(android.os.Bundle p0, android.os.UserHandle p1) {
        throw new droiduin.NotImplemented("android.os.UserManager#setUserRestrictions(android.os.Bundle,android.os.UserHandle)");
    }
    public static boolean supportsMultipleUsers() {
        return false;
    }
    public static class UserOperationException extends java.lang.RuntimeException {
        UserOperationException() {
        }
        public int getUserOperationResult() {
            throw new droiduin.NotImplemented("android.os.UserManager.UserOperationException#getUserOperationResult()");
        }
    }
}
