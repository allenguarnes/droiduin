/*
 * Copyright (C) 2012 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
// Derived from AOSP frameworks/base/core/java/android/app/AppOpsManager.java @ android-15.0.0_r36
// (the op table: op names, their permissions and default modes).
package android.app;

/**
 * The {@code appops} service for the one app in this process, consistent with its permissions
 * ({@code droiduin.app.Permissions}): an op guarded by a granted permission is
 * {@link #MODE_ALLOWED}; one guarded by a permission the app does not hold is
 * {@link #MODE_IGNORED}, or its default mode (usually {@link #MODE_DEFAULT}) for
 * app-op permissions such as usage stats, so apps fall back to their permission check; an op
 * without a permission has its AOSP default mode. {@code android:system_alert_window} ("Display
 * over other apps") is always {@link #MODE_ALLOWED}: on a desktop any window can sit over other
 * apps' windows. For another app, an op of a runtime permission is what droiduin-system
 * says this app may hand it (never the user's own data to an app allowed only stand-in
 * data), anything else {@link #MODE_IGNORED}. Modes change only with
 * the permissions, and mode listeners are kept but never called; noting records nothing.
 * Started ops are counted for {@link #isOpActive} and active listeners.
 */
public class AppOpsManager {
    public static final int MODE_ALLOWED = 0;
    public static final int MODE_DEFAULT = 3;
    public static final int MODE_ERRORED = 2;
    public static final int MODE_FOREGROUND = 4;
    public static final int MODE_IGNORED = 1;
    public static final String OPSTR_ADD_VOICEMAIL = "android:add_voicemail";
    public static final String OPSTR_ANSWER_PHONE_CALLS = "android:answer_phone_calls";
    public static final String OPSTR_BODY_SENSORS = "android:body_sensors";
    public static final String OPSTR_CALL_PHONE = "android:call_phone";
    public static final String OPSTR_CAMERA = "android:camera";
    public static final String OPSTR_COARSE_LOCATION = "android:coarse_location";
    public static final String OPSTR_FINE_LOCATION = "android:fine_location";
    public static final String OPSTR_GET_USAGE_STATS = "android:get_usage_stats";
    public static final String OPSTR_MOCK_LOCATION = "android:mock_location";
    public static final String OPSTR_MONITOR_HIGH_POWER_LOCATION = "android:monitor_location_high_power";
    public static final String OPSTR_MONITOR_LOCATION = "android:monitor_location";
    public static final String OPSTR_PICTURE_IN_PICTURE = "android:picture_in_picture";
    public static final String OPSTR_PROCESS_OUTGOING_CALLS = "android:process_outgoing_calls";
    public static final String OPSTR_READ_CALENDAR = "android:read_calendar";
    public static final String OPSTR_READ_CALL_LOG = "android:read_call_log";
    public static final String OPSTR_READ_CELL_BROADCASTS = "android:read_cell_broadcasts";
    public static final String OPSTR_READ_CONTACTS = "android:read_contacts";
    public static final String OPSTR_READ_EXTERNAL_STORAGE = "android:read_external_storage";
    public static final String OPSTR_READ_PHONE_NUMBERS = "android:read_phone_numbers";
    public static final String OPSTR_READ_PHONE_STATE = "android:read_phone_state";
    public static final String OPSTR_READ_SMS = "android:read_sms";
    public static final String OPSTR_RECEIVE_MMS = "android:receive_mms";
    public static final String OPSTR_RECEIVE_SMS = "android:receive_sms";
    public static final String OPSTR_RECEIVE_WAP_PUSH = "android:receive_wap_push";
    public static final String OPSTR_RECORD_AUDIO = "android:record_audio";
    public static final String OPSTR_SEND_SMS = "android:send_sms";
    public static final String OPSTR_SYSTEM_ALERT_WINDOW = "android:system_alert_window";
    public static final String OPSTR_USE_FINGERPRINT = "android:use_fingerprint";
    public static final String OPSTR_USE_SIP = "android:use_sip";
    public static final String OPSTR_WRITE_CALENDAR = "android:write_calendar";
    public static final String OPSTR_WRITE_CALL_LOG = "android:write_call_log";
    public static final String OPSTR_WRITE_CONTACTS = "android:write_contacts";
    public static final String OPSTR_WRITE_EXTERNAL_STORAGE = "android:write_external_storage";
    public static final String OPSTR_WRITE_SETTINGS = "android:write_settings";
    public static final int OP_NOTED_CALLBACK_FLAG_IGNORE_ASYNC = 1;
    public static final int WATCH_FOREGROUND_CHANGES = 1;

    /** Hidden AOSP op codes, indexes into {@link #INFOS}. */
    @droiduin.Internal
    public static final int OP_NONE = -1;
    @droiduin.Internal
    public static final int OP_COARSE_LOCATION = 0;
    @droiduin.Internal
    public static final int OP_FINE_LOCATION = 1;
    @droiduin.Internal
    public static final int OP_GPS = 2;
    @droiduin.Internal
    public static final int OP_VIBRATE = 3;
    @droiduin.Internal
    public static final int OP_READ_CONTACTS = 4;
    @droiduin.Internal
    public static final int OP_WRITE_CONTACTS = 5;
    @droiduin.Internal
    public static final int OP_READ_CALL_LOG = 6;
    @droiduin.Internal
    public static final int OP_WRITE_CALL_LOG = 7;
    @droiduin.Internal
    public static final int OP_READ_CALENDAR = 8;
    @droiduin.Internal
    public static final int OP_WRITE_CALENDAR = 9;
    @droiduin.Internal
    public static final int OP_WIFI_SCAN = 10;
    @droiduin.Internal
    public static final int OP_POST_NOTIFICATION = 11;
    @droiduin.Internal
    public static final int OP_NEIGHBORING_CELLS = 12;
    @droiduin.Internal
    public static final int OP_CALL_PHONE = 13;
    @droiduin.Internal
    public static final int OP_READ_SMS = 14;
    @droiduin.Internal
    public static final int OP_WRITE_SMS = 15;
    @droiduin.Internal
    public static final int OP_RECEIVE_SMS = 16;
    @droiduin.Internal
    public static final int OP_RECEIVE_EMERGECY_SMS = 17;
    @droiduin.Internal
    public static final int OP_RECEIVE_MMS = 18;
    @droiduin.Internal
    public static final int OP_RECEIVE_WAP_PUSH = 19;
    @droiduin.Internal
    public static final int OP_SEND_SMS = 20;
    @droiduin.Internal
    public static final int OP_READ_ICC_SMS = 21;
    @droiduin.Internal
    public static final int OP_WRITE_ICC_SMS = 22;
    @droiduin.Internal
    public static final int OP_WRITE_SETTINGS = 23;
    @droiduin.Internal
    public static final int OP_SYSTEM_ALERT_WINDOW = 24;
    @droiduin.Internal
    public static final int OP_ACCESS_NOTIFICATIONS = 25;
    @droiduin.Internal
    public static final int OP_CAMERA = 26;
    @droiduin.Internal
    public static final int OP_RECORD_AUDIO = 27;
    @droiduin.Internal
    public static final int OP_PLAY_AUDIO = 28;
    @droiduin.Internal
    public static final int OP_READ_CLIPBOARD = 29;
    @droiduin.Internal
    public static final int OP_WRITE_CLIPBOARD = 30;
    @droiduin.Internal
    public static final int OP_TAKE_MEDIA_BUTTONS = 31;
    @droiduin.Internal
    public static final int OP_TAKE_AUDIO_FOCUS = 32;
    @droiduin.Internal
    public static final int OP_AUDIO_MASTER_VOLUME = 33;
    @droiduin.Internal
    public static final int OP_AUDIO_VOICE_VOLUME = 34;
    @droiduin.Internal
    public static final int OP_AUDIO_RING_VOLUME = 35;
    @droiduin.Internal
    public static final int OP_AUDIO_MEDIA_VOLUME = 36;
    @droiduin.Internal
    public static final int OP_AUDIO_ALARM_VOLUME = 37;
    @droiduin.Internal
    public static final int OP_AUDIO_NOTIFICATION_VOLUME = 38;
    @droiduin.Internal
    public static final int OP_AUDIO_BLUETOOTH_VOLUME = 39;
    @droiduin.Internal
    public static final int OP_WAKE_LOCK = 40;
    @droiduin.Internal
    public static final int OP_MONITOR_LOCATION = 41;
    @droiduin.Internal
    public static final int OP_MONITOR_HIGH_POWER_LOCATION = 42;
    @droiduin.Internal
    public static final int OP_GET_USAGE_STATS = 43;
    @droiduin.Internal
    public static final int OP_MUTE_MICROPHONE = 44;
    @droiduin.Internal
    public static final int OP_TOAST_WINDOW = 45;
    @droiduin.Internal
    public static final int OP_PROJECT_MEDIA = 46;
    @droiduin.Internal
    public static final int OP_ACTIVATE_VPN = 47;
    @droiduin.Internal
    public static final int OP_WRITE_WALLPAPER = 48;
    @droiduin.Internal
    public static final int OP_ASSIST_STRUCTURE = 49;
    @droiduin.Internal
    public static final int OP_ASSIST_SCREENSHOT = 50;
    @droiduin.Internal
    public static final int OP_READ_PHONE_STATE = 51;
    @droiduin.Internal
    public static final int OP_ADD_VOICEMAIL = 52;
    @droiduin.Internal
    public static final int OP_USE_SIP = 53;
    @droiduin.Internal
    public static final int OP_PROCESS_OUTGOING_CALLS = 54;
    @droiduin.Internal
    public static final int OP_USE_FINGERPRINT = 55;
    @droiduin.Internal
    public static final int OP_BODY_SENSORS = 56;
    @droiduin.Internal
    public static final int OP_READ_CELL_BROADCASTS = 57;
    @droiduin.Internal
    public static final int OP_MOCK_LOCATION = 58;
    @droiduin.Internal
    public static final int OP_READ_EXTERNAL_STORAGE = 59;
    @droiduin.Internal
    public static final int OP_WRITE_EXTERNAL_STORAGE = 60;
    @droiduin.Internal
    public static final int OP_TURN_SCREEN_ON = 61;
    @droiduin.Internal
    public static final int OP_GET_ACCOUNTS = 62;
    @droiduin.Internal
    public static final int OP_RUN_IN_BACKGROUND = 63;
    @droiduin.Internal
    public static final int OP_AUDIO_ACCESSIBILITY_VOLUME = 64;
    @droiduin.Internal
    public static final int OP_READ_PHONE_NUMBERS = 65;
    @droiduin.Internal
    public static final int OP_REQUEST_INSTALL_PACKAGES = 66;
    @droiduin.Internal
    public static final int OP_PICTURE_IN_PICTURE = 67;
    @droiduin.Internal
    public static final int OP_INSTANT_APP_START_FOREGROUND = 68;
    @droiduin.Internal
    public static final int OP_ANSWER_PHONE_CALLS = 69;
    @droiduin.Internal
    public static final int OP_RUN_ANY_IN_BACKGROUND = 70;
    @droiduin.Internal
    public static final int OP_CHANGE_WIFI_STATE = 71;
    @droiduin.Internal
    public static final int OP_REQUEST_DELETE_PACKAGES = 72;
    @droiduin.Internal
    public static final int OP_BIND_ACCESSIBILITY_SERVICE = 73;
    @droiduin.Internal
    public static final int OP_ACCEPT_HANDOVER = 74;
    @droiduin.Internal
    public static final int OP_MANAGE_IPSEC_TUNNELS = 75;
    @droiduin.Internal
    public static final int OP_START_FOREGROUND = 76;
    @droiduin.Internal
    public static final int OP_BLUETOOTH_SCAN = 77;
    @droiduin.Internal
    public static final int OP_USE_BIOMETRIC = 78;
    @droiduin.Internal
    public static final int OP_ACTIVITY_RECOGNITION = 79;
    @droiduin.Internal
    public static final int OP_SMS_FINANCIAL_TRANSACTIONS = 80;
    @droiduin.Internal
    public static final int OP_READ_MEDIA_AUDIO = 81;
    @droiduin.Internal
    public static final int OP_WRITE_MEDIA_AUDIO = 82;
    @droiduin.Internal
    public static final int OP_READ_MEDIA_VIDEO = 83;
    @droiduin.Internal
    public static final int OP_WRITE_MEDIA_VIDEO = 84;
    @droiduin.Internal
    public static final int OP_READ_MEDIA_IMAGES = 85;
    @droiduin.Internal
    public static final int OP_WRITE_MEDIA_IMAGES = 86;
    @droiduin.Internal
    public static final int OP_LEGACY_STORAGE = 87;
    @droiduin.Internal
    public static final int OP_ACCESS_ACCESSIBILITY = 88;
    @droiduin.Internal
    public static final int OP_READ_DEVICE_IDENTIFIERS = 89;
    @droiduin.Internal
    public static final int OP_ACCESS_MEDIA_LOCATION = 90;
    @droiduin.Internal
    public static final int OP_QUERY_ALL_PACKAGES = 91;
    @droiduin.Internal
    public static final int OP_MANAGE_EXTERNAL_STORAGE = 92;
    @droiduin.Internal
    public static final int OP_INTERACT_ACROSS_PROFILES = 93;
    @droiduin.Internal
    public static final int OP_ACTIVATE_PLATFORM_VPN = 94;
    @droiduin.Internal
    public static final int OP_LOADER_USAGE_STATS = 95;
    @droiduin.Internal
    public static final int OP_AUTO_REVOKE_PERMISSIONS_IF_UNUSED = 97;
    @droiduin.Internal
    public static final int OP_AUTO_REVOKE_MANAGED_BY_INSTALLER = 98;
    @droiduin.Internal
    public static final int OP_NO_ISOLATED_STORAGE = 99;
    @droiduin.Internal
    public static final int OP_PHONE_CALL_MICROPHONE = 100;
    @droiduin.Internal
    public static final int OP_PHONE_CALL_CAMERA = 101;
    @droiduin.Internal
    public static final int OP_RECORD_AUDIO_HOTWORD = 102;
    @droiduin.Internal
    public static final int OP_MANAGE_ONGOING_CALLS = 103;
    @droiduin.Internal
    public static final int OP_MANAGE_CREDENTIALS = 104;
    @droiduin.Internal
    public static final int OP_USE_ICC_AUTH_WITH_DEVICE_IDENTIFIER = 105;
    @droiduin.Internal
    public static final int OP_RECORD_AUDIO_OUTPUT = 106;
    @droiduin.Internal
    public static final int OP_SCHEDULE_EXACT_ALARM = 107;
    @droiduin.Internal
    public static final int OP_FINE_LOCATION_SOURCE = 108;
    @droiduin.Internal
    public static final int OP_COARSE_LOCATION_SOURCE = 109;
    @droiduin.Internal
    public static final int OP_MANAGE_MEDIA = 110;
    @droiduin.Internal
    public static final int OP_BLUETOOTH_CONNECT = 111;
    @droiduin.Internal
    public static final int OP_UWB_RANGING = 112;
    @droiduin.Internal
    public static final int OP_ACTIVITY_RECOGNITION_SOURCE = 113;
    @droiduin.Internal
    public static final int OP_BLUETOOTH_ADVERTISE = 114;
    @droiduin.Internal
    public static final int OP_RECORD_INCOMING_PHONE_AUDIO = 115;
    @droiduin.Internal
    public static final int OP_NEARBY_WIFI_DEVICES = 116;
    @droiduin.Internal
    public static final int OP_ESTABLISH_VPN_SERVICE = 117;
    @droiduin.Internal
    public static final int OP_ESTABLISH_VPN_MANAGER = 118;
    @droiduin.Internal
    public static final int OP_ACCESS_RESTRICTED_SETTINGS = 119;
    @droiduin.Internal
    public static final int OP_RECEIVE_AMBIENT_TRIGGER_AUDIO = 120;
    @droiduin.Internal
    public static final int OP_RECEIVE_EXPLICIT_USER_INTERACTION_AUDIO = 121;
    @droiduin.Internal
    public static final int OP_RUN_USER_INITIATED_JOBS = 122;
    @droiduin.Internal
    public static final int OP_READ_MEDIA_VISUAL_USER_SELECTED = 123;
    @droiduin.Internal
    public static final int OP_SYSTEM_EXEMPT_FROM_SUSPENSION = 124;
    @droiduin.Internal
    public static final int OP_SYSTEM_EXEMPT_FROM_DISMISSIBLE_NOTIFICATIONS = 125;
    @droiduin.Internal
    public static final int OP_READ_WRITE_HEALTH_DATA = 126;
    @droiduin.Internal
    public static final int OP_FOREGROUND_SERVICE_SPECIAL_USE = 127;
    @droiduin.Internal
    public static final int OP_SYSTEM_EXEMPT_FROM_POWER_RESTRICTIONS = 128;
    @droiduin.Internal
    public static final int OP_SYSTEM_EXEMPT_FROM_HIBERNATION = 129;
    @droiduin.Internal
    public static final int OP_SYSTEM_EXEMPT_FROM_ACTIVITY_BG_START_RESTRICTION = 130;
    @droiduin.Internal
    public static final int OP_CAPTURE_CONSENTLESS_BUGREPORT_ON_USERDEBUG_BUILD = 131;
    @droiduin.Internal
    public static final int OP_DEPRECATED_2 = 132;
    @droiduin.Internal
    public static final int OP_USE_FULL_SCREEN_INTENT = 133;
    @droiduin.Internal
    public static final int OP_CAMERA_SANDBOXED = 134;
    @droiduin.Internal
    public static final int OP_RECORD_AUDIO_SANDBOXED = 135;
    @droiduin.Internal
    public static final int OP_RECEIVE_SANDBOX_TRIGGER_AUDIO = 136;
    @droiduin.Internal
    public static final int OP_DEPRECATED_3 = 137;
    @droiduin.Internal
    public static final int OP_CREATE_ACCESSIBILITY_OVERLAY = 138;
    @droiduin.Internal
    public static final int OP_MEDIA_ROUTING_CONTROL = 139;
    @droiduin.Internal
    public static final int OP_ENABLE_MOBILE_DATA_BY_USER = 140;
    @droiduin.Internal
    public static final int OP_RESERVED_FOR_TESTING = 141;
    @droiduin.Internal
    public static final int OP_RAPID_CLEAR_NOTIFICATIONS_BY_LISTENER = 142;
    @droiduin.Internal
    public static final int OP_READ_SYSTEM_GRAMMATICAL_GENDER = 143;
    @droiduin.Internal
    public static final int OP_DEPRECATED_4 = 144;
    @droiduin.Internal
    public static final int OP_ARCHIVE_ICON_OVERLAY = 145;
    @droiduin.Internal
    public static final int OP_UNARCHIVAL_CONFIRMATION = 146;
    @droiduin.Internal
    public static final int OP_EMERGENCY_LOCATION = 147;
    @droiduin.Internal
    public static final int OP_RECEIVE_SENSITIVE_NOTIFICATIONS = 148;
    @droiduin.Internal
    public static final int OP_READ_HEART_RATE = 149;
    @droiduin.Internal
    public static final int OP_READ_SKIN_TEMPERATURE = 150;
    @droiduin.Internal
    public static final int OP_RANGING = 151;
    @droiduin.Internal
    public static final int OP_READ_OXYGEN_SATURATION = 152;
    @droiduin.Internal
    public static final int OP_WRITE_SYSTEM_PREFERENCES = 153;
    @droiduin.Internal
    public static final int OP_CONTROL_AUDIO = 154;
    @droiduin.Internal
    public static final int OP_CONTROL_AUDIO_PARTIAL = 155;
    @droiduin.Internal
    public static final int _NUM_OP = 156;

    /** Hidden AOSP uid states, most to least important. */
    @droiduin.Internal
    public static final int UID_STATE_PERSISTENT = 100;
    @droiduin.Internal
    public static final int UID_STATE_TOP = 200;
    @droiduin.Internal
    public static final int UID_STATE_FOREGROUND_SERVICE_LOCATION = 300;
    @droiduin.Internal
    public static final int UID_STATE_FOREGROUND_SERVICE = 400;
    @droiduin.Internal
    public static final int UID_STATE_FOREGROUND = 500;
    @droiduin.Internal
    public static final int UID_STATE_MAX_LAST_NON_RESTRICTED = UID_STATE_FOREGROUND;
    @droiduin.Internal
    public static final int UID_STATE_BACKGROUND = 600;
    @droiduin.Internal
    public static final int UID_STATE_CACHED = 700;
    @droiduin.Internal
    public static final int MAX_PRIORITY_UID_STATE = UID_STATE_PERSISTENT;
    @droiduin.Internal
    public static final int MIN_PRIORITY_UID_STATE = UID_STATE_CACHED;

    private static final String[] MODE_NAMES =
            {"allow", "ignore", "deny", "default", "foreground"};

    /** How an op relates to its permission (AOSP's runtime and app-op permission op lists). */
    private static final int OTHER = 0;
    private static final int RUNTIME = 1;
    private static final int APP_OP = 2;

    /**
     * An op (AOSP {@code AppOpInfo}): its code, public and debug names, the op whose mode it
     * follows, its permission (or null), kind and default mode.
     */
    private record Op(int code, String name, String simpleName, int switchCode,
            String permission, int kind, int defaultMode) {
    }

    /** The ops by code (AOSP {@code sAppOpInfos}); deprecated codes have no name. */
    private static final Op[] INFOS = new Op[_NUM_OP];
    /** Op name to op, and runtime/app-op permission to op; filled once by {@link #op}. */
    private static final java.util.HashMap<String, Op> OPS = new java.util.HashMap<>();
    private static final java.util.HashMap<String, Op> PERMISSION_OPS =
            new java.util.HashMap<>();

    private static void op(int code, String name, String simpleName, int switchCode,
            String permission, int kind, int defaultMode) {
        Op op = new Op(code, name, simpleName, switchCode, permission, kind, defaultMode);
        INFOS[code] = op;
        OPS.put(name, op);
        if (kind != OTHER) {
            PERMISSION_OPS.put(permission, op);
        }
    }

    static {
        op(OP_COARSE_LOCATION, "android:coarse_location", "COARSE_LOCATION", OP_COARSE_LOCATION, "android.permission.ACCESS_COARSE_LOCATION", RUNTIME, MODE_ALLOWED);
        op(OP_FINE_LOCATION, "android:fine_location", "FINE_LOCATION", OP_FINE_LOCATION, "android.permission.ACCESS_FINE_LOCATION", RUNTIME, MODE_ALLOWED);
        op(OP_GPS, "android:gps", "GPS", OP_COARSE_LOCATION, null, OTHER, MODE_ALLOWED);
        op(OP_VIBRATE, "android:vibrate", "VIBRATE", OP_VIBRATE, "android.permission.VIBRATE", OTHER, MODE_ALLOWED);
        op(OP_READ_CONTACTS, "android:read_contacts", "READ_CONTACTS", OP_READ_CONTACTS, "android.permission.READ_CONTACTS", RUNTIME, MODE_ALLOWED);
        op(OP_WRITE_CONTACTS, "android:write_contacts", "WRITE_CONTACTS", OP_WRITE_CONTACTS, "android.permission.WRITE_CONTACTS", RUNTIME, MODE_ALLOWED);
        op(OP_READ_CALL_LOG, "android:read_call_log", "READ_CALL_LOG", OP_READ_CALL_LOG, "android.permission.READ_CALL_LOG", RUNTIME, MODE_ALLOWED);
        op(OP_WRITE_CALL_LOG, "android:write_call_log", "WRITE_CALL_LOG", OP_WRITE_CALL_LOG, "android.permission.WRITE_CALL_LOG", RUNTIME, MODE_ALLOWED);
        op(OP_READ_CALENDAR, "android:read_calendar", "READ_CALENDAR", OP_READ_CALENDAR, "android.permission.READ_CALENDAR", RUNTIME, MODE_ALLOWED);
        op(OP_WRITE_CALENDAR, "android:write_calendar", "WRITE_CALENDAR", OP_WRITE_CALENDAR, "android.permission.WRITE_CALENDAR", RUNTIME, MODE_ALLOWED);
        op(OP_WIFI_SCAN, "android:wifi_scan", "WIFI_SCAN", OP_COARSE_LOCATION, "android.permission.ACCESS_WIFI_STATE", OTHER, MODE_ALLOWED);
        op(OP_POST_NOTIFICATION, "android:post_notification", "POST_NOTIFICATION", OP_POST_NOTIFICATION, "android.permission.POST_NOTIFICATIONS", RUNTIME, MODE_ALLOWED);
        op(OP_NEIGHBORING_CELLS, "android:neighboring_cells", "NEIGHBORING_CELLS", OP_COARSE_LOCATION, null, OTHER, MODE_ALLOWED);
        op(OP_CALL_PHONE, "android:call_phone", "CALL_PHONE", OP_CALL_PHONE, "android.permission.CALL_PHONE", RUNTIME, MODE_ALLOWED);
        op(OP_READ_SMS, "android:read_sms", "READ_SMS", OP_READ_SMS, "android.permission.READ_SMS", RUNTIME, MODE_ALLOWED);
        op(OP_WRITE_SMS, "android:write_sms", "WRITE_SMS", OP_WRITE_SMS, null, OTHER, MODE_IGNORED);
        op(OP_RECEIVE_SMS, "android:receive_sms", "RECEIVE_SMS", OP_RECEIVE_SMS, "android.permission.RECEIVE_SMS", RUNTIME, MODE_ALLOWED);
        op(OP_RECEIVE_EMERGECY_SMS, "android:receive_emergency_broadcast", "RECEIVE_EMERGENCY_BROADCAST", OP_RECEIVE_SMS, "android.permission.RECEIVE_EMERGENCY_BROADCAST", OTHER, MODE_ALLOWED);
        op(OP_RECEIVE_MMS, "android:receive_mms", "RECEIVE_MMS", OP_RECEIVE_MMS, "android.permission.RECEIVE_MMS", RUNTIME, MODE_ALLOWED);
        op(OP_RECEIVE_WAP_PUSH, "android:receive_wap_push", "RECEIVE_WAP_PUSH", OP_RECEIVE_WAP_PUSH, "android.permission.RECEIVE_WAP_PUSH", RUNTIME, MODE_ALLOWED);
        op(OP_SEND_SMS, "android:send_sms", "SEND_SMS", OP_SEND_SMS, "android.permission.SEND_SMS", RUNTIME, MODE_ALLOWED);
        op(OP_READ_ICC_SMS, "android:read_icc_sms", "READ_ICC_SMS", OP_READ_SMS, "android.permission.READ_SMS", OTHER, MODE_ALLOWED);
        op(OP_WRITE_ICC_SMS, "android:write_icc_sms", "WRITE_ICC_SMS", OP_WRITE_SMS, null, OTHER, MODE_ALLOWED);
        op(OP_WRITE_SETTINGS, "android:write_settings", "WRITE_SETTINGS", OP_WRITE_SETTINGS, "android.permission.WRITE_SETTINGS", APP_OP, MODE_DEFAULT);
        // Droiduin: "Display over other apps" is always allowed (every desktop window can sit
        // over other apps'), so the op is too, declared or not.
        op(OP_SYSTEM_ALERT_WINDOW, "android:system_alert_window", "SYSTEM_ALERT_WINDOW", OP_SYSTEM_ALERT_WINDOW, "android.permission.SYSTEM_ALERT_WINDOW", APP_OP, MODE_ALLOWED);
        op(OP_ACCESS_NOTIFICATIONS, "android:access_notifications", "ACCESS_NOTIFICATIONS", OP_ACCESS_NOTIFICATIONS, "android.permission.ACCESS_NOTIFICATIONS", APP_OP, MODE_DEFAULT);
        op(OP_CAMERA, "android:camera", "CAMERA", OP_CAMERA, "android.permission.CAMERA", RUNTIME, MODE_ALLOWED);
        op(OP_RECORD_AUDIO, "android:record_audio", "RECORD_AUDIO", OP_RECORD_AUDIO, "android.permission.RECORD_AUDIO", RUNTIME, MODE_ALLOWED);
        op(OP_PLAY_AUDIO, "android:play_audio", "PLAY_AUDIO", OP_PLAY_AUDIO, null, OTHER, MODE_ALLOWED);
        op(OP_READ_CLIPBOARD, "android:read_clipboard", "READ_CLIPBOARD", OP_READ_CLIPBOARD, null, OTHER, MODE_ALLOWED);
        op(OP_WRITE_CLIPBOARD, "android:write_clipboard", "WRITE_CLIPBOARD", OP_WRITE_CLIPBOARD, null, OTHER, MODE_ALLOWED);
        op(OP_TAKE_MEDIA_BUTTONS, "android:take_media_buttons", "TAKE_MEDIA_BUTTONS", OP_TAKE_MEDIA_BUTTONS, null, OTHER, MODE_ALLOWED);
        op(OP_TAKE_AUDIO_FOCUS, "android:take_audio_focus", "TAKE_AUDIO_FOCUS", OP_TAKE_AUDIO_FOCUS, null, OTHER, MODE_ALLOWED);
        op(OP_AUDIO_MASTER_VOLUME, "android:audio_master_volume", "AUDIO_MASTER_VOLUME", OP_AUDIO_MASTER_VOLUME, null, OTHER, MODE_ALLOWED);
        op(OP_AUDIO_VOICE_VOLUME, "android:audio_voice_volume", "AUDIO_VOICE_VOLUME", OP_AUDIO_VOICE_VOLUME, null, OTHER, MODE_ALLOWED);
        op(OP_AUDIO_RING_VOLUME, "android:audio_ring_volume", "AUDIO_RING_VOLUME", OP_AUDIO_RING_VOLUME, null, OTHER, MODE_ALLOWED);
        op(OP_AUDIO_MEDIA_VOLUME, "android:audio_media_volume", "AUDIO_MEDIA_VOLUME", OP_AUDIO_MEDIA_VOLUME, null, OTHER, MODE_ALLOWED);
        op(OP_AUDIO_ALARM_VOLUME, "android:audio_alarm_volume", "AUDIO_ALARM_VOLUME", OP_AUDIO_ALARM_VOLUME, null, OTHER, MODE_ALLOWED);
        op(OP_AUDIO_NOTIFICATION_VOLUME, "android:audio_notification_volume", "AUDIO_NOTIFICATION_VOLUME", OP_AUDIO_NOTIFICATION_VOLUME, null, OTHER, MODE_ALLOWED);
        op(OP_AUDIO_BLUETOOTH_VOLUME, "android:audio_bluetooth_volume", "AUDIO_BLUETOOTH_VOLUME", OP_AUDIO_BLUETOOTH_VOLUME, null, OTHER, MODE_ALLOWED);
        op(OP_WAKE_LOCK, "android:wake_lock", "WAKE_LOCK", OP_WAKE_LOCK, "android.permission.WAKE_LOCK", OTHER, MODE_ALLOWED);
        op(OP_MONITOR_LOCATION, "android:monitor_location", "MONITOR_LOCATION", OP_COARSE_LOCATION, null, OTHER, MODE_ALLOWED);
        op(OP_MONITOR_HIGH_POWER_LOCATION, "android:monitor_location_high_power", "MONITOR_HIGH_POWER_LOCATION", OP_COARSE_LOCATION, null, OTHER, MODE_ALLOWED);
        op(OP_GET_USAGE_STATS, "android:get_usage_stats", "GET_USAGE_STATS", OP_GET_USAGE_STATS, "android.permission.PACKAGE_USAGE_STATS", APP_OP, MODE_DEFAULT);
        op(OP_MUTE_MICROPHONE, "android:mute_microphone", "MUTE_MICROPHONE", OP_MUTE_MICROPHONE, null, OTHER, MODE_ALLOWED);
        op(OP_TOAST_WINDOW, "android:toast_window", "TOAST_WINDOW", OP_TOAST_WINDOW, null, OTHER, MODE_ALLOWED);
        op(OP_PROJECT_MEDIA, "android:project_media", "PROJECT_MEDIA", OP_PROJECT_MEDIA, null, OTHER, MODE_IGNORED);
        op(OP_ACTIVATE_VPN, "android:activate_vpn", "ACTIVATE_VPN", OP_ACTIVATE_VPN, null, OTHER, MODE_IGNORED);
        op(OP_WRITE_WALLPAPER, "android:write_wallpaper", "WRITE_WALLPAPER", OP_WRITE_WALLPAPER, null, OTHER, MODE_ALLOWED);
        op(OP_ASSIST_STRUCTURE, "android:assist_structure", "ASSIST_STRUCTURE", OP_ASSIST_STRUCTURE, null, OTHER, MODE_ALLOWED);
        op(OP_ASSIST_SCREENSHOT, "android:assist_screenshot", "ASSIST_SCREENSHOT", OP_ASSIST_SCREENSHOT, null, OTHER, MODE_ALLOWED);
        op(OP_READ_PHONE_STATE, "android:read_phone_state", "READ_PHONE_STATE", OP_READ_PHONE_STATE, "android.permission.READ_PHONE_STATE", RUNTIME, MODE_ALLOWED);
        op(OP_ADD_VOICEMAIL, "android:add_voicemail", "ADD_VOICEMAIL", OP_ADD_VOICEMAIL, "android.permission.ADD_VOICEMAIL", RUNTIME, MODE_ALLOWED);
        op(OP_USE_SIP, "android:use_sip", "USE_SIP", OP_USE_SIP, "android.permission.USE_SIP", RUNTIME, MODE_ALLOWED);
        op(OP_PROCESS_OUTGOING_CALLS, "android:process_outgoing_calls", "PROCESS_OUTGOING_CALLS", OP_PROCESS_OUTGOING_CALLS, "android.permission.PROCESS_OUTGOING_CALLS", RUNTIME, MODE_ALLOWED);
        op(OP_USE_FINGERPRINT, "android:use_fingerprint", "USE_FINGERPRINT", OP_USE_FINGERPRINT, "android.permission.USE_FINGERPRINT", OTHER, MODE_ALLOWED);
        op(OP_BODY_SENSORS, "android:body_sensors", "BODY_SENSORS", OP_BODY_SENSORS, "android.permission.BODY_SENSORS", RUNTIME, MODE_ALLOWED);
        op(OP_READ_CELL_BROADCASTS, "android:read_cell_broadcasts", "READ_CELL_BROADCASTS", OP_READ_CELL_BROADCASTS, "android.permission.READ_CELL_BROADCASTS", RUNTIME, MODE_ALLOWED);
        op(OP_MOCK_LOCATION, "android:mock_location", "MOCK_LOCATION", OP_MOCK_LOCATION, null, OTHER, MODE_ERRORED);
        op(OP_READ_EXTERNAL_STORAGE, "android:read_external_storage", "READ_EXTERNAL_STORAGE", OP_READ_EXTERNAL_STORAGE, "android.permission.READ_EXTERNAL_STORAGE", RUNTIME, MODE_ALLOWED);
        op(OP_WRITE_EXTERNAL_STORAGE, "android:write_external_storage", "WRITE_EXTERNAL_STORAGE", OP_WRITE_EXTERNAL_STORAGE, "android.permission.WRITE_EXTERNAL_STORAGE", RUNTIME, MODE_ALLOWED);
        op(OP_TURN_SCREEN_ON, "android:turn_screen_on", "TURN_SCREEN_ON", OP_TURN_SCREEN_ON, "android.permission.TURN_SCREEN_ON", APP_OP, MODE_DEFAULT);
        op(OP_GET_ACCOUNTS, "android:get_accounts", "GET_ACCOUNTS", OP_GET_ACCOUNTS, "android.permission.GET_ACCOUNTS", RUNTIME, MODE_ALLOWED);
        op(OP_RUN_IN_BACKGROUND, "android:run_in_background", "RUN_IN_BACKGROUND", OP_RUN_IN_BACKGROUND, null, OTHER, MODE_ALLOWED);
        op(OP_AUDIO_ACCESSIBILITY_VOLUME, "android:audio_accessibility_volume", "AUDIO_ACCESSIBILITY_VOLUME", OP_AUDIO_ACCESSIBILITY_VOLUME, null, OTHER, MODE_ALLOWED);
        op(OP_READ_PHONE_NUMBERS, "android:read_phone_numbers", "READ_PHONE_NUMBERS", OP_READ_PHONE_NUMBERS, "android.permission.READ_PHONE_NUMBERS", RUNTIME, MODE_ALLOWED);
        op(OP_REQUEST_INSTALL_PACKAGES, "android:request_install_packages", "REQUEST_INSTALL_PACKAGES", OP_REQUEST_INSTALL_PACKAGES, "android.permission.REQUEST_INSTALL_PACKAGES", APP_OP, MODE_DEFAULT);
        op(OP_PICTURE_IN_PICTURE, "android:picture_in_picture", "PICTURE_IN_PICTURE", OP_PICTURE_IN_PICTURE, null, OTHER, MODE_ALLOWED);
        op(OP_INSTANT_APP_START_FOREGROUND, "android:instant_app_start_foreground", "INSTANT_APP_START_FOREGROUND", OP_INSTANT_APP_START_FOREGROUND, "android.permission.INSTANT_APP_FOREGROUND_SERVICE", APP_OP, MODE_DEFAULT);
        op(OP_ANSWER_PHONE_CALLS, "android:answer_phone_calls", "ANSWER_PHONE_CALLS", OP_ANSWER_PHONE_CALLS, "android.permission.ANSWER_PHONE_CALLS", RUNTIME, MODE_ALLOWED);
        op(OP_RUN_ANY_IN_BACKGROUND, "android:run_any_in_background", "RUN_ANY_IN_BACKGROUND", OP_RUN_ANY_IN_BACKGROUND, null, OTHER, MODE_ALLOWED);
        op(OP_CHANGE_WIFI_STATE, "android:change_wifi_state", "CHANGE_WIFI_STATE", OP_CHANGE_WIFI_STATE, "android.permission.CHANGE_WIFI_STATE", OTHER, MODE_ALLOWED);
        op(OP_REQUEST_DELETE_PACKAGES, "android:request_delete_packages", "REQUEST_DELETE_PACKAGES", OP_REQUEST_DELETE_PACKAGES, "android.permission.REQUEST_DELETE_PACKAGES", OTHER, MODE_ALLOWED);
        op(OP_BIND_ACCESSIBILITY_SERVICE, "android:bind_accessibility_service", "BIND_ACCESSIBILITY_SERVICE", OP_BIND_ACCESSIBILITY_SERVICE, "android.permission.BIND_ACCESSIBILITY_SERVICE", OTHER, MODE_ALLOWED);
        op(OP_ACCEPT_HANDOVER, "android:accept_handover", "ACCEPT_HANDOVER", OP_ACCEPT_HANDOVER, "android.permission.ACCEPT_HANDOVER", RUNTIME, MODE_ALLOWED);
        op(OP_MANAGE_IPSEC_TUNNELS, "android:manage_ipsec_tunnels", "MANAGE_IPSEC_TUNNELS", OP_MANAGE_IPSEC_TUNNELS, "android.permission.MANAGE_IPSEC_TUNNELS", APP_OP, MODE_ERRORED);
        op(OP_START_FOREGROUND, "android:start_foreground", "START_FOREGROUND", OP_START_FOREGROUND, "android.permission.FOREGROUND_SERVICE", APP_OP, MODE_ALLOWED);
        op(OP_BLUETOOTH_SCAN, "android:bluetooth_scan", "BLUETOOTH_SCAN", OP_BLUETOOTH_SCAN, "android.permission.BLUETOOTH_SCAN", RUNTIME, MODE_ALLOWED);
        op(OP_USE_BIOMETRIC, "android:use_biometric", "USE_BIOMETRIC", OP_USE_BIOMETRIC, "android.permission.USE_BIOMETRIC", OTHER, MODE_ALLOWED);
        op(OP_ACTIVITY_RECOGNITION, "android:activity_recognition", "ACTIVITY_RECOGNITION", OP_ACTIVITY_RECOGNITION, "android.permission.ACTIVITY_RECOGNITION", RUNTIME, MODE_ALLOWED);
        op(OP_SMS_FINANCIAL_TRANSACTIONS, "android:sms_financial_transactions", "SMS_FINANCIAL_TRANSACTIONS", OP_SMS_FINANCIAL_TRANSACTIONS, "android.permission.SMS_FINANCIAL_TRANSACTIONS", APP_OP, MODE_DEFAULT);
        op(OP_READ_MEDIA_AUDIO, "android:read_media_audio", "READ_MEDIA_AUDIO", OP_READ_MEDIA_AUDIO, "android.permission.READ_MEDIA_AUDIO", RUNTIME, MODE_ALLOWED);
        op(OP_WRITE_MEDIA_AUDIO, "android:write_media_audio", "WRITE_MEDIA_AUDIO", OP_WRITE_MEDIA_AUDIO, null, OTHER, MODE_ERRORED);
        op(OP_READ_MEDIA_VIDEO, "android:read_media_video", "READ_MEDIA_VIDEO", OP_READ_MEDIA_VIDEO, "android.permission.READ_MEDIA_VIDEO", RUNTIME, MODE_ALLOWED);
        op(OP_WRITE_MEDIA_VIDEO, "android:write_media_video", "WRITE_MEDIA_VIDEO", OP_WRITE_MEDIA_VIDEO, null, OTHER, MODE_ERRORED);
        op(OP_READ_MEDIA_IMAGES, "android:read_media_images", "READ_MEDIA_IMAGES", OP_READ_MEDIA_IMAGES, "android.permission.READ_MEDIA_IMAGES", RUNTIME, MODE_ALLOWED);
        op(OP_WRITE_MEDIA_IMAGES, "android:write_media_images", "WRITE_MEDIA_IMAGES", OP_WRITE_MEDIA_IMAGES, null, OTHER, MODE_ERRORED);
        op(OP_LEGACY_STORAGE, "android:legacy_storage", "LEGACY_STORAGE", OP_LEGACY_STORAGE, null, OTHER, MODE_DEFAULT);
        op(OP_ACCESS_ACCESSIBILITY, "android:access_accessibility", "ACCESS_ACCESSIBILITY", OP_ACCESS_ACCESSIBILITY, null, OTHER, MODE_ALLOWED);
        op(OP_READ_DEVICE_IDENTIFIERS, "android:read_device_identifiers", "READ_DEVICE_IDENTIFIERS", OP_READ_DEVICE_IDENTIFIERS, null, OTHER, MODE_ERRORED);
        op(OP_ACCESS_MEDIA_LOCATION, "android:access_media_location", "ACCESS_MEDIA_LOCATION", OP_ACCESS_MEDIA_LOCATION, "android.permission.ACCESS_MEDIA_LOCATION", RUNTIME, MODE_ALLOWED);
        op(OP_QUERY_ALL_PACKAGES, "android:query_all_packages", "QUERY_ALL_PACKAGES", OP_QUERY_ALL_PACKAGES, null, OTHER, MODE_DEFAULT);
        op(OP_MANAGE_EXTERNAL_STORAGE, "android:manage_external_storage", "MANAGE_EXTERNAL_STORAGE", OP_MANAGE_EXTERNAL_STORAGE, "android.permission.MANAGE_EXTERNAL_STORAGE", APP_OP, MODE_DEFAULT);
        op(OP_INTERACT_ACROSS_PROFILES, "android:interact_across_profiles", "INTERACT_ACROSS_PROFILES", OP_INTERACT_ACROSS_PROFILES, "android.permission.INTERACT_ACROSS_PROFILES", APP_OP, MODE_DEFAULT);
        op(OP_ACTIVATE_PLATFORM_VPN, "android:activate_platform_vpn", "ACTIVATE_PLATFORM_VPN", OP_ACTIVATE_PLATFORM_VPN, null, OTHER, MODE_IGNORED);
        op(OP_LOADER_USAGE_STATS, "android:loader_usage_stats", "LOADER_USAGE_STATS", OP_LOADER_USAGE_STATS, "android.permission.LOADER_USAGE_STATS", APP_OP, MODE_DEFAULT);
        op(96, "", "", OP_NONE, null, OTHER, MODE_IGNORED);
        op(OP_AUTO_REVOKE_PERMISSIONS_IF_UNUSED, "android:auto_revoke_permissions_if_unused", "AUTO_REVOKE_PERMISSIONS_IF_UNUSED", OP_AUTO_REVOKE_PERMISSIONS_IF_UNUSED, null, OTHER, MODE_DEFAULT);
        op(OP_AUTO_REVOKE_MANAGED_BY_INSTALLER, "android:auto_revoke_managed_by_installer", "AUTO_REVOKE_MANAGED_BY_INSTALLER", OP_AUTO_REVOKE_MANAGED_BY_INSTALLER, null, OTHER, MODE_ALLOWED);
        op(OP_NO_ISOLATED_STORAGE, "android:no_isolated_storage", "NO_ISOLATED_STORAGE", OP_NO_ISOLATED_STORAGE, null, OTHER, MODE_ERRORED);
        op(OP_PHONE_CALL_MICROPHONE, "android:phone_call_microphone", "PHONE_CALL_MICROPHONE", OP_PHONE_CALL_MICROPHONE, null, OTHER, MODE_ALLOWED);
        op(OP_PHONE_CALL_CAMERA, "android:phone_call_camera", "PHONE_CALL_CAMERA", OP_PHONE_CALL_CAMERA, null, OTHER, MODE_ALLOWED);
        op(OP_RECORD_AUDIO_HOTWORD, "android:record_audio_hotword", "RECORD_AUDIO_HOTWORD", OP_RECORD_AUDIO_HOTWORD, null, OTHER, MODE_ALLOWED);
        op(OP_MANAGE_ONGOING_CALLS, "android:manage_ongoing_calls", "MANAGE_ONGOING_CALLS", OP_MANAGE_ONGOING_CALLS, "android.permission.MANAGE_ONGOING_CALLS", APP_OP, MODE_DEFAULT);
        op(OP_MANAGE_CREDENTIALS, "android:manage_credentials", "MANAGE_CREDENTIALS", OP_MANAGE_CREDENTIALS, null, OTHER, MODE_DEFAULT);
        op(OP_USE_ICC_AUTH_WITH_DEVICE_IDENTIFIER, "android:use_icc_auth_with_device_identifier", "USE_ICC_AUTH_WITH_DEVICE_IDENTIFIER", OP_USE_ICC_AUTH_WITH_DEVICE_IDENTIFIER, "android.permission.USE_ICC_AUTH_WITH_DEVICE_IDENTIFIER", APP_OP, MODE_DEFAULT);
        op(OP_RECORD_AUDIO_OUTPUT, "android:record_audio_output", "RECORD_AUDIO_OUTPUT", OP_RECORD_AUDIO_OUTPUT, null, OTHER, MODE_ALLOWED);
        op(OP_SCHEDULE_EXACT_ALARM, "android:schedule_exact_alarm", "SCHEDULE_EXACT_ALARM", OP_SCHEDULE_EXACT_ALARM, "android.permission.SCHEDULE_EXACT_ALARM", APP_OP, MODE_DEFAULT);
        op(OP_FINE_LOCATION_SOURCE, "android:fine_location_source", "FINE_LOCATION_SOURCE", OP_FINE_LOCATION, null, OTHER, MODE_ALLOWED);
        op(OP_COARSE_LOCATION_SOURCE, "android:coarse_location_source", "COARSE_LOCATION_SOURCE", OP_COARSE_LOCATION, null, OTHER, MODE_ALLOWED);
        op(OP_MANAGE_MEDIA, "android:manage_media", "MANAGE_MEDIA", OP_MANAGE_MEDIA, "android.permission.MANAGE_MEDIA", APP_OP, MODE_DEFAULT);
        op(OP_BLUETOOTH_CONNECT, "android:bluetooth_connect", "BLUETOOTH_CONNECT", OP_BLUETOOTH_CONNECT, "android.permission.BLUETOOTH_CONNECT", RUNTIME, MODE_ALLOWED);
        op(OP_UWB_RANGING, "android:uwb_ranging", "UWB_RANGING", OP_UWB_RANGING, "android.permission.UWB_RANGING", RUNTIME, MODE_ALLOWED);
        op(OP_ACTIVITY_RECOGNITION_SOURCE, "android:activity_recognition_source", "ACTIVITY_RECOGNITION_SOURCE", OP_ACTIVITY_RECOGNITION, null, OTHER, MODE_ALLOWED);
        op(OP_BLUETOOTH_ADVERTISE, "android:bluetooth_advertise", "BLUETOOTH_ADVERTISE", OP_BLUETOOTH_ADVERTISE, "android.permission.BLUETOOTH_ADVERTISE", RUNTIME, MODE_ALLOWED);
        op(OP_RECORD_INCOMING_PHONE_AUDIO, "android:record_incoming_phone_audio", "RECORD_INCOMING_PHONE_AUDIO", OP_RECORD_INCOMING_PHONE_AUDIO, null, OTHER, MODE_ALLOWED);
        op(OP_NEARBY_WIFI_DEVICES, "android:nearby_wifi_devices", "NEARBY_WIFI_DEVICES", OP_NEARBY_WIFI_DEVICES, "android.permission.NEARBY_WIFI_DEVICES", RUNTIME, MODE_ALLOWED);
        op(OP_ESTABLISH_VPN_SERVICE, "android:establish_vpn_service", "ESTABLISH_VPN_SERVICE", OP_ESTABLISH_VPN_SERVICE, null, OTHER, MODE_ALLOWED);
        op(OP_ESTABLISH_VPN_MANAGER, "android:establish_vpn_manager", "ESTABLISH_VPN_MANAGER", OP_ESTABLISH_VPN_MANAGER, null, OTHER, MODE_ALLOWED);
        op(OP_ACCESS_RESTRICTED_SETTINGS, "android:access_restricted_settings", "ACCESS_RESTRICTED_SETTINGS", OP_ACCESS_RESTRICTED_SETTINGS, null, OTHER, MODE_ALLOWED);
        op(OP_RECEIVE_AMBIENT_TRIGGER_AUDIO, "android:receive_ambient_trigger_audio", "RECEIVE_SOUNDTRIGGER_AUDIO", OP_RECEIVE_AMBIENT_TRIGGER_AUDIO, null, OTHER, MODE_ALLOWED);
        op(OP_RECEIVE_EXPLICIT_USER_INTERACTION_AUDIO, "android:receive_explicit_user_interaction_audio", "RECEIVE_EXPLICIT_USER_INTERACTION_AUDIO", OP_RECEIVE_EXPLICIT_USER_INTERACTION_AUDIO, null, OTHER, MODE_ALLOWED);
        op(OP_RUN_USER_INITIATED_JOBS, "android:run_user_initiated_jobs", "RUN_USER_INITIATED_JOBS", OP_RUN_USER_INITIATED_JOBS, null, OTHER, MODE_ALLOWED);
        op(OP_READ_MEDIA_VISUAL_USER_SELECTED, "android:read_media_visual_user_selected", "READ_MEDIA_VISUAL_USER_SELECTED", OP_READ_MEDIA_VISUAL_USER_SELECTED, "android.permission.READ_MEDIA_VISUAL_USER_SELECTED", RUNTIME, MODE_ALLOWED);
        op(OP_SYSTEM_EXEMPT_FROM_SUSPENSION, "android:system_exempt_from_suspension", "SYSTEM_EXEMPT_FROM_SUSPENSION", OP_SYSTEM_EXEMPT_FROM_SUSPENSION, null, OTHER, MODE_DEFAULT);
        op(OP_SYSTEM_EXEMPT_FROM_DISMISSIBLE_NOTIFICATIONS, "android:system_exempt_from_dismissible_notifications", "SYSTEM_EXEMPT_FROM_DISMISSIBLE_NOTIFICATIONS", OP_SYSTEM_EXEMPT_FROM_DISMISSIBLE_NOTIFICATIONS, null, OTHER, MODE_DEFAULT);
        op(OP_READ_WRITE_HEALTH_DATA, "android:read_write_health_data", "READ_WRITE_HEALTH_DATA", OP_READ_WRITE_HEALTH_DATA, null, OTHER, MODE_ALLOWED);
        op(OP_FOREGROUND_SERVICE_SPECIAL_USE, "android:foreground_service_special_use", "FOREGROUND_SERVICE_SPECIAL_USE", OP_FOREGROUND_SERVICE_SPECIAL_USE, "android.permission.FOREGROUND_SERVICE_SPECIAL_USE", APP_OP, MODE_DEFAULT);
        op(OP_SYSTEM_EXEMPT_FROM_POWER_RESTRICTIONS, "android:system_exempt_from_power_restrictions", "SYSTEM_EXEMPT_FROM_POWER_RESTRICTIONS", OP_SYSTEM_EXEMPT_FROM_POWER_RESTRICTIONS, null, OTHER, MODE_DEFAULT);
        op(OP_SYSTEM_EXEMPT_FROM_HIBERNATION, "android:system_exempt_from_hibernation", "SYSTEM_EXEMPT_FROM_HIBERNATION", OP_SYSTEM_EXEMPT_FROM_HIBERNATION, null, OTHER, MODE_DEFAULT);
        op(OP_SYSTEM_EXEMPT_FROM_ACTIVITY_BG_START_RESTRICTION, "android:system_exempt_from_activity_bg_start_restriction", "SYSTEM_EXEMPT_FROM_ACTIVITY_BG_START_RESTRICTION", OP_SYSTEM_EXEMPT_FROM_ACTIVITY_BG_START_RESTRICTION, null, OTHER, MODE_DEFAULT);
        op(OP_CAPTURE_CONSENTLESS_BUGREPORT_ON_USERDEBUG_BUILD, "android:capture_consentless_bugreport_on_userdebug_build", "CAPTURE_CONSENTLESS_BUGREPORT_ON_USERDEBUG_BUILD", OP_CAPTURE_CONSENTLESS_BUGREPORT_ON_USERDEBUG_BUILD, "android.permission.CAPTURE_CONSENTLESS_BUGREPORT_ON_USERDEBUG_BUILD", OTHER, MODE_DEFAULT);
        op(OP_DEPRECATED_2, "android:deprecated_2", "DEPRECATED_2", OP_DEPRECATED_2, null, OTHER, MODE_IGNORED);
        op(OP_USE_FULL_SCREEN_INTENT, "android:use_full_screen_intent", "USE_FULL_SCREEN_INTENT", OP_USE_FULL_SCREEN_INTENT, "android.permission.USE_FULL_SCREEN_INTENT", APP_OP, MODE_DEFAULT);
        op(OP_CAMERA_SANDBOXED, "android:camera_sandboxed", "CAMERA_SANDBOXED", OP_CAMERA_SANDBOXED, null, OTHER, MODE_ALLOWED);
        op(OP_RECORD_AUDIO_SANDBOXED, "android:record_audio_sandboxed", "RECORD_AUDIO_SANDBOXED", OP_RECORD_AUDIO_SANDBOXED, null, OTHER, MODE_ALLOWED);
        op(OP_RECEIVE_SANDBOX_TRIGGER_AUDIO, "android:receive_sandbox_trigger_audio", "RECEIVE_SANDBOX_TRIGGER_AUDIO", OP_RECEIVE_SANDBOX_TRIGGER_AUDIO, "android.permission.RECEIVE_SANDBOX_TRIGGER_AUDIO", APP_OP, MODE_DEFAULT);
        op(OP_DEPRECATED_3, "android:deprecated_3", "DEPRECATED_3", OP_DEPRECATED_3, null, OTHER, MODE_IGNORED);
        op(OP_CREATE_ACCESSIBILITY_OVERLAY, "android:create_accessibility_overlay", "CREATE_ACCESSIBILITY_OVERLAY", OP_CREATE_ACCESSIBILITY_OVERLAY, null, OTHER, MODE_ALLOWED);
        op(OP_MEDIA_ROUTING_CONTROL, "android:media_routing_control", "MEDIA_ROUTING_CONTROL", OP_MEDIA_ROUTING_CONTROL, "android.permission.MEDIA_ROUTING_CONTROL", APP_OP, MODE_DEFAULT);
        op(OP_ENABLE_MOBILE_DATA_BY_USER, "android:enable_mobile_data_by_user", "ENABLE_MOBILE_DATA_BY_USER", OP_ENABLE_MOBILE_DATA_BY_USER, null, OTHER, MODE_ALLOWED);
        op(OP_RESERVED_FOR_TESTING, "android:reserved_for_testing", "OP_RESERVED_FOR_TESTING", OP_RESERVED_FOR_TESTING, null, OTHER, MODE_ALLOWED);
        op(OP_RAPID_CLEAR_NOTIFICATIONS_BY_LISTENER, "android:rapid_clear_notifications_by_listener", "RAPID_CLEAR_NOTIFICATIONS_BY_LISTENER", OP_RAPID_CLEAR_NOTIFICATIONS_BY_LISTENER, null, OTHER, MODE_ALLOWED);
        op(OP_READ_SYSTEM_GRAMMATICAL_GENDER, "android:read_system_grammatical_gender", "READ_SYSTEM_GRAMMATICAL_GENDER", OP_READ_SYSTEM_GRAMMATICAL_GENDER, "android.permission.READ_SYSTEM_GRAMMATICAL_GENDER", APP_OP, MODE_DEFAULT);
        op(OP_DEPRECATED_4, "android:deprecated_4", "DEPRECATED_4", OP_DEPRECATED_4, null, OTHER, MODE_IGNORED);
        op(OP_ARCHIVE_ICON_OVERLAY, "android:archive_icon_overlay", "ARCHIVE_ICON_OVERLAY", OP_ARCHIVE_ICON_OVERLAY, null, OTHER, MODE_ALLOWED);
        op(OP_UNARCHIVAL_CONFIRMATION, "android:unarchival_support", "UNARCHIVAL_CONFIRMATION", OP_UNARCHIVAL_CONFIRMATION, null, OTHER, MODE_ALLOWED);
        op(OP_EMERGENCY_LOCATION, "android:emergency_location", "EMERGENCY_LOCATION", OP_EMERGENCY_LOCATION, "android.permission.LOCATION_BYPASS", OTHER, MODE_ALLOWED);
        op(OP_RECEIVE_SENSITIVE_NOTIFICATIONS, "android:receive_sensitive_notifications", "RECEIVE_SENSITIVE_NOTIFICATIONS", OP_RECEIVE_SENSITIVE_NOTIFICATIONS, null, OTHER, MODE_IGNORED);
        op(OP_READ_HEART_RATE, "android:read_heart_rate", "READ_HEART_RATE", OP_READ_HEART_RATE, null, OTHER, MODE_ALLOWED);
        op(OP_READ_SKIN_TEMPERATURE, "android:read_skin_temperature", "READ_SKIN_TEMPERATURE", OP_READ_SKIN_TEMPERATURE, null, OTHER, MODE_ALLOWED);
        op(OP_RANGING, "android:ranging", "RANGING", OP_RANGING, null, OTHER, MODE_ALLOWED);
        op(OP_READ_OXYGEN_SATURATION, "android:read_oxygen_saturation", "READ_OXYGEN_SATURATION", OP_READ_OXYGEN_SATURATION, null, OTHER, MODE_ALLOWED);
        op(OP_WRITE_SYSTEM_PREFERENCES, "android:write_system_preferences", "WRITE_SYSTEM_PREFERENCES", OP_WRITE_SYSTEM_PREFERENCES, null, OTHER, MODE_DEFAULT);
        op(OP_CONTROL_AUDIO, "android:control_audio", "CONTROL_AUDIO", OP_CONTROL_AUDIO, null, OTHER, MODE_FOREGROUND);
        op(OP_CONTROL_AUDIO_PARTIAL, "android:control_audio_partial", "CONTROL_AUDIO_PARTIAL", OP_CONTROL_AUDIO_PARTIAL, null, OTHER, MODE_FOREGROUND);
    }

    private final android.content.Context mContext;
    /** Started ops ("op uid package tag") to their nesting count; guarded by itself. */
    private final java.util.HashMap<String, Integer> mStarted = new java.util.HashMap<>();
    /** Active-op listeners to the ops they watch and their executor; guarded by mStarted. */
    private final java.util.HashMap<OnOpActiveChangedListener, ActiveWatch> mActiveWatches =
            new java.util.HashMap<>();
    /** Mode listeners: kept, never called (modes never change). */
    private final java.util.Set<OnOpChangedListener> mModeWatches =
            java.util.Collections.synchronizedSet(new java.util.HashSet<>());
    private OnOpNotedCallback mNotedCallback;

    private record ActiveWatch(java.util.Set<String> ops, java.util.concurrent.Executor executor) {
    }

    AppOpsManager(android.content.Context context) {
        mContext = context;
    }

    /** The {@code appops} service of {@code context}. */
    @droiduin.Internal
    public static AppOpsManager create(android.content.Context context) {
        return new AppOpsManager(context);
    }

    /** AOSP strOpToOp: the op, or IllegalArgumentException for an unknown name. */
    private static Op op(String name) {
        Op op = OPS.get(name);
        if (op == null) {
            throw new IllegalArgumentException("Unknown operation string: " + name);
        }
        return op;
    }

    /** The mode of {@code op} for {@code uid}/{@code packageName} (null package: any of uid's). */
    private int mode(String opName, int uid, String packageName) {
        Op op = op(opName);
        if (uid != android.os.Process.myUid()
                || (packageName != null && !packageName.equals(mContext.getPackageName()))) {
            return otherMode(op, uid, packageName);
        }
        if (op.permission() == null) {
            return op.defaultMode();
        }
        if (op.kind() == APP_OP) {
            // An app op permission is a signature one the app never holds; the op is the
            // access. Droiduin gives every app that asks the special accesses (all files,
            // exact alarms, overlays, system settings...), except installing packages, which
            // follows the user's "Install other apps" switch (canRequestPackageInstalls).
            if (!droiduin.app.Permissions.requested(op.permission())) {
                return op.defaultMode();
            }
            if (op.code() == OP_REQUEST_INSTALL_PACKAGES) {
                return mContext.getPackageManager().canRequestPackageInstalls()
                        ? MODE_ALLOWED : op.defaultMode();
            }
            return MODE_ALLOWED;
        }
        if (mContext.checkSelfPermission(op.permission())
                == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return MODE_ALLOWED;
        }
        return MODE_IGNORED;
    }

    /**
     * The mode of {@code op} for another app, as an app passing data on checks its clients
     * (microG its location clients, before each delivery): an op of a runtime permission
     * (or one following such an op, as {@code android:monitor_location}) is
     * {@link #MODE_ALLOWED} when this app may hand that app what the permission guards,
     * as droiduin-system answers ({@code AmClient.checkOp}: never the user's own data to an
     * app allowed only stand-in data); anything else {@link #MODE_IGNORED}.
     */
    private static int otherMode(Op op, int uid, String packageName) {
        Op guard = op.kind() == RUNTIME ? op : INFOS[op.switchCode()];
        if (guard == null || guard.kind() != RUNTIME) {
            return MODE_IGNORED;
        }
        return droiduin.app.AmClient.checkOp(guard.permission(), uid, packageName)
                ? MODE_ALLOWED : MODE_IGNORED;
    }

    /** The throwing variants: SecurityException for {@link #MODE_ERRORED}, as AOSP. */
    private int modeOrThrow(String opName, int uid, String packageName) {
        int mode = mode(opName, uid, packageName);
        if (mode == MODE_ERRORED) {
            throw new SecurityException("Operation " + opName + " not allowed for uid " + uid
                    + " package " + packageName);
        }
        return mode;
    }

    public int checkOp(String p0, int p1, String p2) {
        return modeOrThrow(p0, p1, p2);
    }
    public int checkOp(String p0, int p1, String p2, String p3) {
        return modeOrThrow(p0, p1, p2);
    }
    public int checkOpNoThrow(String p0, int p1, String p2, String p3) {
        return mode(p0, p1, p2);
    }
    public int checkOpNoThrow(String p0, int p1, String p2) {
        return mode(p0, p1, p2);
    }
    public int checkOpRawNoThrow(String p0, int p1, String p2, String p3) {
        return mode(p0, p1, p2);
    }
    @Deprecated public void checkPackage(int p0, String p1) {
        if (p0 != android.os.Process.myUid() || !mContext.getPackageName().equals(p1)) {
            throw new SecurityException("Package " + p1 + " does not belong to " + p0);
        }
    }
    @Deprecated public void finishOp(String p0, int p1, String p2) {
        finish(p0, p1, p2, null);
    }
    public void finishOp(String p0, int p1, String p2, String p3) {
        finish(p0, p1, p2, p3);
    }
    public void finishProxyOp(String p0, int p1, String p2, String p3) {
        finish(p0, p1, p2, p3);
    }
    public boolean isOpActive(String p0, int p1, String p2) {
        op(p0);
        synchronized (mStarted) {
            String prefix = p0 + ' ' + p1 + ' ' + p2 + ' ';
            for (String key : mStarted.keySet()) {
                if (key.startsWith(prefix)) {
                    return true;
                }
            }
            return false;
        }
    }
    @Deprecated public int noteOp(String p0, int p1, String p2) {
        return modeOrThrow(p0, p1, p2);
    }
    public int noteOp(String p0, int p1, String p2, String p3, String p4) {
        return modeOrThrow(p0, p1, p2);
    }
    @Deprecated public int noteOpNoThrow(String p0, int p1, String p2) {
        return mode(p0, p1, p2);
    }
    public int noteOpNoThrow(String p0, int p1, String p2, String p3, String p4) {
        return mode(p0, p1, p2);
    }
    @Deprecated public int noteProxyOp(String p0, String p1) {
        return modeOrThrow(p0, android.os.Process.myUid(), p1);
    }
    public int noteProxyOp(String p0, String p1, int p2, String p3, String p4) {
        return modeOrThrow(p0, p2, p1);
    }
    @Deprecated public int noteProxyOpNoThrow(String p0, String p1) {
        return mode(p0, android.os.Process.myUid(), p1);
    }
    @Deprecated public int noteProxyOpNoThrow(String p0, String p1, int p2) {
        return mode(p0, p2, p1);
    }
    public int noteProxyOpNoThrow(String p0, String p1, int p2, String p3, String p4) {
        return mode(p0, p2, p1);
    }
    public static String permissionToOp(String p0) {
        Op op = PERMISSION_OPS.get(p0);
        return op == null ? null : op.name();
    }

    /** AOSP's hidden op-code accessors, which system tools reach (App Manager). */
    @droiduin.Internal
    public static int strOpToOp(String op) {
        return op(op).code();
    }

    @droiduin.Internal
    public static int opToSwitch(int op) {
        return INFOS[op].switchCode();
    }

    @droiduin.Internal
    public static String opToName(int op) {
        if (op == OP_NONE) {
            return "NONE";
        }
        return op < INFOS.length ? INFOS[op].simpleName() : ("Unknown(" + op + ")");
    }

    @droiduin.Internal
    public static String opToPublicName(int op) {
        return INFOS[op].name();
    }

    @droiduin.Internal
    public static String opToPermission(int op) {
        return INFOS[op].permission();
    }

    @droiduin.Internal
    public static String opToPermission(String op) {
        return opToPermission(strOpToOp(op));
    }

    @droiduin.Internal
    public static int permissionToOpCode(String permission) {
        Op op = PERMISSION_OPS.get(permission);
        return op == null ? OP_NONE : op.code();
    }

    @droiduin.Internal
    public static int opToDefaultMode(int op) {
        return INFOS[op].defaultMode();
    }

    @droiduin.Internal
    public static int opToDefaultMode(String appOp) {
        return opToDefaultMode(strOpToOp(appOp));
    }

    @droiduin.Internal
    public static String modeToName(int mode) {
        if (mode >= 0 && mode < MODE_NAMES.length) {
            return MODE_NAMES[mode];
        }
        return "mode=" + mode;
    }
    public void setOnOpNotedCallback(java.util.concurrent.Executor p0, android.app.AppOpsManager.OnOpNotedCallback p1) {
        setOnOpNotedCallback(p0, p1, 0);
    }
    public void setOnOpNotedCallback(java.util.concurrent.Executor p0, android.app.AppOpsManager.OnOpNotedCallback p1, int p2) {
        // AOSP: one callback per process; nothing is ever noted here, so it is never called.
        synchronized (this) {
            if (p1 != null && mNotedCallback != null) {
                throw new IllegalStateException("Another callback is already registered");
            }
            mNotedCallback = p1;
        }
    }
    @Deprecated public int startOp(String p0, int p1, String p2) {
        return start(p0, p1, p2, null, true);
    }
    public int startOp(String p0, int p1, String p2, String p3, String p4) {
        return start(p0, p1, p2, p3, true);
    }
    @Deprecated public int startOpNoThrow(String p0, int p1, String p2) {
        return start(p0, p1, p2, null, false);
    }
    public int startOpNoThrow(String p0, int p1, String p2, String p3, String p4) {
        return start(p0, p1, p2, p3, false);
    }
    public int startProxyOp(String p0, int p1, String p2, String p3, String p4) {
        return start(p0, p1, p2, p3, true);
    }
    public int startProxyOpNoThrow(String p0, int p1, String p2, String p3, String p4) {
        return start(p0, p1, p2, p3, false);
    }
    public void startWatchingActive(String[] p0, java.util.concurrent.Executor p1, android.app.AppOpsManager.OnOpActiveChangedListener p2) {
        java.util.Objects.requireNonNull(p1, "executor");
        java.util.Objects.requireNonNull(p2, "callback");
        for (String name : p0) {
            op(name);
        }
        synchronized (mStarted) {
            mActiveWatches.put(p2, new ActiveWatch(java.util.Set.of(p0), p1));
        }
    }
    public void startWatchingMode(String p0, String p1, android.app.AppOpsManager.OnOpChangedListener p2) {
        startWatchingMode(p0, p1, 0, p2);
    }
    public void startWatchingMode(String p0, String p1, int p2, android.app.AppOpsManager.OnOpChangedListener p3) {
        op(p0);
        mModeWatches.add(p3);
    }
    public void stopWatchingActive(android.app.AppOpsManager.OnOpActiveChangedListener p0) {
        synchronized (mStarted) {
            mActiveWatches.remove(p0);
        }
    }
    public void stopWatchingMode(android.app.AppOpsManager.OnOpChangedListener p0) {
        mModeWatches.remove(p0);
    }
    @Deprecated public int unsafeCheckOp(String p0, int p1, String p2) {
        return modeOrThrow(p0, p1, p2);
    }
    @Deprecated public int unsafeCheckOpNoThrow(String p0, int p1, String p2) {
        return mode(p0, p1, p2);
    }
    @Deprecated public int unsafeCheckOpRaw(String p0, int p1, String p2) {
        return mode(p0, p1, p2);
    }
    @Deprecated public int unsafeCheckOpRawNoThrow(String p0, int p1, String p2) {
        return mode(p0, p1, p2);
    }

    /** startOp: the mode; an allowed op becomes active (nested starts count). */
    private int start(String opName, int uid, String packageName, String tag, boolean thrown) {
        int mode = thrown ? modeOrThrow(opName, uid, packageName) : mode(opName, uid, packageName);
        if (mode != MODE_ALLOWED) {
            return mode;
        }
        synchronized (mStarted) {
            if (mStarted.merge(opName + ' ' + uid + ' ' + packageName + ' ' + tag, 1,
                    Integer::sum) == 1) {
                notifyActive(opName, uid, packageName, true);
            }
        }
        return mode;
    }

    private void finish(String opName, int uid, String packageName, String tag) {
        op(opName);
        String key = opName + ' ' + uid + ' ' + packageName + ' ' + tag;
        synchronized (mStarted) {
            Integer count = mStarted.get(key);
            if (count == null) {
                return;
            }
            if (count > 1) {
                mStarted.put(key, count - 1);
            } else {
                mStarted.remove(key);
                notifyActive(opName, uid, packageName, false);
            }
        }
    }

    /** Tells the active listeners watching {@code opName}; holds mStarted. */
    private void notifyActive(String opName, int uid, String packageName, boolean active) {
        for (java.util.Map.Entry<OnOpActiveChangedListener, ActiveWatch> e
                : mActiveWatches.entrySet()) {
            if (e.getValue().ops().contains(opName)) {
                OnOpActiveChangedListener listener = e.getKey();
                e.getValue().executor().execute(
                        () -> listener.onOpActiveChanged(opName, uid, packageName, active));
            }
        }
    }
    public static interface OnOpActiveChangedListener {
        public void onOpActiveChanged(String p0, int p1, String p2, boolean p3);
        public default void onOpActiveChanged(String p0, int p1, String p2, String p3, int p4, boolean p5, int p6, int p7) {
        }
    }
    public static interface OnOpChangedListener {
        public void onOpChanged(String p0, String p1);
        public default void onOpChanged(String p0, String p1, int p2, String p3) {
        }
    }
    public abstract static class OnOpNotedCallback {
        public OnOpNotedCallback() {
        }
        public abstract void onAsyncNoted(android.app.AsyncNotedAppOp p0);
        public abstract void onNoted(android.app.SyncNotedAppOp p0);
        public abstract void onSelfNoted(android.app.SyncNotedAppOp p0);
    }
}
