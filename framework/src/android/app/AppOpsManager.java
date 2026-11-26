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
 * apps' windows. Another uid or package gets
 * {@link #MODE_IGNORED}, as AOSP does for a package it cannot verify. Modes change only with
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

    /** How an op relates to its permission (AOSP's runtime and app-op permission op lists). */
    private static final int OTHER = 0;
    private static final int RUNTIME = 1;
    private static final int APP_OP = 2;

    /** An op: its permission (or null), kind and default mode. */
    private record Op(String permission, int kind, int defaultMode) {
    }

    /** Op name to op, and runtime/app-op permission to op name; filled once by {@link #op}. */
    private static final java.util.HashMap<String, Op> OPS = new java.util.HashMap<>();
    private static final java.util.HashMap<String, String> PERMISSION_OPS =
            new java.util.HashMap<>();

    private static void op(String name, String permission, int kind, int defaultMode) {
        OPS.put(name, new Op(permission, kind, defaultMode));
        if (kind != OTHER) {
            PERMISSION_OPS.put(permission, name);
        }
    }

    static {
        op("android:coarse_location", "android.permission.ACCESS_COARSE_LOCATION", RUNTIME, MODE_ALLOWED);
        op("android:fine_location", "android.permission.ACCESS_FINE_LOCATION", RUNTIME, MODE_ALLOWED);
        op("android:gps", null, OTHER, MODE_ALLOWED);
        op("android:vibrate", "android.permission.VIBRATE", OTHER, MODE_ALLOWED);
        op("android:read_contacts", "android.permission.READ_CONTACTS", RUNTIME, MODE_ALLOWED);
        op("android:write_contacts", "android.permission.WRITE_CONTACTS", RUNTIME, MODE_ALLOWED);
        op("android:read_call_log", "android.permission.READ_CALL_LOG", RUNTIME, MODE_ALLOWED);
        op("android:write_call_log", "android.permission.WRITE_CALL_LOG", RUNTIME, MODE_ALLOWED);
        op("android:read_calendar", "android.permission.READ_CALENDAR", RUNTIME, MODE_ALLOWED);
        op("android:write_calendar", "android.permission.WRITE_CALENDAR", RUNTIME, MODE_ALLOWED);
        op("android:wifi_scan", "android.permission.ACCESS_WIFI_STATE", OTHER, MODE_ALLOWED);
        op("android:post_notification", "android.permission.POST_NOTIFICATIONS", RUNTIME, MODE_ALLOWED);
        op("android:neighboring_cells", null, OTHER, MODE_ALLOWED);
        op("android:call_phone", "android.permission.CALL_PHONE", RUNTIME, MODE_ALLOWED);
        op("android:read_sms", "android.permission.READ_SMS", RUNTIME, MODE_ALLOWED);
        op("android:write_sms", null, OTHER, MODE_IGNORED);
        op("android:receive_sms", "android.permission.RECEIVE_SMS", RUNTIME, MODE_ALLOWED);
        op("android:receive_emergency_broadcast", "android.permission.RECEIVE_EMERGENCY_BROADCAST", OTHER, MODE_ALLOWED);
        op("android:receive_mms", "android.permission.RECEIVE_MMS", RUNTIME, MODE_ALLOWED);
        op("android:receive_wap_push", "android.permission.RECEIVE_WAP_PUSH", RUNTIME, MODE_ALLOWED);
        op("android:send_sms", "android.permission.SEND_SMS", RUNTIME, MODE_ALLOWED);
        op("android:read_icc_sms", "android.permission.READ_SMS", OTHER, MODE_ALLOWED);
        op("android:write_icc_sms", null, OTHER, MODE_ALLOWED);
        op("android:write_settings", "android.permission.WRITE_SETTINGS", APP_OP, MODE_DEFAULT);
        // Droiduin: "Display over other apps" is always allowed (every desktop window can sit
        // over other apps'), so the op is too, declared or not.
        op("android:system_alert_window", "android.permission.SYSTEM_ALERT_WINDOW", APP_OP, MODE_ALLOWED);
        op("android:access_notifications", "android.permission.ACCESS_NOTIFICATIONS", APP_OP, MODE_DEFAULT);
        op("android:camera", "android.permission.CAMERA", RUNTIME, MODE_ALLOWED);
        op("android:record_audio", "android.permission.RECORD_AUDIO", RUNTIME, MODE_ALLOWED);
        op("android:play_audio", null, OTHER, MODE_ALLOWED);
        op("android:read_clipboard", null, OTHER, MODE_ALLOWED);
        op("android:write_clipboard", null, OTHER, MODE_ALLOWED);
        op("android:take_media_buttons", null, OTHER, MODE_ALLOWED);
        op("android:take_audio_focus", null, OTHER, MODE_ALLOWED);
        op("android:audio_master_volume", null, OTHER, MODE_ALLOWED);
        op("android:audio_voice_volume", null, OTHER, MODE_ALLOWED);
        op("android:audio_ring_volume", null, OTHER, MODE_ALLOWED);
        op("android:audio_media_volume", null, OTHER, MODE_ALLOWED);
        op("android:audio_alarm_volume", null, OTHER, MODE_ALLOWED);
        op("android:audio_notification_volume", null, OTHER, MODE_ALLOWED);
        op("android:audio_bluetooth_volume", null, OTHER, MODE_ALLOWED);
        op("android:wake_lock", "android.permission.WAKE_LOCK", OTHER, MODE_ALLOWED);
        op("android:monitor_location", null, OTHER, MODE_ALLOWED);
        op("android:monitor_location_high_power", null, OTHER, MODE_ALLOWED);
        op("android:get_usage_stats", "android.permission.PACKAGE_USAGE_STATS", APP_OP, MODE_DEFAULT);
        op("android:mute_microphone", null, OTHER, MODE_ALLOWED);
        op("android:toast_window", null, OTHER, MODE_ALLOWED);
        op("android:project_media", null, OTHER, MODE_IGNORED);
        op("android:activate_vpn", null, OTHER, MODE_IGNORED);
        op("android:write_wallpaper", null, OTHER, MODE_ALLOWED);
        op("android:assist_structure", null, OTHER, MODE_ALLOWED);
        op("android:assist_screenshot", null, OTHER, MODE_ALLOWED);
        op("android:read_phone_state", "android.permission.READ_PHONE_STATE", RUNTIME, MODE_ALLOWED);
        op("android:add_voicemail", "android.permission.ADD_VOICEMAIL", RUNTIME, MODE_ALLOWED);
        op("android:use_sip", "android.permission.USE_SIP", RUNTIME, MODE_ALLOWED);
        op("android:process_outgoing_calls", "android.permission.PROCESS_OUTGOING_CALLS", RUNTIME, MODE_ALLOWED);
        op("android:use_fingerprint", "android.permission.USE_FINGERPRINT", OTHER, MODE_ALLOWED);
        op("android:body_sensors", "android.permission.BODY_SENSORS", RUNTIME, MODE_ALLOWED);
        op("android:read_cell_broadcasts", "android.permission.READ_CELL_BROADCASTS", RUNTIME, MODE_ALLOWED);
        op("android:mock_location", null, OTHER, MODE_ERRORED);
        op("android:read_external_storage", "android.permission.READ_EXTERNAL_STORAGE", RUNTIME, MODE_ALLOWED);
        op("android:write_external_storage", "android.permission.WRITE_EXTERNAL_STORAGE", RUNTIME, MODE_ALLOWED);
        op("android:turn_screen_on", "android.permission.TURN_SCREEN_ON", APP_OP, MODE_DEFAULT);
        op("android:get_accounts", "android.permission.GET_ACCOUNTS", RUNTIME, MODE_ALLOWED);
        op("android:run_in_background", null, OTHER, MODE_ALLOWED);
        op("android:audio_accessibility_volume", null, OTHER, MODE_ALLOWED);
        op("android:read_phone_numbers", "android.permission.READ_PHONE_NUMBERS", RUNTIME, MODE_ALLOWED);
        op("android:request_install_packages", "android.permission.REQUEST_INSTALL_PACKAGES", APP_OP, MODE_DEFAULT);
        op("android:picture_in_picture", null, OTHER, MODE_ALLOWED);
        op("android:instant_app_start_foreground", "android.permission.INSTANT_APP_FOREGROUND_SERVICE", APP_OP, MODE_DEFAULT);
        op("android:answer_phone_calls", "android.permission.ANSWER_PHONE_CALLS", RUNTIME, MODE_ALLOWED);
        op("android:run_any_in_background", null, OTHER, MODE_ALLOWED);
        op("android:change_wifi_state", "android.permission.CHANGE_WIFI_STATE", OTHER, MODE_ALLOWED);
        op("android:request_delete_packages", "android.permission.REQUEST_DELETE_PACKAGES", OTHER, MODE_ALLOWED);
        op("android:bind_accessibility_service", "android.permission.BIND_ACCESSIBILITY_SERVICE", OTHER, MODE_ALLOWED);
        op("android:accept_handover", "android.permission.ACCEPT_HANDOVER", RUNTIME, MODE_ALLOWED);
        op("android:manage_ipsec_tunnels", "android.permission.MANAGE_IPSEC_TUNNELS", APP_OP, MODE_ERRORED);
        op("android:start_foreground", "android.permission.FOREGROUND_SERVICE", APP_OP, MODE_ALLOWED);
        op("android:bluetooth_scan", "android.permission.BLUETOOTH_SCAN", RUNTIME, MODE_ALLOWED);
        op("android:use_biometric", "android.permission.USE_BIOMETRIC", OTHER, MODE_ALLOWED);
        op("android:activity_recognition", "android.permission.ACTIVITY_RECOGNITION", RUNTIME, MODE_ALLOWED);
        op("android:sms_financial_transactions", "android.permission.SMS_FINANCIAL_TRANSACTIONS", APP_OP, MODE_DEFAULT);
        op("android:read_media_audio", "android.permission.READ_MEDIA_AUDIO", RUNTIME, MODE_ALLOWED);
        op("android:write_media_audio", null, OTHER, MODE_ERRORED);
        op("android:read_media_video", "android.permission.READ_MEDIA_VIDEO", RUNTIME, MODE_ALLOWED);
        op("android:write_media_video", null, OTHER, MODE_ERRORED);
        op("android:read_media_images", "android.permission.READ_MEDIA_IMAGES", RUNTIME, MODE_ALLOWED);
        op("android:write_media_images", null, OTHER, MODE_ERRORED);
        op("android:legacy_storage", null, OTHER, MODE_DEFAULT);
        op("android:access_accessibility", null, OTHER, MODE_ALLOWED);
        op("android:read_device_identifiers", null, OTHER, MODE_ERRORED);
        op("android:access_media_location", "android.permission.ACCESS_MEDIA_LOCATION", RUNTIME, MODE_ALLOWED);
        op("android:query_all_packages", null, OTHER, MODE_DEFAULT);
        op("android:manage_external_storage", "android.permission.MANAGE_EXTERNAL_STORAGE", APP_OP, MODE_DEFAULT);
        op("android:interact_across_profiles", "android.permission.INTERACT_ACROSS_PROFILES", APP_OP, MODE_DEFAULT);
        op("android:activate_platform_vpn", null, OTHER, MODE_IGNORED);
        op("android:loader_usage_stats", "android.permission.LOADER_USAGE_STATS", APP_OP, MODE_DEFAULT);
        op("android:auto_revoke_permissions_if_unused", null, OTHER, MODE_DEFAULT);
        op("android:auto_revoke_managed_by_installer", null, OTHER, MODE_ALLOWED);
        op("android:no_isolated_storage", null, OTHER, MODE_ERRORED);
        op("android:phone_call_microphone", null, OTHER, MODE_ALLOWED);
        op("android:phone_call_camera", null, OTHER, MODE_ALLOWED);
        op("android:record_audio_hotword", null, OTHER, MODE_ALLOWED);
        op("android:manage_ongoing_calls", "android.permission.MANAGE_ONGOING_CALLS", APP_OP, MODE_DEFAULT);
        op("android:manage_credentials", null, OTHER, MODE_DEFAULT);
        op("android:use_icc_auth_with_device_identifier", "android.permission.USE_ICC_AUTH_WITH_DEVICE_IDENTIFIER", APP_OP, MODE_DEFAULT);
        op("android:record_audio_output", null, OTHER, MODE_ALLOWED);
        op("android:schedule_exact_alarm", "android.permission.SCHEDULE_EXACT_ALARM", APP_OP, MODE_DEFAULT);
        op("android:fine_location_source", null, OTHER, MODE_ALLOWED);
        op("android:coarse_location_source", null, OTHER, MODE_ALLOWED);
        op("android:manage_media", "android.permission.MANAGE_MEDIA", APP_OP, MODE_DEFAULT);
        op("android:bluetooth_connect", "android.permission.BLUETOOTH_CONNECT", RUNTIME, MODE_ALLOWED);
        op("android:uwb_ranging", "android.permission.UWB_RANGING", RUNTIME, MODE_ALLOWED);
        op("android:activity_recognition_source", null, OTHER, MODE_ALLOWED);
        op("android:bluetooth_advertise", "android.permission.BLUETOOTH_ADVERTISE", RUNTIME, MODE_ALLOWED);
        op("android:record_incoming_phone_audio", null, OTHER, MODE_ALLOWED);
        op("android:nearby_wifi_devices", "android.permission.NEARBY_WIFI_DEVICES", RUNTIME, MODE_ALLOWED);
        op("android:establish_vpn_service", null, OTHER, MODE_ALLOWED);
        op("android:establish_vpn_manager", null, OTHER, MODE_ALLOWED);
        op("android:access_restricted_settings", null, OTHER, MODE_ALLOWED);
        op("android:receive_ambient_trigger_audio", null, OTHER, MODE_ALLOWED);
        op("android:receive_explicit_user_interaction_audio", null, OTHER, MODE_DEFAULT);
        op("android:run_user_initiated_jobs", null, OTHER, MODE_ALLOWED);
        op("android:read_media_visual_user_selected", "android.permission.READ_MEDIA_VISUAL_USER_SELECTED", RUNTIME, MODE_ALLOWED);
        op("android:system_exempt_from_suspension", null, OTHER, MODE_DEFAULT);
        op("android:system_exempt_from_dismissible_notifications", null, OTHER, MODE_DEFAULT);
        op("android:read_write_health_data", null, OTHER, MODE_ALLOWED);
        op("android:foreground_service_special_use", "android.permission.FOREGROUND_SERVICE_SPECIAL_USE", APP_OP, MODE_DEFAULT);
        op("android:system_exempt_from_power_restrictions", null, OTHER, MODE_DEFAULT);
        op("android:system_exempt_from_hibernation", null, OTHER, MODE_DEFAULT);
        op("android:system_exempt_from_activity_bg_start_restriction", null, OTHER, MODE_DEFAULT);
        op("android:deprecated_2", null, OTHER, MODE_IGNORED);
        op("android:use_full_screen_intent", "android.permission.USE_FULL_SCREEN_INTENT", APP_OP, MODE_DEFAULT);
        op("android:camera_sandboxed", null, OTHER, MODE_ALLOWED);
        op("android:record_audio_sandboxed", null, OTHER, MODE_ALLOWED);
        op("android:receive_sandbox_trigger_audio", "android.permission.RECEIVE_SANDBOX_TRIGGER_AUDIO", APP_OP, MODE_DEFAULT);
        op("android:deprecated_3", null, OTHER, MODE_IGNORED);
        op("android:create_accessibility_overlay", null, OTHER, MODE_ALLOWED);
        op("android:media_routing_control", "android.permission.MEDIA_ROUTING_CONTROL", APP_OP, MODE_DEFAULT);
        op("android:enable_mobile_data_by_user", null, OTHER, MODE_ALLOWED);
        op("android:reserved_for_testing", null, OTHER, MODE_ALLOWED);
        op("android:rapid_clear_notifications_by_listener", null, OTHER, MODE_ALLOWED);
        op("android:read_system_grammatical_gender", "android.permission.READ_SYSTEM_GRAMMATICAL_GENDER", APP_OP, MODE_DEFAULT);
        op("android:deprecated_4", null, OTHER, MODE_IGNORED);
        op("android:archive_icon_overlay", null, OTHER, MODE_ALLOWED);
        op("android:unarchival_support", null, OTHER, MODE_ALLOWED);
        op("android:emergency_location", "android.permission.LOCATION_BYPASS", OTHER, MODE_ALLOWED);
        op("android:receive_sensitive_notifications", null, OTHER, MODE_IGNORED);
        op("android:read_heart_rate", null, OTHER, MODE_ALLOWED);
        op("android:read_skin_temperature", null, OTHER, MODE_ALLOWED);
        op("android:ranging", null, OTHER, MODE_ALLOWED);
        op("android:read_oxygen_saturation", null, OTHER, MODE_ALLOWED);
        op("android:write_system_preferences", null, OTHER, MODE_DEFAULT);
        op("android:control_audio", null, OTHER, MODE_FOREGROUND);
        op("android:control_audio_partial", null, OTHER, MODE_FOREGROUND);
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
            return MODE_IGNORED;
        }
        if (op.permission() == null) {
            return op.defaultMode();
        }
        if (mContext.checkSelfPermission(op.permission())
                == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return MODE_ALLOWED;
        }
        return op.kind() == APP_OP ? op.defaultMode() : MODE_IGNORED;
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
        return PERMISSION_OPS.get(p0);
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
