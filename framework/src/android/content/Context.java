package android.content;

/**
 * Interface to global information about an application environment. Implemented by
 * {@code droiduin.app.ContextImpl}; members without a body here throw {@link droiduin.NotImplemented}.
 */
public abstract class Context {
    public static final String ACCESSIBILITY_SERVICE = "accessibility";
    public static final String ACCOUNT_SERVICE = "account";
    public static final String ACTIVITY_SERVICE = "activity";
    public static final String ADVANCED_PROTECTION_SERVICE = "advanced_protection";
    public static final String ALARM_SERVICE = "alarm";
    public static final String APPWIDGET_SERVICE = "appwidget";
    public static final String APP_FUNCTION_SERVICE = "app_function";
    public static final String APP_OPS_SERVICE = "appops";
    public static final String APP_SEARCH_SERVICE = "app_search";
    public static final String AUDIO_SERVICE = "audio";
    public static final String BATTERY_SERVICE = "batterymanager";
    public static final int BIND_ABOVE_CLIENT = 8;
    public static final int BIND_ADJUST_WITH_ACTIVITY = 128;
    public static final int BIND_ALLOW_ACTIVITY_STARTS = 512;
    public static final int BIND_ALLOW_OOM_MANAGEMENT = 16;
    public static final int BIND_AUTO_CREATE = 1;
    public static final int BIND_DEBUG_UNBIND = 2;
    public static final int BIND_EXTERNAL_SERVICE = -2147483648;
    public static final long BIND_EXTERNAL_SERVICE_LONG = 4611686018427387904L;
    public static final int BIND_IMPORTANT = 64;
    public static final int BIND_INCLUDE_CAPABILITIES = 4096;
    public static final int BIND_NOT_FOREGROUND = 4;
    public static final int BIND_NOT_PERCEPTIBLE = 256;
    public static final int BIND_PACKAGE_ISOLATED_PROCESS = 16384;
    public static final int BIND_SHARED_ISOLATED_PROCESS = 8192;
    public static final int BIND_WAIVE_PRIORITY = 32;
    public static final String BIOMETRIC_SERVICE = "biometric";
    public static final String BLOB_STORE_SERVICE = "blob_store";
    public static final String BLUETOOTH_SERVICE = "bluetooth";
    public static final String BUGREPORT_SERVICE = "bugreport";
    public static final String CAMERA_SERVICE = "camera";
    public static final String CAPTIONING_SERVICE = "captioning";
    public static final String CARRIER_CONFIG_SERVICE = "carrier_config";
    public static final String CLIPBOARD_SERVICE = "clipboard";
    public static final String COMPANION_DEVICE_SERVICE = "companiondevice";
    public static final String CONNECTIVITY_DIAGNOSTICS_SERVICE = "connectivity_diagnostics";
    public static final String CONNECTIVITY_SERVICE = "connectivity";
    public static final String CONSUMER_IR_SERVICE = "consumer_ir";
    public static final String CONTACT_KEYS_SERVICE = "contact_keys";
    public static final int CONTEXT_IGNORE_SECURITY = 2;
    public static final int CONTEXT_INCLUDE_CODE = 1;
    public static final int CONTEXT_RESTRICTED = 4;
    public static final String CREDENTIAL_SERVICE = "credential";
    public static final String CROSS_PROFILE_APPS_SERVICE = "crossprofileapps";
    public static final int DEVICE_ID_DEFAULT = 0;
    public static final int DEVICE_ID_INVALID = -1;
    public static final String DEVICE_LOCK_SERVICE = "device_lock";
    public static final String DEVICE_POLICY_SERVICE = "device_policy";
    public static final String DISPLAY_HASH_SERVICE = "display_hash";
    public static final String DISPLAY_SERVICE = "display";
    public static final String DOMAIN_VERIFICATION_SERVICE = "domain_verification";
    public static final String DOWNLOAD_SERVICE = "download";
    public static final String DROPBOX_SERVICE = "dropbox";
    public static final String EUICC_SERVICE = "euicc";
    public static final String FILE_INTEGRITY_SERVICE = "file_integrity";
    public static final String FINGERPRINT_SERVICE = "fingerprint";
    public static final String GAME_SERVICE = "game";
    public static final String GRAMMATICAL_INFLECTION_SERVICE = "grammatical_inflection";
    public static final String HARDWARE_PROPERTIES_SERVICE = "hardware_properties";
    public static final String HEALTHCONNECT_SERVICE = "healthconnect";
    public static final String INPUT_METHOD_SERVICE = "input_method";
    public static final String INPUT_SERVICE = "input";
    public static final String IPSEC_SERVICE = "ipsec";
    public static final String JOB_SCHEDULER_SERVICE = "jobscheduler";
    public static final String KEYGUARD_SERVICE = "keyguard";
    public static final String KEYSTORE_SERVICE = "keystore";
    public static final String LAUNCHER_APPS_SERVICE = "launcherapps";
    public static final String LAYOUT_INFLATER_SERVICE = "layout_inflater";
    public static final String LOCALE_SERVICE = "locale";
    public static final String LOCATION_SERVICE = "location";
    public static final String MEDIA_COMMUNICATION_SERVICE = "media_communication";
    public static final String MEDIA_METRICS_SERVICE = "media_metrics";
    public static final String MEDIA_PROJECTION_SERVICE = "media_projection";
    public static final String MEDIA_QUALITY_SERVICE = "media_quality";
    public static final String MEDIA_ROUTER_SERVICE = "media_router";
    public static final String MEDIA_SESSION_SERVICE = "media_session";
    public static final String MIDI_SERVICE = "midi";
    public static final int MODE_APPEND = 32768;
    public static final int MODE_ENABLE_WRITE_AHEAD_LOGGING = 8;
    @Deprecated public static final int MODE_MULTI_PROCESS = 4;
    public static final int MODE_NO_LOCALIZED_COLLATORS = 16;
    public static final int MODE_PRIVATE = 0;
    @Deprecated public static final int MODE_WORLD_READABLE = 1;
    @Deprecated public static final int MODE_WORLD_WRITEABLE = 2;
    public static final String NETWORK_STATS_SERVICE = "netstats";
    public static final String NFC_SERVICE = "nfc";
    public static final String NOTIFICATION_SERVICE = "notification";
    public static final String NSD_SERVICE = "servicediscovery";
    public static final String OVERLAY_SERVICE = "overlay";
    public static final String PEOPLE_SERVICE = "people";
    public static final String PERFORMANCE_HINT_SERVICE = "performance_hint";
    public static final String PERSISTENT_DATA_BLOCK_SERVICE = "persistent_data_block";
    public static final String POWER_SERVICE = "power";
    public static final String PRINT_SERVICE = "print";
    public static final String PROFILING_SERVICE = "profiling";
    public static final int RECEIVER_EXPORTED = 2;
    public static final int RECEIVER_NOT_EXPORTED = 4;
    public static final int RECEIVER_VISIBLE_TO_INSTANT_APPS = 1;
    public static final String RESTRICTIONS_SERVICE = "restrictions";
    public static final String ROLE_SERVICE = "role";
    public static final String SATELLITE_SERVICE = "satellite";
    public static final String SEARCH_SERVICE = "search";
    public static final String SECURITY_STATE_SERVICE = "security_state";
    public static final String SENSOR_SERVICE = "sensor";
    public static final String SHORTCUT_SERVICE = "shortcut";
    public static final String STATUS_BAR_SERVICE = "statusbar";
    public static final String STORAGE_SERVICE = "storage";
    public static final String STORAGE_STATS_SERVICE = "storagestats";
    public static final String SYSTEM_HEALTH_SERVICE = "systemhealth";
    public static final String TELECOM_SERVICE = "telecom";
    public static final String TELEPHONY_IMS_SERVICE = "telephony_ims";
    public static final String TELEPHONY_SERVICE = "phone";
    public static final String TELEPHONY_SUBSCRIPTION_SERVICE = "telephony_subscription_service";
    public static final String TEXT_CLASSIFICATION_SERVICE = "textclassification";
    public static final String TEXT_SERVICES_MANAGER_SERVICE = "textservices";
    public static final String TV_AD_SERVICE = "tv_ad";
    public static final String TV_INPUT_SERVICE = "tv_input";
    public static final String TV_INTERACTIVE_APP_SERVICE = "tv_interactive_app";
    public static final String UI_MODE_SERVICE = "uimode";
    public static final String USAGE_STATS_SERVICE = "usagestats";
    public static final String USB_SERVICE = "usb";
    public static final String USER_SERVICE = "user";
    public static final String VIBRATOR_MANAGER_SERVICE = "vibrator_manager";
    @Deprecated public static final String VIBRATOR_SERVICE = "vibrator";
    public static final String VIRTUAL_DEVICE_SERVICE = "virtualdevice";
    public static final String VPN_MANAGEMENT_SERVICE = "vpn_management";
    public static final String WALLPAPER_SERVICE = "wallpaper";
    public static final String WIFI_AWARE_SERVICE = "wifiaware";
    public static final String WIFI_P2P_SERVICE = "wifip2p";
    public static final String WIFI_RTT_RANGING_SERVICE = "wifirtt";
    public static final String WIFI_SERVICE = "wifi";
    public static final String WINDOW_SERVICE = "window";
    public Context() {
    }
    public boolean bindIsolatedService(android.content.Intent p0, int p1, String p2, java.util.concurrent.Executor p3, android.content.ServiceConnection p4) {
        throw new droiduin.NotImplemented("android.content.Context#bindIsolatedService(android.content.Intent,int,java.lang.String,java.util.concurrent.Executor,android.content.ServiceConnection)");
    }
    public boolean bindIsolatedService(android.content.Intent p0, android.content.Context.BindServiceFlags p1, String p2, java.util.concurrent.Executor p3, android.content.ServiceConnection p4) {
        throw new droiduin.NotImplemented("android.content.Context#bindIsolatedService(android.content.Intent,android.content.Context.BindServiceFlags,java.lang.String,java.util.concurrent.Executor,android.content.ServiceConnection)");
    }
    public abstract boolean bindService(android.content.Intent p0, android.content.ServiceConnection p1, int p2);
    public boolean bindService(android.content.Intent p0, android.content.ServiceConnection p1, android.content.Context.BindServiceFlags p2) {
        throw new droiduin.NotImplemented("android.content.Context#bindService(android.content.Intent,android.content.ServiceConnection,android.content.Context.BindServiceFlags)");
    }
    public boolean bindService(android.content.Intent p0, int p1, java.util.concurrent.Executor p2, android.content.ServiceConnection p3) {
        throw new droiduin.NotImplemented("android.content.Context#bindService(android.content.Intent,int,java.util.concurrent.Executor,android.content.ServiceConnection)");
    }
    public boolean bindService(android.content.Intent p0, android.content.Context.BindServiceFlags p1, java.util.concurrent.Executor p2, android.content.ServiceConnection p3) {
        throw new droiduin.NotImplemented("android.content.Context#bindService(android.content.Intent,android.content.Context.BindServiceFlags,java.util.concurrent.Executor,android.content.ServiceConnection)");
    }
    public boolean bindServiceAsUser(android.content.Intent p0, android.content.ServiceConnection p1, int p2, android.os.UserHandle p3) {
        throw new droiduin.NotImplemented("android.content.Context#bindServiceAsUser(android.content.Intent,android.content.ServiceConnection,int,android.os.UserHandle)");
    }
    public boolean bindServiceAsUser(android.content.Intent p0, android.content.ServiceConnection p1, android.content.Context.BindServiceFlags p2, android.os.UserHandle p3) {
        throw new droiduin.NotImplemented("android.content.Context#bindServiceAsUser(android.content.Intent,android.content.ServiceConnection,android.content.Context.BindServiceFlags,android.os.UserHandle)");
    }
    public abstract int checkCallingOrSelfPermission(String p0);
    public abstract int checkCallingOrSelfUriPermission(android.net.Uri p0, int p1);
    public int[] checkCallingOrSelfUriPermissions(java.util.List<android.net.Uri> p0, int p1) {
        throw new droiduin.NotImplemented("android.content.Context#checkCallingOrSelfUriPermissions(java.util.List,int)");
    }
    public abstract int checkCallingPermission(String p0);
    public abstract int checkCallingUriPermission(android.net.Uri p0, int p1);
    public int[] checkCallingUriPermissions(java.util.List<android.net.Uri> p0, int p1) {
        throw new droiduin.NotImplemented("android.content.Context#checkCallingUriPermissions(java.util.List,int)");
    }
    public int checkContentUriPermissionFull(android.net.Uri p0, int p1, int p2, int p3) {
        throw new droiduin.NotImplemented("android.content.Context#checkContentUriPermissionFull(android.net.Uri,int,int,int)");
    }
    public abstract int checkPermission(String p0, int p1, int p2);
    public abstract int checkSelfPermission(String p0);
    public abstract int checkUriPermission(android.net.Uri p0, int p1, int p2, int p3);
    public abstract int checkUriPermission(android.net.Uri p0, String p1, String p2, int p3, int p4, int p5);
    public int[] checkUriPermissions(java.util.List<android.net.Uri> p0, int p1, int p2, int p3) {
        throw new droiduin.NotImplemented("android.content.Context#checkUriPermissions(java.util.List,int,int,int)");
    }
    @Deprecated public abstract void clearWallpaper() throws java.io.IOException;
    public android.content.Context createAttributionContext(String p0) {
        throw new droiduin.NotImplemented("android.content.Context#createAttributionContext(java.lang.String)");
    }
    public abstract android.content.Context createConfigurationContext(android.content.res.Configuration p0);
    public android.content.Context createContext(android.content.ContextParams p0) {
        throw new droiduin.NotImplemented("android.content.Context#createContext(android.content.ContextParams)");
    }
    public abstract android.content.Context createContextForSplit(String p0) throws android.content.pm.PackageManager.NameNotFoundException;
    public android.content.Context createDeviceContext(int p0) {
        throw new droiduin.NotImplemented("android.content.Context#createDeviceContext(int)");
    }
    public abstract android.content.Context createDeviceProtectedStorageContext();
    public abstract android.content.Context createDisplayContext(android.view.Display p0);
    public abstract android.content.Context createPackageContext(String p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException;
    public android.content.Context createWindowContext(int p0, android.os.Bundle p1) {
        throw new droiduin.NotImplemented("android.content.Context#createWindowContext(int,android.os.Bundle)");
    }
    public android.content.Context createWindowContext(android.view.Display p0, int p1, android.os.Bundle p2) {
        throw new droiduin.NotImplemented("android.content.Context#createWindowContext(android.view.Display,int,android.os.Bundle)");
    }
    public abstract String[] databaseList();
    public abstract boolean deleteDatabase(String p0);
    public abstract boolean deleteFile(String p0);
    public abstract boolean deleteSharedPreferences(String p0);
    public abstract void enforceCallingOrSelfPermission(String p0, String p1);
    public abstract void enforceCallingOrSelfUriPermission(android.net.Uri p0, int p1, String p2);
    public abstract void enforceCallingPermission(String p0, String p1);
    public abstract void enforceCallingUriPermission(android.net.Uri p0, int p1, String p2);
    public abstract void enforcePermission(String p0, int p1, int p2, String p3);
    public abstract void enforceUriPermission(android.net.Uri p0, int p1, int p2, int p3, String p4);
    public abstract void enforceUriPermission(android.net.Uri p0, String p1, String p2, int p3, int p4, int p5, String p6);
    public abstract String[] fileList();
    public abstract android.content.Context getApplicationContext();
    public abstract android.content.pm.ApplicationInfo getApplicationInfo();
    public abstract android.content.res.AssetManager getAssets();
    public android.content.AttributionSource getAttributionSource() {
        throw new droiduin.NotImplemented("android.content.Context#getAttributionSource()");
    }
    public String getAttributionTag() {
        throw new droiduin.NotImplemented("android.content.Context#getAttributionTag()");
    }
    public abstract java.io.File getCacheDir();
    public abstract ClassLoader getClassLoader();
    public abstract java.io.File getCodeCacheDir();
    public final int getColor(int id) {
        return getResources().getColor(id, getTheme());
    }
    public final android.content.res.ColorStateList getColorStateList(int id) {
        return getResources().getColorStateList(id, getTheme());
    }
    public abstract android.content.ContentResolver getContentResolver();
    public abstract java.io.File getDataDir();
    public abstract java.io.File getDatabasePath(String p0);
    public int getDeviceId() {
        throw new droiduin.NotImplemented("android.content.Context#getDeviceId()");
    }
    public abstract java.io.File getDir(String p0, int p1);
    public android.view.Display getDisplay() {
        throw new droiduin.NotImplemented("android.content.Context#getDisplay()");
    }
    public final android.graphics.drawable.Drawable getDrawable(int id) {
        return getResources().getDrawable(id, getTheme());
    }
    public abstract java.io.File getExternalCacheDir();
    public abstract java.io.File[] getExternalCacheDirs();
    public abstract java.io.File getExternalFilesDir(String p0);
    public abstract java.io.File[] getExternalFilesDirs(String p0);
    @Deprecated public abstract java.io.File[] getExternalMediaDirs();
    public abstract java.io.File getFileStreamPath(String p0);
    public abstract java.io.File getFilesDir();
    public java.util.concurrent.Executor getMainExecutor() {
        android.os.Handler handler = new android.os.Handler(getMainLooper());
        return command -> {
            if (!handler.post(command)) {
                throw new java.util.concurrent.RejectedExecutionException(handler + " is shutting down");
            }
        };
    }
    public abstract android.os.Looper getMainLooper();
    public abstract java.io.File getNoBackupFilesDir();
    public abstract java.io.File getObbDir();
    public abstract java.io.File[] getObbDirs();
    public String getOpPackageName() {
        throw new droiduin.NotImplemented("android.content.Context#getOpPackageName()");
    }
    public abstract String getPackageCodePath();
    public abstract android.content.pm.PackageManager getPackageManager();
    public abstract String getPackageName();
    public abstract String getPackageResourcePath();
    public android.content.ContextParams getParams() {
        throw new droiduin.NotImplemented("android.content.Context#getParams()");
    }
    public abstract android.content.res.Resources getResources();
    public abstract android.content.SharedPreferences getSharedPreferences(String p0, int p1);
    public final String getString(int resId) {
        return getResources().getString(resId);
    }
    public final String getString(int resId, java.lang.Object... formatArgs) {
        return getResources().getString(resId, formatArgs);
    }
    public abstract Object getSystemService(String p0);
    public final <T> T getSystemService(Class<T> serviceClass) {
        // Unchecked like AOSP: the registry maps a class to the name of a service of that class.
        String name = getSystemServiceName(serviceClass);
        @SuppressWarnings("unchecked")
        T service = name != null ? (T) getSystemService(name) : null;
        return service;
    }
    public abstract String getSystemServiceName(Class<?> p0);
    public final CharSequence getText(int resId) {
        return getResources().getText(resId);
    }
    public abstract android.content.res.Resources.Theme getTheme();
    @Deprecated public abstract android.graphics.drawable.Drawable getWallpaper();
    @Deprecated public abstract int getWallpaperDesiredMinimumHeight();
    @Deprecated public abstract int getWallpaperDesiredMinimumWidth();
    public abstract void grantUriPermission(String p0, android.net.Uri p1, int p2);
    public abstract boolean isDeviceProtectedStorage();
    public boolean isRestricted() {
        // Restricted contexts (createPackageContext with CONTEXT_RESTRICTED) don't exist here.
        return false;
    }
    public boolean isUiContext() {
        throw new droiduin.NotImplemented("android.content.Context#isUiContext()");
    }
    public abstract boolean moveDatabaseFrom(android.content.Context p0, String p1);
    public abstract boolean moveSharedPreferencesFrom(android.content.Context p0, String p1);
    public final android.content.res.TypedArray obtainStyledAttributes(int[] attrs) {
        return getTheme().obtainStyledAttributes(attrs);
    }
    public final android.content.res.TypedArray obtainStyledAttributes(int resid, int[] attrs) throws android.content.res.Resources.NotFoundException {
        return getTheme().obtainStyledAttributes(resid, attrs);
    }
    public final android.content.res.TypedArray obtainStyledAttributes(android.util.AttributeSet set, int[] attrs) {
        return getTheme().obtainStyledAttributes(set, attrs, 0, 0);
    }
    public final android.content.res.TypedArray obtainStyledAttributes(android.util.AttributeSet set, int[] attrs, int defStyleAttr, int defStyleRes) {
        return getTheme().obtainStyledAttributes(set, attrs, defStyleAttr, defStyleRes);
    }
    public abstract java.io.FileInputStream openFileInput(String p0) throws java.io.FileNotFoundException;
    public abstract java.io.FileOutputStream openFileOutput(String p0, int p1) throws java.io.FileNotFoundException;
    public abstract android.database.sqlite.SQLiteDatabase openOrCreateDatabase(String p0, int p1, android.database.sqlite.SQLiteDatabase.CursorFactory p2);
    public abstract android.database.sqlite.SQLiteDatabase openOrCreateDatabase(String p0, int p1, android.database.sqlite.SQLiteDatabase.CursorFactory p2, android.database.DatabaseErrorHandler p3);
    @Deprecated public abstract android.graphics.drawable.Drawable peekWallpaper();
    public void registerComponentCallbacks(android.content.ComponentCallbacks callback) {
        getApplicationContext().registerComponentCallbacks(callback);
    }
    public void registerDeviceIdChangeListener(java.util.concurrent.Executor p0, java.util.function.IntConsumer p1) {
        throw new droiduin.NotImplemented("android.content.Context#registerDeviceIdChangeListener(java.util.concurrent.Executor,java.util.function.IntConsumer)");
    }
    public abstract android.content.Intent registerReceiver(android.content.BroadcastReceiver p0, android.content.IntentFilter p1);
    public abstract android.content.Intent registerReceiver(android.content.BroadcastReceiver p0, android.content.IntentFilter p1, int p2);
    public abstract android.content.Intent registerReceiver(android.content.BroadcastReceiver p0, android.content.IntentFilter p1, String p2, android.os.Handler p3);
    public abstract android.content.Intent registerReceiver(android.content.BroadcastReceiver p0, android.content.IntentFilter p1, String p2, android.os.Handler p3, int p4);
    @Deprecated public abstract void removeStickyBroadcast(android.content.Intent p0);
    @Deprecated public abstract void removeStickyBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1);
    public void revokeSelfPermissionOnKill(String p0) {
        throw new droiduin.NotImplemented("android.content.Context#revokeSelfPermissionOnKill(java.lang.String)");
    }
    public void revokeSelfPermissionsOnKill(java.util.Collection<java.lang.String> p0) {
        throw new droiduin.NotImplemented("android.content.Context#revokeSelfPermissionsOnKill(java.util.Collection)");
    }
    public abstract void revokeUriPermission(android.net.Uri p0, int p1);
    public abstract void revokeUriPermission(String p0, android.net.Uri p1, int p2);
    public abstract void sendBroadcast(android.content.Intent p0);
    public abstract void sendBroadcast(android.content.Intent p0, String p1);
    public void sendBroadcast(android.content.Intent p0, String p1, android.os.Bundle p2) {
        throw new droiduin.NotImplemented("android.content.Context#sendBroadcast(android.content.Intent,java.lang.String,android.os.Bundle)");
    }
    public abstract void sendBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1);
    public abstract void sendBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1, String p2);
    public void sendBroadcastWithMultiplePermissions(android.content.Intent p0, String[] p1) {
        throw new droiduin.NotImplemented("android.content.Context#sendBroadcastWithMultiplePermissions(android.content.Intent,java.lang.String[])");
    }
    public abstract void sendOrderedBroadcast(android.content.Intent p0, String p1);
    public void sendOrderedBroadcast(android.content.Intent p0, String p1, android.os.Bundle p2) {
        throw new droiduin.NotImplemented("android.content.Context#sendOrderedBroadcast(android.content.Intent,java.lang.String,android.os.Bundle)");
    }
    public abstract void sendOrderedBroadcast(android.content.Intent p0, String p1, android.content.BroadcastReceiver p2, android.os.Handler p3, int p4, String p5, android.os.Bundle p6);
    public void sendOrderedBroadcast(android.content.Intent p0, String p1, android.os.Bundle p2, android.content.BroadcastReceiver p3, android.os.Handler p4, int p5, String p6, android.os.Bundle p7) {
        throw new droiduin.NotImplemented("android.content.Context#sendOrderedBroadcast(android.content.Intent,java.lang.String,android.os.Bundle,android.content.BroadcastReceiver,android.os.Handler,int,java.lang.String,android.os.Bundle)");
    }
    public void sendOrderedBroadcast(android.content.Intent p0, String p1, String p2, android.content.BroadcastReceiver p3, android.os.Handler p4, int p5, String p6, android.os.Bundle p7) {
        throw new droiduin.NotImplemented("android.content.Context#sendOrderedBroadcast(android.content.Intent,java.lang.String,java.lang.String,android.content.BroadcastReceiver,android.os.Handler,int,java.lang.String,android.os.Bundle)");
    }
    public abstract void sendOrderedBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1, String p2, android.content.BroadcastReceiver p3, android.os.Handler p4, int p5, String p6, android.os.Bundle p7);
    @Deprecated public abstract void sendStickyBroadcast(android.content.Intent p0);
    @Deprecated public void sendStickyBroadcast(android.content.Intent p0, android.os.Bundle p1) {
        throw new droiduin.NotImplemented("android.content.Context#sendStickyBroadcast(android.content.Intent,android.os.Bundle)");
    }
    @Deprecated public abstract void sendStickyBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1);
    @Deprecated public abstract void sendStickyOrderedBroadcast(android.content.Intent p0, android.content.BroadcastReceiver p1, android.os.Handler p2, int p3, String p4, android.os.Bundle p5);
    @Deprecated public abstract void sendStickyOrderedBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1, android.content.BroadcastReceiver p2, android.os.Handler p3, int p4, String p5, android.os.Bundle p6);
    public abstract void setTheme(int p0);
    @Deprecated public abstract void setWallpaper(android.graphics.Bitmap p0) throws java.io.IOException;
    @Deprecated public abstract void setWallpaper(java.io.InputStream p0) throws java.io.IOException;
    public abstract void startActivities(android.content.Intent[] p0);
    public abstract void startActivities(android.content.Intent[] p0, android.os.Bundle p1);
    public abstract void startActivity(android.content.Intent p0);
    public abstract void startActivity(android.content.Intent p0, android.os.Bundle p1);
    public abstract android.content.ComponentName startForegroundService(android.content.Intent p0);
    public abstract boolean startInstrumentation(android.content.ComponentName p0, String p1, android.os.Bundle p2);
    public abstract void startIntentSender(android.content.IntentSender p0, android.content.Intent p1, int p2, int p3, int p4) throws android.content.IntentSender.SendIntentException;
    public abstract void startIntentSender(android.content.IntentSender p0, android.content.Intent p1, int p2, int p3, int p4, android.os.Bundle p5) throws android.content.IntentSender.SendIntentException;
    public abstract android.content.ComponentName startService(android.content.Intent p0);
    public abstract boolean stopService(android.content.Intent p0);
    public abstract void unbindService(android.content.ServiceConnection p0);
    public void unregisterComponentCallbacks(android.content.ComponentCallbacks callback) {
        getApplicationContext().unregisterComponentCallbacks(callback);
    }
    public void unregisterDeviceIdChangeListener(java.util.function.IntConsumer p0) {
        throw new droiduin.NotImplemented("android.content.Context#unregisterDeviceIdChangeListener(java.util.function.IntConsumer)");
    }
    public abstract void unregisterReceiver(android.content.BroadcastReceiver p0);
    public void updateServiceGroup(android.content.ServiceConnection p0, int p1, int p2) {
        throw new droiduin.NotImplemented("android.content.Context#updateServiceGroup(android.content.ServiceConnection,int,int)");
    }
    public static final class BindServiceFlags {
        BindServiceFlags() {
        }
        public static android.content.Context.BindServiceFlags of(long p0) {
            throw new droiduin.NotImplemented("android.content.Context.BindServiceFlags#of(long)");
        }
    }
}
