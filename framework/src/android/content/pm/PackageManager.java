package android.content.pm;

/**
 * The package manager API. The {@code *Flags} overloads (API 33) pass their value to the
 * {@code int} overloads, which the app's package manager implements.
 */
public abstract class PackageManager {
    public static final int CERT_INPUT_RAW_X509 = 0;
    public static final int CERT_INPUT_SHA256 = 1;
    public static final int COMPONENT_ENABLED_STATE_DEFAULT = 0;
    public static final int COMPONENT_ENABLED_STATE_DISABLED = 2;
    public static final int COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED = 4;
    public static final int COMPONENT_ENABLED_STATE_DISABLED_USER = 3;
    public static final int COMPONENT_ENABLED_STATE_ENABLED = 1;
    public static final int DELETE_ARCHIVE = 16;
    public static final int DONT_KILL_APP = 1;
    public static final String EXTRA_VERIFICATION_ID = "android.content.pm.extra.VERIFICATION_ID";
    public static final String EXTRA_VERIFICATION_RESULT = "android.content.pm.extra.VERIFICATION_RESULT";
    public static final String FEATURE_ACTIVITIES_ON_SECONDARY_DISPLAYS = "android.software.activities_on_secondary_displays";
    public static final String FEATURE_APP_WIDGETS = "android.software.app_widgets";
    public static final String FEATURE_AUDIO_LOW_LATENCY = "android.hardware.audio.low_latency";
    public static final String FEATURE_AUDIO_OUTPUT = "android.hardware.audio.output";
    public static final String FEATURE_AUDIO_PRO = "android.hardware.audio.pro";
    public static final String FEATURE_AUDIO_SPATIAL_HEADTRACKING_LOW_LATENCY = "android.hardware.audio.spatial.headtracking.low_latency";
    public static final String FEATURE_AUTOFILL = "android.software.autofill";
    public static final String FEATURE_AUTOMOTIVE = "android.hardware.type.automotive";
    public static final String FEATURE_BACKUP = "android.software.backup";
    public static final String FEATURE_BLUETOOTH = "android.hardware.bluetooth";
    public static final String FEATURE_BLUETOOTH_LE = "android.hardware.bluetooth_le";
    public static final String FEATURE_BLUETOOTH_LE_CHANNEL_SOUNDING = "android.hardware.bluetooth_le.channel_sounding";
    public static final String FEATURE_CAMERA = "android.hardware.camera";
    public static final String FEATURE_CAMERA_ANY = "android.hardware.camera.any";
    public static final String FEATURE_CAMERA_AR = "android.hardware.camera.ar";
    public static final String FEATURE_CAMERA_AUTOFOCUS = "android.hardware.camera.autofocus";
    public static final String FEATURE_CAMERA_CAPABILITY_MANUAL_POST_PROCESSING = "android.hardware.camera.capability.manual_post_processing";
    public static final String FEATURE_CAMERA_CAPABILITY_MANUAL_SENSOR = "android.hardware.camera.capability.manual_sensor";
    public static final String FEATURE_CAMERA_CAPABILITY_RAW = "android.hardware.camera.capability.raw";
    public static final String FEATURE_CAMERA_CONCURRENT = "android.hardware.camera.concurrent";
    public static final String FEATURE_CAMERA_EXTERNAL = "android.hardware.camera.external";
    public static final String FEATURE_CAMERA_FLASH = "android.hardware.camera.flash";
    public static final String FEATURE_CAMERA_FRONT = "android.hardware.camera.front";
    public static final String FEATURE_CAMERA_LEVEL_FULL = "android.hardware.camera.level.full";
    public static final String FEATURE_CANT_SAVE_STATE = "android.software.cant_save_state";
    public static final String FEATURE_COMPANION_DEVICE_SETUP = "android.software.companion_device_setup";
    @Deprecated public static final String FEATURE_CONNECTION_SERVICE = "android.software.connectionservice";
    public static final String FEATURE_CONSUMER_IR = "android.hardware.consumerir";
    public static final String FEATURE_CONTROLS = "android.software.controls";
    public static final String FEATURE_CREDENTIALS = "android.software.credentials";
    public static final String FEATURE_DEVICE_ADMIN = "android.software.device_admin";
    public static final String FEATURE_DEVICE_LOCK = "android.software.device_lock";
    public static final String FEATURE_EMBEDDED = "android.hardware.type.embedded";
    public static final String FEATURE_ETHERNET = "android.hardware.ethernet";
    public static final String FEATURE_EXPANDED_PICTURE_IN_PICTURE = "android.software.expanded_picture_in_picture";
    public static final String FEATURE_FACE = "android.hardware.biometrics.face";
    public static final String FEATURE_FAKETOUCH = "android.hardware.faketouch";
    public static final String FEATURE_FAKETOUCH_MULTITOUCH_DISTINCT = "android.hardware.faketouch.multitouch.distinct";
    public static final String FEATURE_FAKETOUCH_MULTITOUCH_JAZZHAND = "android.hardware.faketouch.multitouch.jazzhand";
    public static final String FEATURE_FINGERPRINT = "android.hardware.fingerprint";
    public static final String FEATURE_FREEFORM_WINDOW_MANAGEMENT = "android.software.freeform_window_management";
    public static final String FEATURE_GAMEPAD = "android.hardware.gamepad";
    public static final String FEATURE_HARDWARE_KEYSTORE = "android.hardware.hardware_keystore";
    public static final String FEATURE_HIFI_SENSORS = "android.hardware.sensor.hifi_sensors";
    public static final String FEATURE_HOME_SCREEN = "android.software.home_screen";
    public static final String FEATURE_IDENTITY_CREDENTIAL_HARDWARE = "android.hardware.identity_credential";
    public static final String FEATURE_IDENTITY_CREDENTIAL_HARDWARE_DIRECT_ACCESS = "android.hardware.identity_credential_direct_access";
    public static final String FEATURE_INPUT_METHODS = "android.software.input_methods";
    public static final String FEATURE_IPSEC_TUNNELS = "android.software.ipsec_tunnels";
    public static final String FEATURE_IPSEC_TUNNEL_MIGRATION = "android.software.ipsec_tunnel_migration";
    public static final String FEATURE_IRIS = "android.hardware.biometrics.iris";
    public static final String FEATURE_KEYSTORE_APP_ATTEST_KEY = "android.hardware.keystore.app_attest_key";
    public static final String FEATURE_KEYSTORE_LIMITED_USE_KEY = "android.hardware.keystore.limited_use_key";
    public static final String FEATURE_KEYSTORE_SINGLE_USE_KEY = "android.hardware.keystore.single_use_key";
    public static final String FEATURE_LEANBACK = "android.software.leanback";
    public static final String FEATURE_LEANBACK_ONLY = "android.software.leanback_only";
    public static final String FEATURE_LIVE_TV = "android.software.live_tv";
    public static final String FEATURE_LIVE_WALLPAPER = "android.software.live_wallpaper";
    public static final String FEATURE_LOCATION = "android.hardware.location";
    public static final String FEATURE_LOCATION_GPS = "android.hardware.location.gps";
    public static final String FEATURE_LOCATION_NETWORK = "android.hardware.location.network";
    public static final String FEATURE_MANAGED_USERS = "android.software.managed_users";
    public static final String FEATURE_MICROPHONE = "android.hardware.microphone";
    public static final String FEATURE_MIDI = "android.software.midi";
    public static final String FEATURE_NFC = "android.hardware.nfc";
    public static final String FEATURE_NFC_BEAM = "android.sofware.nfc.beam";
    public static final String FEATURE_NFC_CHARGING = "android.hardware.nfc.charging";
    public static final String FEATURE_NFC_HOST_CARD_EMULATION = "android.hardware.nfc.hce";
    public static final String FEATURE_NFC_HOST_CARD_EMULATION_NFCF = "android.hardware.nfc.hcef";
    public static final String FEATURE_NFC_OFF_HOST_CARD_EMULATION_ESE = "android.hardware.nfc.ese";
    public static final String FEATURE_NFC_OFF_HOST_CARD_EMULATION_UICC = "android.hardware.nfc.uicc";
    public static final String FEATURE_OPENGLES_DEQP_LEVEL = "android.software.opengles.deqp.level";
    public static final String FEATURE_OPENGLES_EXTENSION_PACK = "android.hardware.opengles.aep";
    public static final String FEATURE_PC = "android.hardware.type.pc";
    public static final String FEATURE_PICTURE_IN_PICTURE = "android.software.picture_in_picture";
    public static final String FEATURE_PRINTING = "android.software.print";
    public static final String FEATURE_RAM_LOW = "android.hardware.ram.low";
    public static final String FEATURE_RAM_NORMAL = "android.hardware.ram.normal";
    public static final String FEATURE_SCREEN_LANDSCAPE = "android.hardware.screen.landscape";
    public static final String FEATURE_SCREEN_PORTRAIT = "android.hardware.screen.portrait";
    public static final String FEATURE_SECURELY_REMOVES_USERS = "android.software.securely_removes_users";
    public static final String FEATURE_SECURE_LOCK_SCREEN = "android.software.secure_lock_screen";
    public static final String FEATURE_SECURITY_MODEL_COMPATIBLE = "android.hardware.security.model.compatible";
    public static final String FEATURE_SENSOR_ACCELEROMETER = "android.hardware.sensor.accelerometer";
    public static final String FEATURE_SENSOR_ACCELEROMETER_LIMITED_AXES = "android.hardware.sensor.accelerometer_limited_axes";
    public static final String FEATURE_SENSOR_ACCELEROMETER_LIMITED_AXES_UNCALIBRATED = "android.hardware.sensor.accelerometer_limited_axes_uncalibrated";
    public static final String FEATURE_SENSOR_AMBIENT_TEMPERATURE = "android.hardware.sensor.ambient_temperature";
    public static final String FEATURE_SENSOR_BAROMETER = "android.hardware.sensor.barometer";
    public static final String FEATURE_SENSOR_COMPASS = "android.hardware.sensor.compass";
    public static final String FEATURE_SENSOR_DYNAMIC_HEAD_TRACKER = "android.hardware.sensor.dynamic.head_tracker";
    public static final String FEATURE_SENSOR_GYROSCOPE = "android.hardware.sensor.gyroscope";
    public static final String FEATURE_SENSOR_GYROSCOPE_LIMITED_AXES = "android.hardware.sensor.gyroscope_limited_axes";
    public static final String FEATURE_SENSOR_GYROSCOPE_LIMITED_AXES_UNCALIBRATED = "android.hardware.sensor.gyroscope_limited_axes_uncalibrated";
    public static final String FEATURE_SENSOR_HEADING = "android.hardware.sensor.heading";
    public static final String FEATURE_SENSOR_HEART_RATE = "android.hardware.sensor.heartrate";
    public static final String FEATURE_SENSOR_HEART_RATE_ECG = "android.hardware.sensor.heartrate.ecg";
    public static final String FEATURE_SENSOR_HINGE_ANGLE = "android.hardware.sensor.hinge_angle";
    public static final String FEATURE_SENSOR_LIGHT = "android.hardware.sensor.light";
    public static final String FEATURE_SENSOR_PROXIMITY = "android.hardware.sensor.proximity";
    public static final String FEATURE_SENSOR_RELATIVE_HUMIDITY = "android.hardware.sensor.relative_humidity";
    public static final String FEATURE_SENSOR_STEP_COUNTER = "android.hardware.sensor.stepcounter";
    public static final String FEATURE_SENSOR_STEP_DETECTOR = "android.hardware.sensor.stepdetector";
    public static final String FEATURE_SE_OMAPI_ESE = "android.hardware.se.omapi.ese";
    public static final String FEATURE_SE_OMAPI_SD = "android.hardware.se.omapi.sd";
    public static final String FEATURE_SE_OMAPI_UICC = "android.hardware.se.omapi.uicc";
    public static final String FEATURE_SIP = "android.software.sip";
    public static final String FEATURE_SIP_VOIP = "android.software.sip.voip";
    public static final String FEATURE_STRONGBOX_KEYSTORE = "android.hardware.strongbox_keystore";
    public static final String FEATURE_TELECOM = "android.software.telecom";
    public static final String FEATURE_TELEPHONY = "android.hardware.telephony";
    public static final String FEATURE_TELEPHONY_CALLING = "android.hardware.telephony.calling";
    public static final String FEATURE_TELEPHONY_CDMA = "android.hardware.telephony.cdma";
    public static final String FEATURE_TELEPHONY_DATA = "android.hardware.telephony.data";
    public static final String FEATURE_TELEPHONY_EUICC = "android.hardware.telephony.euicc";
    public static final String FEATURE_TELEPHONY_EUICC_MEP = "android.hardware.telephony.euicc.mep";
    public static final String FEATURE_TELEPHONY_GSM = "android.hardware.telephony.gsm";
    public static final String FEATURE_TELEPHONY_IMS = "android.hardware.telephony.ims";
    public static final String FEATURE_TELEPHONY_MBMS = "android.hardware.telephony.mbms";
    public static final String FEATURE_TELEPHONY_MESSAGING = "android.hardware.telephony.messaging";
    public static final String FEATURE_TELEPHONY_RADIO_ACCESS = "android.hardware.telephony.radio.access";
    public static final String FEATURE_TELEPHONY_SUBSCRIPTION = "android.hardware.telephony.subscription";
    @Deprecated public static final String FEATURE_TELEVISION = "android.hardware.type.television";
    public static final String FEATURE_THREAD_NETWORK = "android.hardware.thread_network";
    public static final String FEATURE_TOUCHSCREEN = "android.hardware.touchscreen";
    public static final String FEATURE_TOUCHSCREEN_MULTITOUCH = "android.hardware.touchscreen.multitouch";
    public static final String FEATURE_TOUCHSCREEN_MULTITOUCH_DISTINCT = "android.hardware.touchscreen.multitouch.distinct";
    public static final String FEATURE_TOUCHSCREEN_MULTITOUCH_JAZZHAND = "android.hardware.touchscreen.multitouch.jazzhand";
    public static final String FEATURE_USB_ACCESSORY = "android.hardware.usb.accessory";
    public static final String FEATURE_USB_HOST = "android.hardware.usb.host";
    public static final String FEATURE_UWB = "android.hardware.uwb";
    public static final String FEATURE_VERIFIED_BOOT = "android.software.verified_boot";
    public static final String FEATURE_VR_HEADTRACKING = "android.hardware.vr.headtracking";
    @Deprecated public static final String FEATURE_VR_MODE = "android.software.vr.mode";
    public static final String FEATURE_VR_MODE_HIGH_PERFORMANCE = "android.hardware.vr.high_performance";
    public static final String FEATURE_VULKAN_DEQP_LEVEL = "android.software.vulkan.deqp.level";
    public static final String FEATURE_VULKAN_HARDWARE_COMPUTE = "android.hardware.vulkan.compute";
    public static final String FEATURE_VULKAN_HARDWARE_LEVEL = "android.hardware.vulkan.level";
    public static final String FEATURE_VULKAN_HARDWARE_VERSION = "android.hardware.vulkan.version";
    public static final String FEATURE_WALLET_LOCATION_BASED_SUGGESTIONS = "android.software.wallet_location_based_suggestions";
    public static final String FEATURE_WATCH = "android.hardware.type.watch";
    public static final String FEATURE_WEBVIEW = "android.software.webview";
    public static final String FEATURE_WIFI = "android.hardware.wifi";
    public static final String FEATURE_WIFI_AWARE = "android.hardware.wifi.aware";
    public static final String FEATURE_WIFI_DIRECT = "android.hardware.wifi.direct";
    public static final String FEATURE_WIFI_PASSPOINT = "android.hardware.wifi.passpoint";
    public static final String FEATURE_WIFI_RTT = "android.hardware.wifi.rtt";
    public static final String FEATURE_WINDOW_MAGNIFICATION = "android.software.window_magnification";
    public static final String FEATURE_XR_API_OPENXR = "android.software.xr.api.openxr";
    public static final String FEATURE_XR_API_SPATIAL = "android.software.xr.api.spatial";
    public static final String FEATURE_XR_INPUT_CONTROLLER = "android.hardware.xr.input.controller";
    public static final String FEATURE_XR_INPUT_EYE_TRACKING = "android.hardware.xr.input.eye_tracking";
    public static final String FEATURE_XR_INPUT_HAND_TRACKING = "android.hardware.xr.input.hand_tracking";
    public static final int FLAG_PERMISSION_WHITELIST_INSTALLER = 2;
    public static final int FLAG_PERMISSION_WHITELIST_SYSTEM = 1;
    public static final int FLAG_PERMISSION_WHITELIST_UPGRADE = 4;
    public static final int GET_ACTIVITIES = 1;
    @Deprecated public static final int GET_ATTRIBUTIONS = -2147483648;
    public static final long GET_ATTRIBUTIONS_LONG = 2147483648L;
    public static final int GET_CONFIGURATIONS = 16384;
    @Deprecated public static final int GET_DISABLED_COMPONENTS = 512;
    @Deprecated public static final int GET_DISABLED_UNTIL_USED_COMPONENTS = 32768;
    public static final int GET_GIDS = 256;
    public static final int GET_INSTRUMENTATION = 16;
    @Deprecated public static final int GET_INTENT_FILTERS = 32;
    public static final int GET_META_DATA = 128;
    public static final int GET_PERMISSIONS = 4096;
    public static final int GET_PROVIDERS = 8;
    public static final int GET_RECEIVERS = 2;
    public static final int GET_RESOLVED_FILTER = 64;
    public static final int GET_SERVICES = 4;
    public static final int GET_SHARED_LIBRARY_FILES = 1024;
    @Deprecated public static final int GET_SIGNATURES = 64;
    public static final int GET_SIGNING_CERTIFICATES = 134217728;
    @Deprecated public static final int GET_UNINSTALLED_PACKAGES = 8192;
    public static final int GET_URI_PERMISSION_PATTERNS = 2048;
    public static final int INSTALL_REASON_DEVICE_RESTORE = 2;
    public static final int INSTALL_REASON_DEVICE_SETUP = 3;
    public static final int INSTALL_REASON_POLICY = 1;
    public static final int INSTALL_REASON_UNKNOWN = 0;
    public static final int INSTALL_REASON_USER = 4;
    public static final int INSTALL_SCENARIO_BULK = 2;
    public static final int INSTALL_SCENARIO_BULK_SECONDARY = 3;
    public static final int INSTALL_SCENARIO_DEFAULT = 0;
    public static final int INSTALL_SCENARIO_FAST = 1;
    public static final int MATCH_ALL = 131072;
    public static final int MATCH_APEX = 1073741824;
    public static final long MATCH_ARCHIVED_PACKAGES = 4294967296L;
    public static final int MATCH_DEFAULT_ONLY = 65536;
    public static final int MATCH_DIRECT_BOOT_AUTO = 268435456;
    public static final int MATCH_DIRECT_BOOT_AWARE = 524288;
    public static final int MATCH_DIRECT_BOOT_UNAWARE = 262144;
    public static final int MATCH_DISABLED_COMPONENTS = 512;
    public static final int MATCH_DISABLED_UNTIL_USED_COMPONENTS = 32768;
    public static final long MATCH_QUARANTINED_COMPONENTS = 8589934592L;
    public static final int MATCH_SYSTEM_ONLY = 1048576;
    public static final int MATCH_UNINSTALLED_PACKAGES = 8192;
    public static final long MAXIMUM_VERIFICATION_TIMEOUT = 3600000L;
    public static final int PERMISSION_DENIED = -1;
    public static final int PERMISSION_GRANTED = 0;
    public static final String PROPERTY_COMPAT_OVERRIDE_LANDSCAPE_TO_PORTRAIT = "android.camera.PROPERTY_COMPAT_OVERRIDE_LANDSCAPE_TO_PORTRAIT";
    public static final String PROPERTY_MEDIA_CAPABILITIES = "android.media.PROPERTY_MEDIA_CAPABILITIES";
    public static final String PROPERTY_SELF_CERTIFIED_NETWORK_CAPABILITIES = "android.net.PROPERTY_SELF_CERTIFIED_NETWORK_CAPABILITIES";
    public static final String PROPERTY_SPECIAL_USE_FGS_SUBTYPE = "android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE";
    public static final String PROPERTY_USE_RESTRICTED_BACKUP_MODE = "android.app.backup.PROPERTY_USE_RESTRICTED_BACKUP_MODE";
    public static final int SIGNATURE_FIRST_NOT_SIGNED = -1;
    public static final int SIGNATURE_MATCH = 0;
    public static final int SIGNATURE_NEITHER_SIGNED = 1;
    public static final int SIGNATURE_NO_MATCH = -3;
    public static final int SIGNATURE_SECOND_NOT_SIGNED = -2;
    public static final int SIGNATURE_UNKNOWN_PACKAGE = -4;
    public static final int SYNCHRONOUS = 2;
    // Two distinct marker lists, compared by identity, as AOSP's.
    public static final java.util.List<java.security.cert.Certificate> TRUST_ALL = java.util.Collections.singletonList(null);
    public static final java.util.List<java.security.cert.Certificate> TRUST_NONE = java.util.Collections.singletonList(null);
    public static final int VERIFICATION_ALLOW = 1;
    public static final int VERIFICATION_REJECT = -1;
    public static final int VERSION_CODE_HIGHEST = -1;
    @Deprecated public PackageManager() {
    }
    @Deprecated public abstract void addPackageToPreferred(String p0);
    @Deprecated public abstract boolean addPermission(android.content.pm.PermissionInfo p0);
    @Deprecated public abstract boolean addPermissionAsync(android.content.pm.PermissionInfo p0);
    @Deprecated public abstract void addPreferredActivity(android.content.IntentFilter p0, int p1, android.content.ComponentName[] p2, android.content.ComponentName p3);
    public boolean addWhitelistedRestrictedPermission(String p0, String p1, int p2) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#addWhitelistedRestrictedPermission(java.lang.String,java.lang.String,int)");
    }
    public boolean canPackageQuery(String p0, String p1) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#canPackageQuery(java.lang.String,java.lang.String)");
    }
    public boolean[] canPackageQuery(String p0, String[] p1) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#canPackageQuery(java.lang.String,java.lang.String[])");
    }
    public abstract boolean canRequestPackageInstalls();
    public abstract String[] canonicalToCurrentPackageNames(String[] p0);
    public abstract int checkPermission(String p0, String p1);
    public abstract int checkSignatures(String p0, String p1);
    public abstract int checkSignatures(int p0, int p1);
    public abstract void clearInstantAppCookie();
    @Deprecated public abstract void clearPackagePreferredActivities(String p0);
    public abstract String[] currentToCanonicalPackageNames(String[] p0);
    public abstract void extendVerificationTimeout(int p0, int p1, long p2);
    public abstract android.graphics.drawable.Drawable getActivityBanner(android.content.ComponentName p0) throws android.content.pm.PackageManager.NameNotFoundException;
    public abstract android.graphics.drawable.Drawable getActivityBanner(android.content.Intent p0) throws android.content.pm.PackageManager.NameNotFoundException;
    public abstract android.graphics.drawable.Drawable getActivityIcon(android.content.ComponentName p0) throws android.content.pm.PackageManager.NameNotFoundException;
    public abstract android.graphics.drawable.Drawable getActivityIcon(android.content.Intent p0) throws android.content.pm.PackageManager.NameNotFoundException;
    public abstract android.content.pm.ActivityInfo getActivityInfo(android.content.ComponentName p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException;
    public android.content.pm.ActivityInfo getActivityInfo(android.content.ComponentName p0, android.content.pm.PackageManager.ComponentInfoFlags p1) throws android.content.pm.PackageManager.NameNotFoundException {
        return getActivityInfo(p0, (int) p1.getValue());
    }
    public abstract android.graphics.drawable.Drawable getActivityLogo(android.content.ComponentName p0) throws android.content.pm.PackageManager.NameNotFoundException;
    public abstract android.graphics.drawable.Drawable getActivityLogo(android.content.Intent p0) throws android.content.pm.PackageManager.NameNotFoundException;
    public abstract java.util.List<android.content.pm.PermissionGroupInfo> getAllPermissionGroups(int p0);
    public abstract android.graphics.drawable.Drawable getApplicationBanner(android.content.pm.ApplicationInfo p0);
    public abstract android.graphics.drawable.Drawable getApplicationBanner(String p0) throws android.content.pm.PackageManager.NameNotFoundException;
    public abstract int getApplicationEnabledSetting(String p0);
    public abstract android.graphics.drawable.Drawable getApplicationIcon(android.content.pm.ApplicationInfo p0);
    public abstract android.graphics.drawable.Drawable getApplicationIcon(String p0) throws android.content.pm.PackageManager.NameNotFoundException;
    public abstract android.content.pm.ApplicationInfo getApplicationInfo(String p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException;
    public android.content.pm.ApplicationInfo getApplicationInfo(String p0, android.content.pm.PackageManager.ApplicationInfoFlags p1) throws android.content.pm.PackageManager.NameNotFoundException {
        return getApplicationInfo(p0, (int) p1.getValue());
    }
    public abstract CharSequence getApplicationLabel(android.content.pm.ApplicationInfo p0);
    public abstract android.graphics.drawable.Drawable getApplicationLogo(android.content.pm.ApplicationInfo p0);
    public abstract android.graphics.drawable.Drawable getApplicationLogo(String p0) throws android.content.pm.PackageManager.NameNotFoundException;
    /** None: apps are never archived here (no PackageArchiver), so there is no archive info. */
    public android.content.pm.ArchivedPackageInfo getArchivedPackage(String p0) {
        return null;
    }
    public CharSequence getBackgroundPermissionOptionLabel() {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getBackgroundPermissionOptionLabel()");
    }
    public abstract android.content.pm.ChangedPackages getChangedPackages(int p0);
    public abstract int getComponentEnabledSetting(android.content.ComponentName p0);
    public abstract android.graphics.drawable.Drawable getDefaultActivityIcon();
    public abstract android.graphics.drawable.Drawable getDrawable(String p0, int p1, android.content.pm.ApplicationInfo p2);
    public void getGroupOfPlatformPermission(String p0, java.util.concurrent.Executor p1, java.util.function.Consumer<java.lang.String> p2) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getGroupOfPlatformPermission(java.lang.String,java.util.concurrent.Executor,java.util.function.Consumer)");
    }
    public android.content.pm.InstallSourceInfo getInstallSourceInfo(String p0) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new UnsupportedOperationException("getInstallSourceInfo not implemented");
    }
    public abstract java.util.List<android.content.pm.ApplicationInfo> getInstalledApplications(int p0);
    public java.util.List<android.content.pm.ApplicationInfo> getInstalledApplications(android.content.pm.PackageManager.ApplicationInfoFlags p0) {
        return getInstalledApplications((int) p0.getValue());
    }
    public java.util.List<android.content.pm.ModuleInfo> getInstalledModules(int p0) {
        return new java.util.ArrayList<>(); // no mainline modules: the system is not Android
    }
    public abstract java.util.List<android.content.pm.PackageInfo> getInstalledPackages(int p0);
    public java.util.List<android.content.pm.PackageInfo> getInstalledPackages(android.content.pm.PackageManager.PackageInfoFlags p0) {
        return getInstalledPackages((int) p0.getValue());
    }
    @Deprecated public abstract String getInstallerPackageName(String p0);
    public abstract byte[] getInstantAppCookie();
    public abstract int getInstantAppCookieMaxBytes();
    public abstract android.content.pm.InstrumentationInfo getInstrumentationInfo(android.content.ComponentName p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException;
    public abstract android.content.Intent getLaunchIntentForPackage(String p0);
    public android.content.IntentSender getLaunchIntentSenderForPackage(String p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getLaunchIntentSenderForPackage(java.lang.String)");
    }
    public abstract android.content.Intent getLeanbackLaunchIntentForPackage(String p0);
    public java.util.Set<java.lang.String> getMimeGroup(String p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getMimeGroup(java.lang.String)");
    }
    public android.content.pm.ModuleInfo getModuleInfo(String p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getModuleInfo(java.lang.String,int)");
    }
    public abstract String getNameForUid(int p0);
    public android.content.pm.PackageInfo getPackageArchiveInfo(String p0, int p1) {
        return getPackageArchiveInfo(p0, PackageInfoFlags.of(p1));
    }
    public android.content.pm.PackageInfo getPackageArchiveInfo(String p0, android.content.pm.PackageManager.PackageInfoFlags p1) {
        throw new UnsupportedOperationException("getPackageArchiveInfo not implemented in subclass");
    }
    public abstract int[] getPackageGids(String p0) throws android.content.pm.PackageManager.NameNotFoundException;
    public abstract int[] getPackageGids(String p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException;
    public int[] getPackageGids(String p0, android.content.pm.PackageManager.PackageInfoFlags p1) throws android.content.pm.PackageManager.NameNotFoundException {
        return getPackageGids(p0, (int) p1.getValue());
    }
    public abstract android.content.pm.PackageInfo getPackageInfo(String p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException;
    public android.content.pm.PackageInfo getPackageInfo(String p0, android.content.pm.PackageManager.PackageInfoFlags p1) throws android.content.pm.PackageManager.NameNotFoundException {
        return getPackageInfo(p0, (int) p1.getValue());
    }
    public abstract android.content.pm.PackageInfo getPackageInfo(android.content.pm.VersionedPackage p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException;
    public android.content.pm.PackageInfo getPackageInfo(android.content.pm.VersionedPackage p0, android.content.pm.PackageManager.PackageInfoFlags p1) throws android.content.pm.PackageManager.NameNotFoundException {
        return getPackageInfo(p0, (int) p1.getValue());
    }
    public abstract android.content.pm.PackageInstaller getPackageInstaller();
    public abstract int getPackageUid(String p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException;
    public int getPackageUid(String p0, android.content.pm.PackageManager.PackageInfoFlags p1) throws android.content.pm.PackageManager.NameNotFoundException {
        return getPackageUid(p0, (int) p1.getValue());
    }
    public abstract String[] getPackagesForUid(int p0);
    public abstract java.util.List<android.content.pm.PackageInfo> getPackagesHoldingPermissions(String[] p0, int p1);
    public java.util.List<android.content.pm.PackageInfo> getPackagesHoldingPermissions(String[] p0, android.content.pm.PackageManager.PackageInfoFlags p1) {
        return getPackagesHoldingPermissions(p0, (int) p1.getValue());
    }
    public abstract android.content.pm.PermissionGroupInfo getPermissionGroupInfo(String p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException;
    public abstract android.content.pm.PermissionInfo getPermissionInfo(String p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException;
    public void getPlatformPermissionsForGroup(String p0, java.util.concurrent.Executor p1, java.util.function.Consumer<java.util.List<java.lang.String>> p2) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getPlatformPermissionsForGroup(java.lang.String,java.util.concurrent.Executor,java.util.function.Consumer)");
    }
    @Deprecated public abstract int getPreferredActivities(java.util.List<android.content.IntentFilter> p0, java.util.List<android.content.ComponentName> p1, String p2);
    @Deprecated public abstract java.util.List<android.content.pm.PackageInfo> getPreferredPackages(int p0);
    public android.content.pm.PackageManager.Property getProperty(String p0, String p1) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getProperty(java.lang.String,java.lang.String)");
    }
    public android.content.pm.PackageManager.Property getProperty(String p0, android.content.ComponentName p1) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getProperty(java.lang.String,android.content.ComponentName)");
    }
    public abstract android.content.pm.ProviderInfo getProviderInfo(android.content.ComponentName p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException;
    public android.content.pm.ProviderInfo getProviderInfo(android.content.ComponentName p0, android.content.pm.PackageManager.ComponentInfoFlags p1) throws android.content.pm.PackageManager.NameNotFoundException {
        return getProviderInfo(p0, (int) p1.getValue());
    }
    public abstract android.content.pm.ActivityInfo getReceiverInfo(android.content.ComponentName p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException;
    public android.content.pm.ActivityInfo getReceiverInfo(android.content.ComponentName p0, android.content.pm.PackageManager.ComponentInfoFlags p1) throws android.content.pm.PackageManager.NameNotFoundException {
        return getReceiverInfo(p0, (int) p1.getValue());
    }
    public abstract android.content.res.Resources getResourcesForActivity(android.content.ComponentName p0) throws android.content.pm.PackageManager.NameNotFoundException;
    public abstract android.content.res.Resources getResourcesForApplication(android.content.pm.ApplicationInfo p0) throws android.content.pm.PackageManager.NameNotFoundException;
    public android.content.res.Resources getResourcesForApplication(android.content.pm.ApplicationInfo p0, android.content.res.Configuration p1) throws android.content.pm.PackageManager.NameNotFoundException {
        return getResourcesForApplication(p0);
    }
    public abstract android.content.res.Resources getResourcesForApplication(String p0) throws android.content.pm.PackageManager.NameNotFoundException;
    public abstract android.content.pm.ServiceInfo getServiceInfo(android.content.ComponentName p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException;
    public android.content.pm.ServiceInfo getServiceInfo(android.content.ComponentName p0, android.content.pm.PackageManager.ComponentInfoFlags p1) throws android.content.pm.PackageManager.NameNotFoundException {
        return getServiceInfo(p0, (int) p1.getValue());
    }
    public abstract java.util.List<android.content.pm.SharedLibraryInfo> getSharedLibraries(int p0);
    public java.util.List<android.content.pm.SharedLibraryInfo> getSharedLibraries(android.content.pm.PackageManager.PackageInfoFlags p0) {
        return getSharedLibraries((int) p0.getValue());
    }
    public android.os.Bundle getSuspendedPackageAppExtras() {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getSuspendedPackageAppExtras()");
    }
    public boolean getSyntheticAppDetailsActivityEnabled(String p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getSyntheticAppDetailsActivityEnabled(java.lang.String)");
    }
    public abstract android.content.pm.FeatureInfo[] getSystemAvailableFeatures();
    public abstract String[] getSystemSharedLibraryNames();
    public int getTargetSdkVersion(String p0) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new UnsupportedOperationException();
    }
    public abstract CharSequence getText(String p0, int p1, android.content.pm.ApplicationInfo p2);
    public abstract android.graphics.drawable.Drawable getUserBadgedDrawableForDensity(android.graphics.drawable.Drawable p0, android.os.UserHandle p1, android.graphics.Rect p2, int p3);
    public abstract android.graphics.drawable.Drawable getUserBadgedIcon(android.graphics.drawable.Drawable p0, android.os.UserHandle p1);
    public abstract CharSequence getUserBadgedLabel(CharSequence p0, android.os.UserHandle p1);
    public java.util.Set<java.lang.String> getWhitelistedRestrictedPermissions(String p0, int p1) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getWhitelistedRestrictedPermissions(java.lang.String,int)");
    }
    public abstract android.content.res.XmlResourceParser getXml(String p0, int p1, android.content.pm.ApplicationInfo p2);
    public boolean hasSigningCertificate(String p0, byte[] p1, int p2) {
        throw new UnsupportedOperationException("hasSigningCertificate not implemented in subclass");
    }
    public boolean hasSigningCertificate(int p0, byte[] p1, int p2) {
        throw new UnsupportedOperationException("hasSigningCertificate not implemented in subclass");
    }
    public abstract boolean hasSystemFeature(String p0);
    public abstract boolean hasSystemFeature(String p0, int p1);
    public boolean isAppArchivable(String p0) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#isAppArchivable(java.lang.String)");
    }
    public boolean isAutoRevokeWhitelisted(String p0) {
        return false;
    }
    public boolean isAutoRevokeWhitelisted() {
        throw new UnsupportedOperationException("isAutoRevokeWhitelisted not implemented in subclass");
    }
    public boolean isDefaultApplicationIcon(android.graphics.drawable.Drawable p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#isDefaultApplicationIcon(android.graphics.drawable.Drawable)");
    }
    public boolean isDeviceUpgrading() {
        return false; // no OTA boots here
    }
    public abstract boolean isInstantApp();
    public abstract boolean isInstantApp(String p0);
    public boolean isPackageQuarantined(String p0) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#isPackageQuarantined(java.lang.String)");
    }
    public boolean isPackageStopped(String p0) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#isPackageStopped(java.lang.String)");
    }
    public boolean isPackageSuspended(String p0) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new UnsupportedOperationException("isPackageSuspended not implemented");
    }
    public boolean isPackageSuspended() {
        throw new UnsupportedOperationException("isPackageSuspended not implemented");
    }
    public abstract boolean isPermissionRevokedByPolicy(String p0, String p1);
    public abstract boolean isSafeMode();
    public <T> T parseAndroidManifest(java.io.File p0, java.util.function.Function<android.content.res.XmlResourceParser, T> p1) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#parseAndroidManifest(java.io.File,java.util.function.Function)");
    }
    public <T> T parseAndroidManifest(android.os.ParcelFileDescriptor p0, java.util.function.Function<android.content.res.XmlResourceParser, T> p1) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#parseAndroidManifest(android.os.ParcelFileDescriptor,java.util.function.Function)");
    }
    public java.util.List<android.content.pm.PackageManager.Property> queryActivityProperty(String p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#queryActivityProperty(java.lang.String)");
    }
    public java.util.List<android.content.pm.PackageManager.Property> queryApplicationProperty(String p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#queryApplicationProperty(java.lang.String)");
    }
    public abstract java.util.List<android.content.pm.ResolveInfo> queryBroadcastReceivers(android.content.Intent p0, int p1);
    public java.util.List<android.content.pm.ResolveInfo> queryBroadcastReceivers(android.content.Intent p0, android.content.pm.PackageManager.ResolveInfoFlags p1) {
        return queryBroadcastReceivers(p0, (int) p1.getValue());
    }
    public abstract java.util.List<android.content.pm.ProviderInfo> queryContentProviders(String p0, int p1, int p2);
    public java.util.List<android.content.pm.ProviderInfo> queryContentProviders(String p0, int p1, android.content.pm.PackageManager.ComponentInfoFlags p2) {
        return queryContentProviders(p0, p1, (int) p2.getValue());
    }
    public abstract java.util.List<android.content.pm.InstrumentationInfo> queryInstrumentation(String p0, int p1);
    public abstract java.util.List<android.content.pm.ResolveInfo> queryIntentActivities(android.content.Intent p0, int p1);
    public java.util.List<android.content.pm.ResolveInfo> queryIntentActivities(android.content.Intent p0, android.content.pm.PackageManager.ResolveInfoFlags p1) {
        return queryIntentActivities(p0, (int) p1.getValue());
    }
    public abstract java.util.List<android.content.pm.ResolveInfo> queryIntentActivityOptions(android.content.ComponentName p0, android.content.Intent[] p1, android.content.Intent p2, int p3);
    public java.util.List<android.content.pm.ResolveInfo> queryIntentActivityOptions(android.content.ComponentName p0, java.util.List<android.content.Intent> p1, android.content.Intent p2, android.content.pm.PackageManager.ResolveInfoFlags p3) {
        return queryIntentActivityOptions(p0, p1 != null ? p1.toArray(new android.content.Intent[0]) : null, p2, (int) p3.getValue());
    }
    public abstract java.util.List<android.content.pm.ResolveInfo> queryIntentContentProviders(android.content.Intent p0, int p1);
    public java.util.List<android.content.pm.ResolveInfo> queryIntentContentProviders(android.content.Intent p0, android.content.pm.PackageManager.ResolveInfoFlags p1) {
        return queryIntentContentProviders(p0, (int) p1.getValue());
    }
    public abstract java.util.List<android.content.pm.ResolveInfo> queryIntentServices(android.content.Intent p0, int p1);
    public java.util.List<android.content.pm.ResolveInfo> queryIntentServices(android.content.Intent p0, android.content.pm.PackageManager.ResolveInfoFlags p1) {
        return queryIntentServices(p0, (int) p1.getValue());
    }
    public abstract java.util.List<android.content.pm.PermissionInfo> queryPermissionsByGroup(String p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException;
    public java.util.List<android.content.pm.PackageManager.Property> queryProviderProperty(String p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#queryProviderProperty(java.lang.String)");
    }
    public java.util.List<android.content.pm.PackageManager.Property> queryReceiverProperty(String p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#queryReceiverProperty(java.lang.String)");
    }
    public java.util.List<android.content.pm.PackageManager.Property> queryServiceProperty(String p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#queryServiceProperty(java.lang.String)");
    }
    public void relinquishUpdateOwnership(String p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#relinquishUpdateOwnership(java.lang.String)");
    }
    @Deprecated public abstract void removePackageFromPreferred(String p0);
    @Deprecated public abstract void removePermission(String p0);
    public boolean removeWhitelistedRestrictedPermission(String p0, String p1, int p2) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#removeWhitelistedRestrictedPermission(java.lang.String,java.lang.String,int)");
    }
    public void requestChecksums(String p0, boolean p1, int p2, java.util.List<java.security.cert.Certificate> p3, android.content.pm.PackageManager.OnChecksumsReadyListener p4) throws java.security.cert.CertificateEncodingException, android.content.pm.PackageManager.NameNotFoundException {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#requestChecksums(java.lang.String,boolean,int,java.util.List,android.content.pm.PackageManager.OnChecksumsReadyListener)");
    }
    public abstract android.content.pm.ResolveInfo resolveActivity(android.content.Intent p0, int p1);
    public android.content.pm.ResolveInfo resolveActivity(android.content.Intent p0, android.content.pm.PackageManager.ResolveInfoFlags p1) {
        return resolveActivity(p0, (int) p1.getValue());
    }
    public abstract android.content.pm.ProviderInfo resolveContentProvider(String p0, int p1);
    public android.content.pm.ProviderInfo resolveContentProvider(String p0, android.content.pm.PackageManager.ComponentInfoFlags p1) {
        return resolveContentProvider(p0, (int) p1.getValue());
    }
    public abstract android.content.pm.ResolveInfo resolveService(android.content.Intent p0, int p1);
    public android.content.pm.ResolveInfo resolveService(android.content.Intent p0, android.content.pm.PackageManager.ResolveInfoFlags p1) {
        return resolveService(p0, (int) p1.getValue());
    }
    public abstract void setApplicationCategoryHint(String p0, int p1);
    public abstract void setApplicationEnabledSetting(String p0, int p1, int p2);
    public boolean setAutoRevokeWhitelisted(String p0, boolean p1) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#setAutoRevokeWhitelisted(java.lang.String,boolean)");
    }
    public abstract void setComponentEnabledSetting(android.content.ComponentName p0, int p1, int p2);
    /** Each setting in order, as {@link #setComponentEnabledSetting} applies it. */
    public void setComponentEnabledSettings(java.util.List<android.content.pm.PackageManager.ComponentEnabledSetting> p0) {
        for (ComponentEnabledSetting setting : p0) {
            setComponentEnabledSetting(setting.getComponentName(), setting.getEnabledState(),
                    setting.getEnabledFlags());
        }
    }
    public abstract void setInstallerPackageName(String p0, String p1);
    public void setMimeGroup(String p0, java.util.Set<java.lang.String> p1) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#setMimeGroup(java.lang.String,java.util.Set)");
    }
    public abstract void updateInstantAppCookie(byte[] p0);
    public abstract void verifyPendingInstall(int p0, int p1);
    public static final class ApplicationInfoFlags {
        private final long mValue;

        private ApplicationInfoFlags(long value) {
            mValue = value;
        }
        public long getValue() {
            return mValue;
        }
        public static android.content.pm.PackageManager.ApplicationInfoFlags of(long value) {
            return new ApplicationInfoFlags(value);
        }
    }
    /** One component's new enabled state and flags; parcels as component, state, flags. */
    public static final class ComponentEnabledSetting implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.content.pm.PackageManager.ComponentEnabledSetting> CREATOR =
                new android.os.Parcelable.Creator<>() {
                    @Override
                    public ComponentEnabledSetting createFromParcel(android.os.Parcel in) {
                        android.content.ComponentName name =
                                android.content.ComponentName.readFromParcel(in);
                        int state = in.readInt();
                        return new ComponentEnabledSetting(name, state, in.readInt());
                    }
                    @Override
                    public ComponentEnabledSetting[] newArray(int size) {
                        return new ComponentEnabledSetting[size];
                    }
                };
        private final android.content.ComponentName mName;
        private final int mState;
        private final int mFlags;

        public ComponentEnabledSetting(android.content.ComponentName p0, int p1, int p2) {
            if (p0 == null) throw new NullPointerException("componentName is null");
            mName = p0;
            mState = p1;
            mFlags = p2;
        }
        public int describeContents() {
            return 0;
        }
        public android.content.ComponentName getComponentName() {
            return mName;
        }
        public int getEnabledFlags() {
            return mFlags;
        }
        public int getEnabledState() {
            return mState;
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            android.content.ComponentName.writeToParcel(mName, p0);
            p0.writeInt(mState);
            p0.writeInt(mFlags);
        }
    }
    public static final class ComponentInfoFlags {
        private final long mValue;

        private ComponentInfoFlags(long value) {
            mValue = value;
        }
        public long getValue() {
            return mValue;
        }
        public static android.content.pm.PackageManager.ComponentInfoFlags of(long value) {
            return new ComponentInfoFlags(value);
        }
    }
    public static class NameNotFoundException extends android.util.AndroidException {
        public NameNotFoundException() {
            super();
        }
        public NameNotFoundException(String p0) {
            super(p0);
        }
    }
    @java.lang.FunctionalInterface public static interface OnChecksumsReadyListener {
        public void onChecksumsReady(java.util.List<android.content.pm.ApkChecksum> p0);
    }
    public static final class PackageInfoFlags {
        private final long mValue;

        private PackageInfoFlags(long value) {
            mValue = value;
        }
        public long getValue() {
            return mValue;
        }
        public static android.content.pm.PackageManager.PackageInfoFlags of(long value) {
            return new PackageInfoFlags(value);
        }
    }
    /** A manifest {@code <property>} of the application or a component, as AOSP's. */
    public static final class Property implements android.os.Parcelable {
        private static final int TYPE_BOOLEAN = 1;
        private static final int TYPE_FLOAT = 2;
        private static final int TYPE_INTEGER = 3;
        private static final int TYPE_RESOURCE = 4;
        private static final int TYPE_STRING = 5;

        public static final android.os.Parcelable.Creator<android.content.pm.PackageManager.Property> CREATOR =
                new android.os.Parcelable.Creator<Property>() {
                    @Override
                    public Property createFromParcel(android.os.Parcel in) {
                        String name = in.readString();
                        int type = in.readInt();
                        String pkg = in.readString();
                        String cls = in.readString();
                        return switch (type) {
                            case TYPE_BOOLEAN -> new Property(name, in.readBoolean(), pkg, cls);
                            case TYPE_FLOAT -> new Property(name, in.readFloat(), pkg, cls);
                            case TYPE_INTEGER -> new Property(name, in.readInt(), false, pkg, cls);
                            case TYPE_RESOURCE -> new Property(name, in.readInt(), true, pkg, cls);
                            case TYPE_STRING -> new Property(name, in.readString(), pkg, cls);
                            default -> null;
                        };
                    }

                    @Override
                    public Property[] newArray(int size) {
                        return new Property[size];
                    }
                };

        private final String mName;
        private final int mType;
        private final String mPackageName;
        private final String mClassName;
        private boolean mBooleanValue;
        private float mFloatValue;
        private int mIntegerValue;
        private String mStringValue;

        Property() {
            this("", TYPE_STRING, "", null);
        }

        private Property(String name, int type, String packageName, String className) {
            mName = java.util.Objects.requireNonNull(name);
            mType = type;
            mPackageName = java.util.Objects.requireNonNull(packageName);
            mClassName = className;
        }

        /** AOSP's hidden constructors, one per value type. */
        @droiduin.Internal
        public Property(String name, boolean value, String packageName, String className) {
            this(name, TYPE_BOOLEAN, packageName, className);
            mBooleanValue = value;
        }

        @droiduin.Internal
        public Property(String name, float value, String packageName, String className) {
            this(name, TYPE_FLOAT, packageName, className);
            mFloatValue = value;
        }

        @droiduin.Internal
        public Property(String name, int value, boolean isResource, String packageName,
                String className) {
            this(name, isResource ? TYPE_RESOURCE : TYPE_INTEGER, packageName, className);
            mIntegerValue = value;
        }

        @droiduin.Internal
        public Property(String name, String value, String packageName, String className) {
            this(name, TYPE_STRING, packageName, className);
            mStringValue = value;
        }

        public int describeContents() {
            return 0;
        }
        public boolean getBoolean() {
            return mBooleanValue;
        }
        public String getClassName() {
            return mClassName;
        }
        public float getFloat() {
            return mFloatValue;
        }
        public int getInteger() {
            return mType == TYPE_INTEGER ? mIntegerValue : 0;
        }
        public String getName() {
            return mName;
        }
        public String getPackageName() {
            return mPackageName;
        }
        public int getResourceId() {
            return mType == TYPE_RESOURCE ? mIntegerValue : 0;
        }
        public String getString() {
            return mStringValue;
        }
        public boolean isBoolean() {
            return mType == TYPE_BOOLEAN;
        }
        public boolean isFloat() {
            return mType == TYPE_FLOAT;
        }
        public boolean isInteger() {
            return mType == TYPE_INTEGER;
        }
        public boolean isResourceId() {
            return mType == TYPE_RESOURCE;
        }
        public boolean isString() {
            return mType == TYPE_STRING;
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            p0.writeString(mName);
            p0.writeInt(mType);
            p0.writeString(mPackageName);
            p0.writeString(mClassName);
            switch (mType) {
                case TYPE_BOOLEAN -> p0.writeBoolean(mBooleanValue);
                case TYPE_FLOAT -> p0.writeFloat(mFloatValue);
                case TYPE_STRING -> p0.writeString(mStringValue);
                default -> p0.writeInt(mIntegerValue);
            }
        }
    }
    public static final class ResolveInfoFlags {
        private final long mValue;

        private ResolveInfoFlags(long value) {
            mValue = value;
        }
        public long getValue() {
            return mValue;
        }
        public static android.content.pm.PackageManager.ResolveInfoFlags of(long value) {
            return new ResolveInfoFlags(value);
        }
    }
}
