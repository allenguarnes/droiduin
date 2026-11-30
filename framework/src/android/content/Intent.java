/*
 * Copyright (C) 2006 The Android Open Source Project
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

// Derived from AOSP frameworks/base/core/java/android/content/Intent.java @ android-15.0.0_r36

package android.content;

/**
 * A description of an operation to perform. Holds action, data, type, package, component,
 * categories, flags, extras (a {@link android.os.Bundle}, kept in process), identifier,
 * selector, clip data and source bounds. Parcels as AOSP does, extras through the Bundle (fields
 * Droiduin lacks left out), and to and from URIs ({@link #toUri}, {@link #parseUri}) as AOSP.
 */
public class Intent implements java.lang.Cloneable, android.os.Parcelable {
    public static final String ACTION_AIRPLANE_MODE_CHANGED = "android.intent.action.AIRPLANE_MODE";
    public static final String ACTION_ALL_APPS = "android.intent.action.ALL_APPS";
    public static final String ACTION_ANSWER = "android.intent.action.ANSWER";
    public static final String ACTION_APPLICATION_LOCALE_CHANGED = "android.intent.action.APPLICATION_LOCALE_CHANGED";
    public static final String ACTION_APPLICATION_PREFERENCES = "android.intent.action.APPLICATION_PREFERENCES";
    public static final String ACTION_APPLICATION_RESTRICTIONS_CHANGED = "android.intent.action.APPLICATION_RESTRICTIONS_CHANGED";
    public static final String ACTION_APP_ERROR = "android.intent.action.APP_ERROR";
    public static final String ACTION_ASSIST = "android.intent.action.ASSIST";
    public static final String ACTION_ATTACH_DATA = "android.intent.action.ATTACH_DATA";
    public static final String ACTION_AUTO_REVOKE_PERMISSIONS = "android.intent.action.AUTO_REVOKE_PERMISSIONS";
    public static final String ACTION_BATTERY_CHANGED = "android.intent.action.BATTERY_CHANGED";
    public static final String ACTION_BATTERY_LOW = "android.intent.action.BATTERY_LOW";
    public static final String ACTION_BATTERY_OKAY = "android.intent.action.BATTERY_OKAY";
    public static final String ACTION_BOOT_COMPLETED = "android.intent.action.BOOT_COMPLETED";
    public static final String ACTION_BUG_REPORT = "android.intent.action.BUG_REPORT";
    public static final String ACTION_CALL = "android.intent.action.CALL";
    public static final String ACTION_CALL_BUTTON = "android.intent.action.CALL_BUTTON";
    public static final String ACTION_CAMERA_BUTTON = "android.intent.action.CAMERA_BUTTON";
    public static final String ACTION_CARRIER_SETUP = "android.intent.action.CARRIER_SETUP";
    public static final String ACTION_CHOOSER = "android.intent.action.CHOOSER";
    @Deprecated public static final String ACTION_CLOSE_SYSTEM_DIALOGS = "android.intent.action.CLOSE_SYSTEM_DIALOGS";
    public static final String ACTION_CONFIGURATION_CHANGED = "android.intent.action.CONFIGURATION_CHANGED";
    public static final String ACTION_CREATE_DOCUMENT = "android.intent.action.CREATE_DOCUMENT";
    public static final String ACTION_CREATE_NOTE = "android.intent.action.CREATE_NOTE";
    public static final String ACTION_CREATE_REMINDER = "android.intent.action.CREATE_REMINDER";
    public static final String ACTION_CREATE_SHORTCUT = "android.intent.action.CREATE_SHORTCUT";
    public static final String ACTION_DATE_CHANGED = "android.intent.action.DATE_CHANGED";
    public static final String ACTION_DEFAULT = "android.intent.action.VIEW";
    public static final String ACTION_DEFINE = "android.intent.action.DEFINE";
    public static final String ACTION_DELETE = "android.intent.action.DELETE";
    @Deprecated public static final String ACTION_DEVICE_STORAGE_LOW = "android.intent.action.DEVICE_STORAGE_LOW";
    @Deprecated public static final String ACTION_DEVICE_STORAGE_OK = "android.intent.action.DEVICE_STORAGE_OK";
    public static final String ACTION_DIAL = "android.intent.action.DIAL";
    public static final String ACTION_DOCK_EVENT = "android.intent.action.DOCK_EVENT";
    public static final String ACTION_DREAMING_STARTED = "android.intent.action.DREAMING_STARTED";
    public static final String ACTION_DREAMING_STOPPED = "android.intent.action.DREAMING_STOPPED";
    public static final String ACTION_EDIT = "android.intent.action.EDIT";
    public static final String ACTION_EXTERNAL_APPLICATIONS_AVAILABLE = "android.intent.action.EXTERNAL_APPLICATIONS_AVAILABLE";
    public static final String ACTION_EXTERNAL_APPLICATIONS_UNAVAILABLE = "android.intent.action.EXTERNAL_APPLICATIONS_UNAVAILABLE";
    public static final String ACTION_FACTORY_TEST = "android.intent.action.FACTORY_TEST";
    public static final String ACTION_GET_CONTENT = "android.intent.action.GET_CONTENT";
    public static final String ACTION_GET_RESTRICTION_ENTRIES = "android.intent.action.GET_RESTRICTION_ENTRIES";
    public static final String ACTION_GTALK_SERVICE_CONNECTED = "android.intent.action.GTALK_CONNECTED";
    public static final String ACTION_GTALK_SERVICE_DISCONNECTED = "android.intent.action.GTALK_DISCONNECTED";
    public static final String ACTION_HEADSET_PLUG = "android.intent.action.HEADSET_PLUG";
    public static final String ACTION_INPUT_METHOD_CHANGED = "android.intent.action.INPUT_METHOD_CHANGED";
    public static final String ACTION_INSERT = "android.intent.action.INSERT";
    public static final String ACTION_INSERT_OR_EDIT = "android.intent.action.INSERT_OR_EDIT";
    public static final String ACTION_INSTALL_FAILURE = "android.intent.action.INSTALL_FAILURE";
    @Deprecated public static final String ACTION_INSTALL_PACKAGE = "android.intent.action.INSTALL_PACKAGE";
    public static final String ACTION_LAUNCH_CAPTURE_CONTENT_ACTIVITY_FOR_NOTE = "android.intent.action.LAUNCH_CAPTURE_CONTENT_ACTIVITY_FOR_NOTE";
    public static final String ACTION_LOCALE_CHANGED = "android.intent.action.LOCALE_CHANGED";
    public static final String ACTION_LOCKED_BOOT_COMPLETED = "android.intent.action.LOCKED_BOOT_COMPLETED";
    public static final String ACTION_MAIN = "android.intent.action.MAIN";
    public static final String ACTION_MANAGED_PROFILE_ADDED = "android.intent.action.MANAGED_PROFILE_ADDED";
    public static final String ACTION_MANAGED_PROFILE_AVAILABLE = "android.intent.action.MANAGED_PROFILE_AVAILABLE";
    public static final String ACTION_MANAGED_PROFILE_REMOVED = "android.intent.action.MANAGED_PROFILE_REMOVED";
    public static final String ACTION_MANAGED_PROFILE_UNAVAILABLE = "android.intent.action.MANAGED_PROFILE_UNAVAILABLE";
    public static final String ACTION_MANAGED_PROFILE_UNLOCKED = "android.intent.action.MANAGED_PROFILE_UNLOCKED";
    public static final String ACTION_MANAGE_NETWORK_USAGE = "android.intent.action.MANAGE_NETWORK_USAGE";
    public static final String ACTION_MANAGE_PACKAGE_STORAGE = "android.intent.action.MANAGE_PACKAGE_STORAGE";
    public static final String ACTION_MANAGE_UNUSED_APPS = "android.intent.action.MANAGE_UNUSED_APPS";
    public static final String ACTION_MEDIA_BAD_REMOVAL = "android.intent.action.MEDIA_BAD_REMOVAL";
    public static final String ACTION_MEDIA_BUTTON = "android.intent.action.MEDIA_BUTTON";
    public static final String ACTION_MEDIA_CHECKING = "android.intent.action.MEDIA_CHECKING";
    public static final String ACTION_MEDIA_EJECT = "android.intent.action.MEDIA_EJECT";
    public static final String ACTION_MEDIA_MOUNTED = "android.intent.action.MEDIA_MOUNTED";
    public static final String ACTION_MEDIA_NOFS = "android.intent.action.MEDIA_NOFS";
    public static final String ACTION_MEDIA_REMOVED = "android.intent.action.MEDIA_REMOVED";
    public static final String ACTION_MEDIA_SCANNER_FINISHED = "android.intent.action.MEDIA_SCANNER_FINISHED";
    @Deprecated public static final String ACTION_MEDIA_SCANNER_SCAN_FILE = "android.intent.action.MEDIA_SCANNER_SCAN_FILE";
    public static final String ACTION_MEDIA_SCANNER_STARTED = "android.intent.action.MEDIA_SCANNER_STARTED";
    public static final String ACTION_MEDIA_SHARED = "android.intent.action.MEDIA_SHARED";
    public static final String ACTION_MEDIA_UNMOUNTABLE = "android.intent.action.MEDIA_UNMOUNTABLE";
    public static final String ACTION_MEDIA_UNMOUNTED = "android.intent.action.MEDIA_UNMOUNTED";
    public static final String ACTION_MY_PACKAGE_REPLACED = "android.intent.action.MY_PACKAGE_REPLACED";
    public static final String ACTION_MY_PACKAGE_SUSPENDED = "android.intent.action.MY_PACKAGE_SUSPENDED";
    public static final String ACTION_MY_PACKAGE_UNSUSPENDED = "android.intent.action.MY_PACKAGE_UNSUSPENDED";
    @Deprecated public static final String ACTION_NEW_OUTGOING_CALL = "android.intent.action.NEW_OUTGOING_CALL";
    public static final String ACTION_OPEN_DOCUMENT = "android.intent.action.OPEN_DOCUMENT";
    public static final String ACTION_OPEN_DOCUMENT_TREE = "android.intent.action.OPEN_DOCUMENT_TREE";
    public static final String ACTION_PACKAGES_SUSPENDED = "android.intent.action.PACKAGES_SUSPENDED";
    public static final String ACTION_PACKAGES_UNSUSPENDED = "android.intent.action.PACKAGES_UNSUSPENDED";
    public static final String ACTION_PACKAGE_ADDED = "android.intent.action.PACKAGE_ADDED";
    public static final String ACTION_PACKAGE_CHANGED = "android.intent.action.PACKAGE_CHANGED";
    public static final String ACTION_PACKAGE_DATA_CLEARED = "android.intent.action.PACKAGE_DATA_CLEARED";
    public static final String ACTION_PACKAGE_FIRST_LAUNCH = "android.intent.action.PACKAGE_FIRST_LAUNCH";
    public static final String ACTION_PACKAGE_FULLY_REMOVED = "android.intent.action.PACKAGE_FULLY_REMOVED";
    @Deprecated public static final String ACTION_PACKAGE_INSTALL = "android.intent.action.PACKAGE_INSTALL";
    public static final String ACTION_PACKAGE_NEEDS_VERIFICATION = "android.intent.action.PACKAGE_NEEDS_VERIFICATION";
    public static final String ACTION_PACKAGE_REMOVED = "android.intent.action.PACKAGE_REMOVED";
    public static final String ACTION_PACKAGE_REPLACED = "android.intent.action.PACKAGE_REPLACED";
    public static final String ACTION_PACKAGE_RESTARTED = "android.intent.action.PACKAGE_RESTARTED";
    public static final String ACTION_PACKAGE_UNSTOPPED = "android.intent.action.PACKAGE_UNSTOPPED";
    public static final String ACTION_PACKAGE_VERIFIED = "android.intent.action.PACKAGE_VERIFIED";
    public static final String ACTION_PASTE = "android.intent.action.PASTE";
    public static final String ACTION_PICK = "android.intent.action.PICK";
    public static final String ACTION_PICK_ACTIVITY = "android.intent.action.PICK_ACTIVITY";
    public static final String ACTION_POWER_CONNECTED = "android.intent.action.ACTION_POWER_CONNECTED";
    public static final String ACTION_POWER_DISCONNECTED = "android.intent.action.ACTION_POWER_DISCONNECTED";
    public static final String ACTION_POWER_USAGE_SUMMARY = "android.intent.action.POWER_USAGE_SUMMARY";
    public static final String ACTION_PROCESS_TEXT = "android.intent.action.PROCESS_TEXT";
    public static final String ACTION_PROFILE_ACCESSIBLE = "android.intent.action.PROFILE_ACCESSIBLE";
    public static final String ACTION_PROFILE_ADDED = "android.intent.action.PROFILE_ADDED";
    public static final String ACTION_PROFILE_AVAILABLE = "android.intent.action.PROFILE_AVAILABLE";
    public static final String ACTION_PROFILE_INACCESSIBLE = "android.intent.action.PROFILE_INACCESSIBLE";
    public static final String ACTION_PROFILE_REMOVED = "android.intent.action.PROFILE_REMOVED";
    public static final String ACTION_PROFILE_UNAVAILABLE = "android.intent.action.PROFILE_UNAVAILABLE";
    public static final String ACTION_PROVIDER_CHANGED = "android.intent.action.PROVIDER_CHANGED";
    public static final String ACTION_QUICK_CLOCK = "android.intent.action.QUICK_CLOCK";
    public static final String ACTION_QUICK_VIEW = "android.intent.action.QUICK_VIEW";
    public static final String ACTION_REBOOT = "android.intent.action.REBOOT";
    public static final String ACTION_RUN = "android.intent.action.RUN";
    public static final String ACTION_SAFETY_CENTER = "android.intent.action.SAFETY_CENTER";
    public static final String ACTION_SCREEN_OFF = "android.intent.action.SCREEN_OFF";
    public static final String ACTION_SCREEN_ON = "android.intent.action.SCREEN_ON";
    public static final String ACTION_SEARCH = "android.intent.action.SEARCH";
    public static final String ACTION_SEARCH_LONG_PRESS = "android.intent.action.SEARCH_LONG_PRESS";
    public static final String ACTION_SEND = "android.intent.action.SEND";
    public static final String ACTION_SENDTO = "android.intent.action.SENDTO";
    public static final String ACTION_SEND_MULTIPLE = "android.intent.action.SEND_MULTIPLE";
    public static final String ACTION_SET_WALLPAPER = "android.intent.action.SET_WALLPAPER";
    public static final String ACTION_SHOW_APP_INFO = "android.intent.action.SHOW_APP_INFO";
    public static final String ACTION_SHOW_WORK_APPS = "android.intent.action.SHOW_WORK_APPS";
    public static final String ACTION_SHUTDOWN = "android.intent.action.ACTION_SHUTDOWN";
    public static final String ACTION_SYNC = "android.intent.action.SYNC";
    public static final String ACTION_SYSTEM_TUTORIAL = "android.intent.action.SYSTEM_TUTORIAL";
    public static final String ACTION_TIMEZONE_CHANGED = "android.intent.action.TIMEZONE_CHANGED";
    public static final String ACTION_TIME_CHANGED = "android.intent.action.TIME_SET";
    public static final String ACTION_TIME_TICK = "android.intent.action.TIME_TICK";
    public static final String ACTION_TRANSLATE = "android.intent.action.TRANSLATE";
    public static final String ACTION_UID_REMOVED = "android.intent.action.UID_REMOVED";
    @Deprecated public static final String ACTION_UMS_CONNECTED = "android.intent.action.UMS_CONNECTED";
    @Deprecated public static final String ACTION_UMS_DISCONNECTED = "android.intent.action.UMS_DISCONNECTED";
    public static final String ACTION_UNARCHIVE_PACKAGE = "android.intent.action.UNARCHIVE_PACKAGE";
    @Deprecated public static final String ACTION_UNINSTALL_PACKAGE = "android.intent.action.UNINSTALL_PACKAGE";
    public static final String ACTION_USER_BACKGROUND = "android.intent.action.USER_BACKGROUND";
    public static final String ACTION_USER_FOREGROUND = "android.intent.action.USER_FOREGROUND";
    public static final String ACTION_USER_INITIALIZE = "android.intent.action.USER_INITIALIZE";
    public static final String ACTION_USER_PRESENT = "android.intent.action.USER_PRESENT";
    public static final String ACTION_USER_UNLOCKED = "android.intent.action.USER_UNLOCKED";
    public static final String ACTION_VIEW = "android.intent.action.VIEW";
    public static final String ACTION_VIEW_LOCUS = "android.intent.action.VIEW_LOCUS";
    public static final String ACTION_VIEW_PERMISSION_USAGE = "android.intent.action.VIEW_PERMISSION_USAGE";
    public static final String ACTION_VIEW_PERMISSION_USAGE_FOR_PERIOD = "android.intent.action.VIEW_PERMISSION_USAGE_FOR_PERIOD";
    public static final String ACTION_VOICE_COMMAND = "android.intent.action.VOICE_COMMAND";
    @Deprecated public static final String ACTION_WALLPAPER_CHANGED = "android.intent.action.WALLPAPER_CHANGED";
    public static final String ACTION_WEB_SEARCH = "android.intent.action.WEB_SEARCH";
    public static final int CAPTURE_CONTENT_FOR_NOTE_BLOCKED_BY_ADMIN = 4;
    public static final int CAPTURE_CONTENT_FOR_NOTE_FAILED = 1;
    public static final int CAPTURE_CONTENT_FOR_NOTE_SUCCESS = 0;
    public static final int CAPTURE_CONTENT_FOR_NOTE_USER_CANCELED = 2;
    public static final int CAPTURE_CONTENT_FOR_NOTE_WINDOW_MODE_UNSUPPORTED = 3;
    public static final String CATEGORY_ACCESSIBILITY_SHORTCUT_TARGET = "android.intent.category.ACCESSIBILITY_SHORTCUT_TARGET";
    public static final String CATEGORY_ALTERNATIVE = "android.intent.category.ALTERNATIVE";
    public static final String CATEGORY_APP_BROWSER = "android.intent.category.APP_BROWSER";
    public static final String CATEGORY_APP_CALCULATOR = "android.intent.category.APP_CALCULATOR";
    public static final String CATEGORY_APP_CALENDAR = "android.intent.category.APP_CALENDAR";
    public static final String CATEGORY_APP_CONTACTS = "android.intent.category.APP_CONTACTS";
    public static final String CATEGORY_APP_EMAIL = "android.intent.category.APP_EMAIL";
    public static final String CATEGORY_APP_FILES = "android.intent.category.APP_FILES";
    public static final String CATEGORY_APP_FITNESS = "android.intent.category.APP_FITNESS";
    public static final String CATEGORY_APP_GALLERY = "android.intent.category.APP_GALLERY";
    public static final String CATEGORY_APP_MAPS = "android.intent.category.APP_MAPS";
    public static final String CATEGORY_APP_MARKET = "android.intent.category.APP_MARKET";
    public static final String CATEGORY_APP_MESSAGING = "android.intent.category.APP_MESSAGING";
    public static final String CATEGORY_APP_MUSIC = "android.intent.category.APP_MUSIC";
    public static final String CATEGORY_APP_WEATHER = "android.intent.category.APP_WEATHER";
    public static final String CATEGORY_BROWSABLE = "android.intent.category.BROWSABLE";
    public static final String CATEGORY_CAR_DOCK = "android.intent.category.CAR_DOCK";
    public static final String CATEGORY_CAR_MODE = "android.intent.category.CAR_MODE";
    public static final String CATEGORY_DEFAULT = "android.intent.category.DEFAULT";
    public static final String CATEGORY_DESK_DOCK = "android.intent.category.DESK_DOCK";
    public static final String CATEGORY_DEVELOPMENT_PREFERENCE = "android.intent.category.DEVELOPMENT_PREFERENCE";
    public static final String CATEGORY_EMBED = "android.intent.category.EMBED";
    public static final String CATEGORY_FRAMEWORK_INSTRUMENTATION_TEST = "android.intent.category.FRAMEWORK_INSTRUMENTATION_TEST";
    public static final String CATEGORY_HE_DESK_DOCK = "android.intent.category.HE_DESK_DOCK";
    public static final String CATEGORY_HOME = "android.intent.category.HOME";
    public static final String CATEGORY_INFO = "android.intent.category.INFO";
    public static final String CATEGORY_LAUNCHER = "android.intent.category.LAUNCHER";
    public static final String CATEGORY_LEANBACK_LAUNCHER = "android.intent.category.LEANBACK_LAUNCHER";
    public static final String CATEGORY_LE_DESK_DOCK = "android.intent.category.LE_DESK_DOCK";
    public static final String CATEGORY_MONKEY = "android.intent.category.MONKEY";
    public static final String CATEGORY_OPENABLE = "android.intent.category.OPENABLE";
    public static final String CATEGORY_PREFERENCE = "android.intent.category.PREFERENCE";
    public static final String CATEGORY_SAMPLE_CODE = "android.intent.category.SAMPLE_CODE";
    public static final String CATEGORY_SECONDARY_HOME = "android.intent.category.SECONDARY_HOME";
    public static final String CATEGORY_SELECTED_ALTERNATIVE = "android.intent.category.SELECTED_ALTERNATIVE";
    public static final String CATEGORY_TAB = "android.intent.category.TAB";
    public static final String CATEGORY_TEST = "android.intent.category.TEST";
    public static final String CATEGORY_TYPED_OPENABLE = "android.intent.category.TYPED_OPENABLE";
    public static final String CATEGORY_UNIT_TEST = "android.intent.category.UNIT_TEST";
    public static final String CATEGORY_VOICE = "android.intent.category.VOICE";
    public static final String CATEGORY_VR_HOME = "android.intent.category.VR_HOME";
    public static final int CHOOSER_CONTENT_TYPE_ALBUM = 1;
    public static final android.os.Parcelable.Creator<android.content.Intent> CREATOR =
            new android.os.Parcelable.Creator<>() {
                @Override
                public Intent createFromParcel(android.os.Parcel in) {
                    Intent intent = new Intent();
                    intent.readFromParcel(in);
                    return intent;
                }
                @Override
                public Intent[] newArray(int size) {
                    return new Intent[size];
                }
            };
    public static final String EXTRA_ALARM_COUNT = "android.intent.extra.ALARM_COUNT";
    public static final String EXTRA_ALLOW_MULTIPLE = "android.intent.extra.ALLOW_MULTIPLE";
    @Deprecated public static final String EXTRA_ALLOW_REPLACE = "android.intent.extra.ALLOW_REPLACE";
    public static final String EXTRA_ALTERNATE_INTENTS = "android.intent.extra.ALTERNATE_INTENTS";
    public static final String EXTRA_ARCHIVAL = "android.intent.extra.ARCHIVAL";
    public static final String EXTRA_ASSIST_CONTEXT = "android.intent.extra.ASSIST_CONTEXT";
    public static final String EXTRA_ASSIST_INPUT_DEVICE_ID = "android.intent.extra.ASSIST_INPUT_DEVICE_ID";
    public static final String EXTRA_ASSIST_INPUT_HINT_KEYBOARD = "android.intent.extra.ASSIST_INPUT_HINT_KEYBOARD";
    public static final String EXTRA_ASSIST_PACKAGE = "android.intent.extra.ASSIST_PACKAGE";
    public static final String EXTRA_ASSIST_UID = "android.intent.extra.ASSIST_UID";
    public static final String EXTRA_ATTRIBUTION_TAGS = "android.intent.extra.ATTRIBUTION_TAGS";
    public static final String EXTRA_AUTO_LAUNCH_SINGLE_CHOICE = "android.intent.extra.AUTO_LAUNCH_SINGLE_CHOICE";
    public static final String EXTRA_BCC = "android.intent.extra.BCC";
    public static final String EXTRA_BUG_REPORT = "android.intent.extra.BUG_REPORT";
    public static final String EXTRA_CAPTURE_CONTENT_FOR_NOTE_STATUS_CODE = "android.intent.extra.CAPTURE_CONTENT_FOR_NOTE_STATUS_CODE";
    public static final String EXTRA_CC = "android.intent.extra.CC";
    @Deprecated public static final String EXTRA_CHANGED_COMPONENT_NAME = "android.intent.extra.changed_component_name";
    public static final String EXTRA_CHANGED_COMPONENT_NAME_LIST = "android.intent.extra.changed_component_name_list";
    public static final String EXTRA_CHANGED_PACKAGE_LIST = "android.intent.extra.changed_package_list";
    public static final String EXTRA_CHANGED_UID_LIST = "android.intent.extra.changed_uid_list";
    public static final String EXTRA_CHOOSER_ADDITIONAL_CONTENT_URI = "android.intent.extra.CHOOSER_ADDITIONAL_CONTENT_URI";
    public static final String EXTRA_CHOOSER_CONTENT_TYPE_HINT = "android.intent.extra.CHOOSER_CONTENT_TYPE_HINT";
    public static final String EXTRA_CHOOSER_CUSTOM_ACTIONS = "android.intent.extra.CHOOSER_CUSTOM_ACTIONS";
    public static final String EXTRA_CHOOSER_FOCUSED_ITEM_POSITION = "android.intent.extra.CHOOSER_FOCUSED_ITEM_POSITION";
    public static final String EXTRA_CHOOSER_MODIFY_SHARE_ACTION = "android.intent.extra.CHOOSER_MODIFY_SHARE_ACTION";
    public static final String EXTRA_CHOOSER_REFINEMENT_INTENT_SENDER = "android.intent.extra.CHOOSER_REFINEMENT_INTENT_SENDER";
    public static final String EXTRA_CHOOSER_RESULT = "android.intent.extra.CHOOSER_RESULT";
    public static final String EXTRA_CHOOSER_RESULT_INTENT_SENDER = "android.intent.extra.CHOOSER_RESULT_INTENT_SENDER";
    public static final String EXTRA_CHOOSER_TARGETS = "android.intent.extra.CHOOSER_TARGETS";
    public static final String EXTRA_CHOSEN_COMPONENT = "android.intent.extra.CHOSEN_COMPONENT";
    public static final String EXTRA_CHOSEN_COMPONENT_INTENT_SENDER = "android.intent.extra.CHOSEN_COMPONENT_INTENT_SENDER";
    public static final String EXTRA_COMPONENT_NAME = "android.intent.extra.COMPONENT_NAME";
    public static final String EXTRA_CONTENT_ANNOTATIONS = "android.intent.extra.CONTENT_ANNOTATIONS";
    public static final String EXTRA_CONTENT_QUERY = "android.intent.extra.CONTENT_QUERY";
    public static final String EXTRA_DATA_REMOVED = "android.intent.extra.DATA_REMOVED";
    public static final String EXTRA_DOCK_STATE = "android.intent.extra.DOCK_STATE";
    public static final int EXTRA_DOCK_STATE_CAR = 2;
    public static final int EXTRA_DOCK_STATE_DESK = 1;
    public static final int EXTRA_DOCK_STATE_HE_DESK = 4;
    public static final int EXTRA_DOCK_STATE_LE_DESK = 3;
    public static final int EXTRA_DOCK_STATE_UNDOCKED = 0;
    public static final String EXTRA_DONT_KILL_APP = "android.intent.extra.DONT_KILL_APP";
    public static final String EXTRA_DURATION_MILLIS = "android.intent.extra.DURATION_MILLIS";
    public static final String EXTRA_EMAIL = "android.intent.extra.EMAIL";
    public static final String EXTRA_END_TIME = "android.intent.extra.END_TIME";
    public static final String EXTRA_EXCLUDE_COMPONENTS = "android.intent.extra.EXCLUDE_COMPONENTS";
    public static final String EXTRA_FROM_STORAGE = "android.intent.extra.FROM_STORAGE";
    public static final String EXTRA_HTML_TEXT = "android.intent.extra.HTML_TEXT";
    public static final String EXTRA_INDEX = "android.intent.extra.INDEX";
    public static final String EXTRA_INITIAL_INTENTS = "android.intent.extra.INITIAL_INTENTS";
    public static final String EXTRA_INSTALLER_PACKAGE_NAME = "android.intent.extra.INSTALLER_PACKAGE_NAME";
    public static final String EXTRA_INTENT = "android.intent.extra.INTENT";
    public static final String EXTRA_KEY_EVENT = "android.intent.extra.KEY_EVENT";
    public static final String EXTRA_LOCALE_LIST = "android.intent.extra.LOCALE_LIST";
    public static final String EXTRA_LOCAL_ONLY = "android.intent.extra.LOCAL_ONLY";
    public static final String EXTRA_LOCUS_ID = "android.intent.extra.LOCUS_ID";
    public static final String EXTRA_METADATA_TEXT = "android.intent.extra.METADATA_TEXT";
    public static final String EXTRA_MIME_TYPES = "android.intent.extra.MIME_TYPES";
    public static final String EXTRA_NOT_UNKNOWN_SOURCE = "android.intent.extra.NOT_UNKNOWN_SOURCE";
    public static final String EXTRA_ORIGINATING_URI = "android.intent.extra.ORIGINATING_URI";
    public static final String EXTRA_PACKAGES = "android.intent.extra.PACKAGES";
    public static final String EXTRA_PACKAGE_NAME = "android.intent.extra.PACKAGE_NAME";
    public static final String EXTRA_PERMISSION_GROUP_NAME = "android.intent.extra.PERMISSION_GROUP_NAME";
    public static final String EXTRA_PHONE_NUMBER = "android.intent.extra.PHONE_NUMBER";
    public static final String EXTRA_PROCESS_TEXT = "android.intent.extra.PROCESS_TEXT";
    public static final String EXTRA_PROCESS_TEXT_READONLY = "android.intent.extra.PROCESS_TEXT_READONLY";
    public static final String EXTRA_QUICK_VIEW_FEATURES = "android.intent.extra.QUICK_VIEW_FEATURES";
    public static final String EXTRA_QUIET_MODE = "android.intent.extra.QUIET_MODE";
    public static final String EXTRA_REFERRER = "android.intent.extra.REFERRER";
    public static final String EXTRA_REFERRER_NAME = "android.intent.extra.REFERRER_NAME";
    public static final String EXTRA_REMOTE_INTENT_TOKEN = "android.intent.extra.remote_intent_token";
    public static final String EXTRA_REPLACEMENT_EXTRAS = "android.intent.extra.REPLACEMENT_EXTRAS";
    public static final String EXTRA_REPLACING = "android.intent.extra.REPLACING";
    public static final String EXTRA_RESTRICTIONS_BUNDLE = "android.intent.extra.restrictions_bundle";
    public static final String EXTRA_RESTRICTIONS_INTENT = "android.intent.extra.restrictions_intent";
    public static final String EXTRA_RESTRICTIONS_LIST = "android.intent.extra.restrictions_list";
    public static final String EXTRA_RESULT_RECEIVER = "android.intent.extra.RESULT_RECEIVER";
    public static final String EXTRA_RETURN_RESULT = "android.intent.extra.RETURN_RESULT";
    @Deprecated public static final String EXTRA_SHORTCUT_ICON = "android.intent.extra.shortcut.ICON";
    @Deprecated public static final String EXTRA_SHORTCUT_ICON_RESOURCE = "android.intent.extra.shortcut.ICON_RESOURCE";
    public static final String EXTRA_SHORTCUT_ID = "android.intent.extra.shortcut.ID";
    @Deprecated public static final String EXTRA_SHORTCUT_INTENT = "android.intent.extra.shortcut.INTENT";
    @Deprecated public static final String EXTRA_SHORTCUT_NAME = "android.intent.extra.shortcut.NAME";
    public static final String EXTRA_SHUTDOWN_USERSPACE_ONLY = "android.intent.extra.SHUTDOWN_USERSPACE_ONLY";
    public static final String EXTRA_SPLIT_NAME = "android.intent.extra.SPLIT_NAME";
    public static final String EXTRA_START_TIME = "android.intent.extra.START_TIME";
    public static final String EXTRA_STREAM = "android.intent.extra.STREAM";
    public static final String EXTRA_SUBJECT = "android.intent.extra.SUBJECT";
    public static final String EXTRA_SUSPENDED_PACKAGE_EXTRAS = "android.intent.extra.SUSPENDED_PACKAGE_EXTRAS";
    public static final String EXTRA_TEMPLATE = "android.intent.extra.TEMPLATE";
    public static final String EXTRA_TEXT = "android.intent.extra.TEXT";
    public static final String EXTRA_TIME = "android.intent.extra.TIME";
    public static final String EXTRA_TIMEZONE = "time-zone";
    public static final String EXTRA_TITLE = "android.intent.extra.TITLE";
    public static final String EXTRA_UID = "android.intent.extra.UID";
    public static final String EXTRA_USER = "android.intent.extra.USER";
    public static final String EXTRA_USER_INITIATED = "android.intent.extra.USER_INITIATED";
    public static final String EXTRA_USE_STYLUS_MODE = "android.intent.extra.USE_STYLUS_MODE";
    public static final int FILL_IN_ACTION = 1;
    public static final int FILL_IN_CATEGORIES = 4;
    public static final int FILL_IN_CLIP_DATA = 128;
    public static final int FILL_IN_COMPONENT = 8;
    public static final int FILL_IN_DATA = 2;
    public static final int FILL_IN_IDENTIFIER = 256;
    public static final int FILL_IN_PACKAGE = 16;
    public static final int FILL_IN_SELECTOR = 64;
    public static final int FILL_IN_SOURCE_BOUNDS = 32;
    public static final int FLAG_ACTIVITY_BROUGHT_TO_FRONT = 4194304;
    public static final int FLAG_ACTIVITY_CLEAR_TASK = 32768;
    public static final int FLAG_ACTIVITY_CLEAR_TOP = 67108864;
    @Deprecated public static final int FLAG_ACTIVITY_CLEAR_WHEN_TASK_RESET = 524288;
    public static final int FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS = 8388608;
    public static final int FLAG_ACTIVITY_FORWARD_RESULT = 33554432;
    public static final int FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY = 1048576;
    public static final int FLAG_ACTIVITY_LAUNCH_ADJACENT = 4096;
    public static final int FLAG_ACTIVITY_MATCH_EXTERNAL = 2048;
    public static final int FLAG_ACTIVITY_MULTIPLE_TASK = 134217728;
    public static final int FLAG_ACTIVITY_NEW_DOCUMENT = 524288;
    public static final int FLAG_ACTIVITY_NEW_TASK = 268435456;
    public static final int FLAG_ACTIVITY_NO_ANIMATION = 65536;
    public static final int FLAG_ACTIVITY_NO_HISTORY = 1073741824;
    public static final int FLAG_ACTIVITY_NO_USER_ACTION = 262144;
    public static final int FLAG_ACTIVITY_PREVIOUS_IS_TOP = 16777216;
    public static final int FLAG_ACTIVITY_REORDER_TO_FRONT = 131072;
    public static final int FLAG_ACTIVITY_REQUIRE_DEFAULT = 512;
    public static final int FLAG_ACTIVITY_REQUIRE_NON_BROWSER = 1024;
    public static final int FLAG_ACTIVITY_RESET_TASK_IF_NEEDED = 2097152;
    public static final int FLAG_ACTIVITY_RETAIN_IN_RECENTS = 8192;
    public static final int FLAG_ACTIVITY_SINGLE_TOP = 536870912;
    public static final int FLAG_ACTIVITY_TASK_ON_HOME = 16384;
    public static final int FLAG_DEBUG_LOG_RESOLUTION = 8;
    public static final int FLAG_DIRECT_BOOT_AUTO = 256;
    public static final int FLAG_EXCLUDE_STOPPED_PACKAGES = 16;
    public static final int FLAG_FROM_BACKGROUND = 4;
    public static final int FLAG_GRANT_PERSISTABLE_URI_PERMISSION = 64;
    public static final int FLAG_GRANT_PREFIX_URI_PERMISSION = 128;
    public static final int FLAG_GRANT_READ_URI_PERMISSION = 1;
    public static final int FLAG_GRANT_WRITE_URI_PERMISSION = 2;
    public static final int FLAG_INCLUDE_STOPPED_PACKAGES = 32;
    /**
     * AOSP's hidden flag: the broadcast also reaches manifest receivers of apps that don't
     * run (no Android 8 limit on implicit broadcasts); CalendarContract's reminders carry it.
     */
    @droiduin.Internal
    public static final int FLAG_RECEIVER_INCLUDE_BACKGROUND = 0x01000000;
    public static final int FLAG_RECEIVER_FOREGROUND = 268435456;
    public static final int FLAG_RECEIVER_NO_ABORT = 134217728;
    public static final int FLAG_RECEIVER_REGISTERED_ONLY = 1073741824;
    public static final int FLAG_RECEIVER_REPLACE_PENDING = 536870912;
    public static final int FLAG_RECEIVER_VISIBLE_TO_INSTANT_APPS = 2097152;
    public static final String METADATA_DOCK_HOME = "android.dock_home";
    public static final int URI_ALLOW_UNSAFE = 4;
    public static final int URI_ANDROID_APP_SCHEME = 2;
    public static final int URI_INTENT_SCHEME = 1;
    public Intent() {
    }
    public Intent(android.content.Intent o) {
        mAction = o.mAction;
        mData = o.mData;
        mType = o.mType;
        mPackage = o.mPackage;
        mComponent = o.mComponent;
        mFlags = o.mFlags;
        mIdentifier = o.mIdentifier;
        mClipData = o.mClipData;
        if (o.mSelector != null) {
            mSelector = new Intent(o.mSelector);
        }
        if (o.mSourceBounds != null) {
            mSourceBounds = new android.graphics.Rect(o.mSourceBounds);
        }
        if (o.mCategories != null) {
            mCategories = new java.util.LinkedHashSet<>(o.mCategories);
        }
        if (o.mExtras != null) {
            mExtras = new android.os.Bundle(o.mExtras);
        }
    }
    public Intent(String action) {
        mAction = action != null ? action.intern() : null;
    }
    public Intent(String action, android.net.Uri uri) {
        mAction = action != null ? action.intern() : null;
        mData = uri;
    }
    public Intent(android.content.Context packageContext, Class<?> cls) {
        mComponent = new ComponentName(packageContext, cls);
    }
    public Intent(String action, android.net.Uri uri, android.content.Context packageContext, Class<?> cls) {
        mAction = action != null ? action.intern() : null;
        mData = uri;
        mComponent = new ComponentName(packageContext, cls);
    }
    public android.content.Intent addCategory(String category) {
        if (mCategories == null) {
            mCategories = new java.util.LinkedHashSet<>();
        }
        mCategories.add(category.intern());
        return this;
    }
    public android.content.Intent addFlags(int flags) {
        mFlags |= flags;
        return this;
    }
    public Object clone() {
        return new Intent(this);
    }
    public android.content.Intent cloneFilter() {
        Intent filter = new Intent(this);
        filter.mExtras = null;
        return filter;
    }
    public static android.content.Intent createChooser(android.content.Intent p0, CharSequence p1) {
        return createChooser(p0, p1, null);
    }
    public static android.content.Intent createChooser(android.content.Intent p0, CharSequence p1, android.content.IntentSender p2) {
        Intent intent = new Intent(ACTION_CHOOSER);
        intent.putExtra(EXTRA_INTENT, p0);
        if (p1 != null) {
            intent.putExtra(EXTRA_TITLE, p1);
        }
        if (p2 != null) {
            intent.putExtra(EXTRA_CHOOSER_RESULT_INTENT_SENDER, p2);
        }
        // Migrate any clip data and flags from target.
        int permFlags = p0.getFlags() & IMMUTABLE_FLAGS;
        if (permFlags != 0) {
            ClipData targetClipData = p0.getClipData();
            if (targetClipData == null && p0.getData() != null) {
                ClipData.Item item = new ClipData.Item(p0.getData());
                String[] mimeTypes;
                if (p0.getType() != null) {
                    mimeTypes = new String[] { p0.getType() };
                } else {
                    mimeTypes = new String[] { };
                }
                targetClipData = new ClipData(null, mimeTypes, item);
            }
            if (targetClipData != null) {
                intent.setClipData(targetClipData);
                intent.addFlags(permFlags);
            }
        }
        return intent;
    }
    public int describeContents() {
        return 0;
    }
    /** AOSP {@code Intent.fillIn} (without the URI-permission and creator-token bookkeeping). */
    public int fillIn(android.content.Intent other, int flags) {
        int changes = 0;
        if (other.mAction != null && (mAction == null || (flags & FILL_IN_ACTION) != 0)) {
            mAction = other.mAction;
            changes |= FILL_IN_ACTION;
        }
        if ((other.mData != null || other.mType != null)
                && ((mData == null && mType == null) || (flags & FILL_IN_DATA) != 0)) {
            mData = other.mData;
            mType = other.mType;
            changes |= FILL_IN_DATA;
        }
        if (other.mIdentifier != null
                && (mIdentifier == null || (flags & FILL_IN_IDENTIFIER) != 0)) {
            mIdentifier = other.mIdentifier;
            changes |= FILL_IN_IDENTIFIER;
        }
        if (other.mCategories != null
                && (mCategories == null || (flags & FILL_IN_CATEGORIES) != 0)) {
            mCategories = new java.util.LinkedHashSet<>(other.mCategories);
            changes |= FILL_IN_CATEGORIES;
        }
        if (other.mPackage != null && (mPackage == null || (flags & FILL_IN_PACKAGE) != 0)
                && mSelector == null) {
            mPackage = other.mPackage;
            changes |= FILL_IN_PACKAGE;
        }
        // The selector and the component are only taken when explicitly allowed, so a sender
        // cannot redirect the intent somewhere its creator did not intend.
        if (other.mSelector != null && (flags & FILL_IN_SELECTOR) != 0 && mPackage == null) {
            mSelector = new Intent(other.mSelector);
            changes |= FILL_IN_SELECTOR;
        }
        if (other.mClipData != null
                && (mClipData == null || (flags & FILL_IN_CLIP_DATA) != 0)) {
            mClipData = other.mClipData;
            changes |= FILL_IN_CLIP_DATA;
        }
        if (other.mComponent != null && (flags & FILL_IN_COMPONENT) != 0) {
            mComponent = other.mComponent;
            changes |= FILL_IN_COMPONENT;
        }
        mFlags |= other.mFlags;
        if (other.mSourceBounds != null
                && (mSourceBounds == null || (flags & FILL_IN_SOURCE_BOUNDS) != 0)) {
            mSourceBounds = new android.graphics.Rect(other.mSourceBounds);
            changes |= FILL_IN_SOURCE_BOUNDS;
        }
        // Extras merge; this intent's own values win.
        if (other.mExtras != null) {
            android.os.Bundle merged = new android.os.Bundle(other.mExtras);
            if (mExtras != null) {
                merged.putAll(mExtras);
            }
            mExtras = merged;
        }
        return changes;
    }
    public boolean filterEquals(android.content.Intent p0) {
        return p0 != null && java.util.Objects.equals(mAction, p0.mAction)
                && java.util.Objects.equals(mData, p0.mData)
                && java.util.Objects.equals(mType, p0.mType)
                && java.util.Objects.equals(mPackage, p0.mPackage)
                && java.util.Objects.equals(mComponent, p0.mComponent)
                && java.util.Objects.equals(mCategories, p0.mCategories);
    }
    public int filterHashCode() {
        return java.util.Objects.hash(mAction, mData, mType, mPackage, mComponent, mCategories);
    }
    public String getAction() {
        return mAction;
    }
    public boolean[] getBooleanArrayExtra(String p0) {
        return mExtras == null ? null : mExtras.getBooleanArray(p0);
    }
    public boolean getBooleanExtra(String name, boolean defaultValue) {
        return mExtras == null ? defaultValue : mExtras.getBoolean(name, defaultValue);
    }
    public android.os.Bundle getBundleExtra(String p0) {
        return mExtras == null ? null : mExtras.getBundle(p0);
    }
    public byte[] getByteArrayExtra(String p0) {
        return mExtras == null ? null : mExtras.getByteArray(p0);
    }
    public byte getByteExtra(String p0, byte p1) {
        return mExtras == null ? p1 : mExtras.getByte(p0, p1);
    }
    public java.util.Set<java.lang.String> getCategories() {
        return mCategories;
    }
    public char[] getCharArrayExtra(String p0) {
        return mExtras == null ? null : mExtras.getCharArray(p0);
    }
    public char getCharExtra(String p0, char p1) {
        return mExtras == null ? p1 : mExtras.getChar(p0, p1);
    }
    public CharSequence[] getCharSequenceArrayExtra(String p0) {
        return mExtras == null ? null : mExtras.getCharSequenceArray(p0);
    }
    public java.util.ArrayList<java.lang.CharSequence> getCharSequenceArrayListExtra(String p0) {
        return mExtras == null ? null : mExtras.getCharSequenceArrayList(p0);
    }
    public CharSequence getCharSequenceExtra(String p0) {
        return mExtras == null ? null : mExtras.getCharSequence(p0);
    }
    public android.content.ClipData getClipData() {
        return mClipData;
    }
    public android.content.ComponentName getComponent() {
        return mComponent;
    }
    public android.net.Uri getData() {
        return mData;
    }
    public String getDataString() {
        return mData != null ? mData.toString() : null;
    }
    public double[] getDoubleArrayExtra(String p0) {
        return mExtras == null ? null : mExtras.getDoubleArray(p0);
    }
    public double getDoubleExtra(String p0, double p1) {
        return mExtras == null ? p1 : mExtras.getDouble(p0, p1);
    }
    public android.os.Bundle getExtras() {
        return mExtras != null ? new android.os.Bundle(mExtras) : null;
    }
    public int getFlags() {
        return mFlags;
    }
    public float[] getFloatArrayExtra(String p0) {
        return mExtras == null ? null : mExtras.getFloatArray(p0);
    }
    public float getFloatExtra(String p0, float p1) {
        return mExtras == null ? p1 : mExtras.getFloat(p0, p1);
    }
    public String getIdentifier() {
        return mIdentifier;
    }
    public int[] getIntArrayExtra(String p0) {
        return mExtras == null ? null : mExtras.getIntArray(p0);
    }
    public int getIntExtra(String name, int defaultValue) {
        return mExtras == null ? defaultValue : mExtras.getInt(name, defaultValue);
    }
    public java.util.ArrayList<java.lang.Integer> getIntegerArrayListExtra(String p0) {
        return mExtras == null ? null : mExtras.getIntegerArrayList(p0);
    }
    @Deprecated public static android.content.Intent getIntent(String p0) throws java.net.URISyntaxException {
        return parseUri(p0, 0);
    }
    public static android.content.Intent getIntentOld(String p0) throws java.net.URISyntaxException {
        return getIntentOld(p0, 0);
    }
    public long[] getLongArrayExtra(String p0) {
        return mExtras == null ? null : mExtras.getLongArray(p0);
    }
    public long getLongExtra(String name, long defaultValue) {
        return mExtras == null ? defaultValue : mExtras.getLong(name, defaultValue);
    }
    public String getPackage() {
        return mPackage;
    }
    @Deprecated public android.os.Parcelable[] getParcelableArrayExtra(String p0) {
        return mExtras == null ? null : mExtras.getParcelableArray(p0);
    }
    public <T> T[] getParcelableArrayExtra(String p0, Class<T> p1) {
        return mExtras == null ? null : mExtras.getParcelableArray(p0, p1);
    }
    @Deprecated public <T extends android.os.Parcelable> java.util.ArrayList<T> getParcelableArrayListExtra(String p0) {
        return mExtras == null ? null : mExtras.getParcelableArrayList(p0);
    }
    public <T> java.util.ArrayList<T> getParcelableArrayListExtra(String p0, Class<? extends T> p1) {
        return mExtras == null ? null : mExtras.getParcelableArrayList(p0, p1);
    }
    @Deprecated public <T extends android.os.Parcelable> T getParcelableExtra(String p0) {
        return mExtras == null ? null : mExtras.getParcelable(p0);
    }
    public <T> T getParcelableExtra(String p0, Class<T> p1) {
        return mExtras == null ? null : mExtras.getParcelable(p0, p1);
    }
    public String getScheme() {
        return mData != null ? mData.getScheme() : null;
    }
    public android.content.Intent getSelector() {
        return mSelector;
    }
    @Deprecated public java.io.Serializable getSerializableExtra(String p0) {
        return mExtras == null ? null : mExtras.getSerializable(p0);
    }
    public <T extends java.io.Serializable> T getSerializableExtra(String p0, Class<T> p1) {
        return mExtras == null ? null : mExtras.getSerializable(p0, p1);
    }
    public short[] getShortArrayExtra(String p0) {
        return mExtras == null ? null : mExtras.getShortArray(p0);
    }
    public short getShortExtra(String p0, short p1) {
        return mExtras == null ? p1 : mExtras.getShort(p0, p1);
    }
    public android.graphics.Rect getSourceBounds() {
        return mSourceBounds;
    }
    public String[] getStringArrayExtra(String p0) {
        return mExtras == null ? null : mExtras.getStringArray(p0);
    }
    public java.util.ArrayList<java.lang.String> getStringArrayListExtra(String p0) {
        return mExtras == null ? null : mExtras.getStringArrayList(p0);
    }
    public String getStringExtra(String p0) {
        return mExtras == null ? null : mExtras.getString(p0);
    }
    public String getType() {
        return mType;
    }
    public boolean hasCategory(String category) {
        return mCategories != null && mCategories.contains(category);
    }
    public boolean hasExtra(String p0) {
        return mExtras != null && mExtras.containsKey(p0);
    }
    public boolean hasFileDescriptors() {
        return mExtras != null && mExtras.hasFileDescriptors();
    }
    public boolean isMismatchingFilter() {
        throw new droiduin.NotImplemented("android.content.Intent#isMismatchingFilter()");
    }
    public static android.content.Intent makeMainActivity(android.content.ComponentName p0) {
        Intent intent = new Intent(ACTION_MAIN);
        intent.setComponent(p0);
        intent.addCategory(CATEGORY_LAUNCHER);
        return intent;
    }
    public static android.content.Intent makeMainSelectorActivity(String p0, String p1) {
        Intent intent = new Intent(ACTION_MAIN);
        intent.addCategory(CATEGORY_LAUNCHER);
        Intent selector = new Intent();
        selector.setAction(p0);
        selector.addCategory(p1);
        intent.setSelector(selector);
        return intent;
    }
    public static android.content.Intent makeRestartActivityTask(android.content.ComponentName p0) {
        Intent intent = makeMainActivity(p0);
        intent.addFlags(FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_CLEAR_TASK);
        return intent;
    }
    public static String normalizeMimeType(String p0) {
        if (p0 == null) {
            return null;
        }
        String type = p0.trim().toLowerCase(java.util.Locale.ROOT);
        final int semicolonIndex = type.indexOf(';');
        if (semicolonIndex != -1) {
            type = type.substring(0, semicolonIndex);
        }
        return type;
    }
    // Derived from AOSP frameworks/base/core/java/android/content/Intent.java @ android-15.0.0_r36
    // (parseIntent), with Resources.parseBundleExtra and XmlUtils.skipCurrentTag inlined.
    private static final int[] INTENT_ATTRS = {
        android.R.attr.action,
        android.R.attr.data,
        android.R.attr.mimeType,
        android.R.attr.identifier,
        android.R.attr.targetPackage,
        android.R.attr.targetClass,
    };

    /** An {@code <intent>} element: attributes, {@code <categories>} and {@code <extra>}. */
    public static android.content.Intent parseIntent(android.content.res.Resources resources, org.xmlpull.v1.XmlPullParser parser, android.util.AttributeSet attrs) throws java.io.IOException, org.xmlpull.v1.XmlPullParserException {
        Intent intent = new Intent();
        android.content.res.TypedArray sa = resources.obtainAttributes(attrs, INTENT_ATTRS);
        intent.setAction(sa.getString(0));
        String data = sa.getString(1);
        String mimeType = sa.getString(2);
        intent.setDataAndType(data != null ? android.net.Uri.parse(data) : null, mimeType);
        intent.setIdentifier(sa.getString(3));
        String packageName = sa.getString(4);
        String className = sa.getString(5);
        if (packageName != null && className != null) {
            intent.setComponent(new ComponentName(packageName, className));
        }
        sa.recycle();

        int outerDepth = parser.getDepth();
        int type;
        while ((type = parser.next()) != org.xmlpull.v1.XmlPullParser.END_DOCUMENT
                && (type != org.xmlpull.v1.XmlPullParser.END_TAG
                        || parser.getDepth() > outerDepth)) {
            if (type == org.xmlpull.v1.XmlPullParser.END_TAG
                    || type == org.xmlpull.v1.XmlPullParser.TEXT) {
                continue;
            }
            String nodeName = parser.getName();
            if (nodeName.equals("categories")) {
                sa = resources.obtainAttributes(attrs, new int[] {android.R.attr.name});
                String cat = sa.getString(0);
                sa.recycle();
                if (cat != null) {
                    intent.addCategory(cat);
                }
            } else if (nodeName.equals("extra")) {
                parseExtra(resources, attrs, intent.extras());
            }
            skipCurrentTag(parser);
        }
        return intent;
    }

    /** AOSP Resources.parseBundleExtra: a string, boolean, integer or float value. */
    private static void parseExtra(android.content.res.Resources resources,
            android.util.AttributeSet attrs, android.os.Bundle outBundle)
            throws org.xmlpull.v1.XmlPullParserException {
        android.content.res.TypedArray sa = resources.obtainAttributes(attrs,
                new int[] {android.R.attr.name, android.R.attr.value});
        try {
            String name = sa.getString(0);
            if (name == null) {
                throw new org.xmlpull.v1.XmlPullParserException("<extra> requires an android:name"
                        + " attribute at " + attrs.getPositionDescription());
            }
            android.util.TypedValue v = sa.peekValue(1);
            if (v == null) {
                throw new org.xmlpull.v1.XmlPullParserException("<extra> requires an"
                        + " android:value or android:resource attribute at "
                        + attrs.getPositionDescription());
            }
            if (v.type == android.util.TypedValue.TYPE_STRING) {
                outBundle.putCharSequence(name, v.coerceToString());
            } else if (v.type == android.util.TypedValue.TYPE_INT_BOOLEAN) {
                outBundle.putBoolean(name, v.data != 0);
            } else if (v.type >= android.util.TypedValue.TYPE_FIRST_INT
                    && v.type <= android.util.TypedValue.TYPE_LAST_INT) {
                outBundle.putInt(name, v.data);
            } else if (v.type == android.util.TypedValue.TYPE_FLOAT) {
                outBundle.putFloat(name, v.getFloat());
            } else {
                throw new org.xmlpull.v1.XmlPullParserException("<extra> only supports string,"
                        + " integer, float, color, and boolean at "
                        + attrs.getPositionDescription());
            }
        } finally {
            sa.recycle();
        }
    }

    /** AOSP XmlUtils.skipCurrentTag: past the end of the element the parser is on. */
    private static void skipCurrentTag(org.xmlpull.v1.XmlPullParser parser)
            throws java.io.IOException, org.xmlpull.v1.XmlPullParserException {
        int outerDepth = parser.getDepth();
        int type;
        while ((type = parser.next()) != org.xmlpull.v1.XmlPullParser.END_DOCUMENT
                && (type != org.xmlpull.v1.XmlPullParser.END_TAG
                        || parser.getDepth() > outerDepth)) {
        }
    }
    public static android.content.Intent parseUri(String p0, int p1) throws java.net.URISyntaxException {
        return parseUriInternal(p0, p1);
    }
    public android.content.Intent putCharSequenceArrayListExtra(String p0, java.util.ArrayList<java.lang.CharSequence> p1) {
        extras().putCharSequenceArrayList(p0, p1);
        return this;
    }
    public android.content.Intent putExtra(String p0, boolean p1) {
        extras().putBoolean(p0, p1);
        return this;
    }
    public android.content.Intent putExtra(String p0, byte p1) {
        extras().putByte(p0, p1);
        return this;
    }
    public android.content.Intent putExtra(String p0, char p1) {
        extras().putChar(p0, p1);
        return this;
    }
    public android.content.Intent putExtra(String p0, short p1) {
        extras().putShort(p0, p1);
        return this;
    }
    public android.content.Intent putExtra(String p0, int p1) {
        extras().putInt(p0, p1);
        return this;
    }
    public android.content.Intent putExtra(String p0, long p1) {
        extras().putLong(p0, p1);
        return this;
    }
    public android.content.Intent putExtra(String p0, float p1) {
        extras().putFloat(p0, p1);
        return this;
    }
    public android.content.Intent putExtra(String p0, double p1) {
        extras().putDouble(p0, p1);
        return this;
    }
    public android.content.Intent putExtra(String p0, String p1) {
        extras().putString(p0, p1);
        return this;
    }
    public android.content.Intent putExtra(String p0, CharSequence p1) {
        extras().putCharSequence(p0, p1);
        return this;
    }
    public android.content.Intent putExtra(String p0, android.os.Parcelable p1) {
        extras().putParcelable(p0, p1);
        return this;
    }
    public android.content.Intent putExtra(String p0, android.os.Parcelable[] p1) {
        extras().putParcelableArray(p0, p1);
        return this;
    }
    public android.content.Intent putExtra(String p0, java.io.Serializable p1) {
        extras().putSerializable(p0, p1);
        return this;
    }
    public android.content.Intent putExtra(String p0, boolean[] p1) {
        extras().putBooleanArray(p0, p1);
        return this;
    }
    public android.content.Intent putExtra(String p0, byte[] p1) {
        extras().putByteArray(p0, p1);
        return this;
    }
    public android.content.Intent putExtra(String p0, short[] p1) {
        extras().putShortArray(p0, p1);
        return this;
    }
    public android.content.Intent putExtra(String p0, char[] p1) {
        extras().putCharArray(p0, p1);
        return this;
    }
    public android.content.Intent putExtra(String p0, int[] p1) {
        extras().putIntArray(p0, p1);
        return this;
    }
    public android.content.Intent putExtra(String p0, long[] p1) {
        extras().putLongArray(p0, p1);
        return this;
    }
    public android.content.Intent putExtra(String p0, float[] p1) {
        extras().putFloatArray(p0, p1);
        return this;
    }
    public android.content.Intent putExtra(String p0, double[] p1) {
        extras().putDoubleArray(p0, p1);
        return this;
    }
    public android.content.Intent putExtra(String p0, String[] p1) {
        extras().putStringArray(p0, p1);
        return this;
    }
    public android.content.Intent putExtra(String p0, CharSequence[] p1) {
        extras().putCharSequenceArray(p0, p1);
        return this;
    }
    public android.content.Intent putExtra(String p0, android.os.Bundle p1) {
        extras().putBundle(p0, p1);
        return this;
    }
    public android.content.Intent putExtras(android.content.Intent p0) {
        if (p0.mExtras != null) {
            extras().putAll(p0.mExtras);
        }
        return this;
    }
    public android.content.Intent putExtras(android.os.Bundle p0) {
        extras().putAll(p0);
        return this;
    }
    public android.content.Intent putIntegerArrayListExtra(String p0, java.util.ArrayList<java.lang.Integer> p1) {
        extras().putIntegerArrayList(p0, p1);
        return this;
    }
    public android.content.Intent putParcelableArrayListExtra(String p0, java.util.ArrayList<? extends android.os.Parcelable> p1) {
        extras().putParcelableArrayList(p0, p1);
        return this;
    }
    public android.content.Intent putStringArrayListExtra(String p0, java.util.ArrayList<java.lang.String> p1) {
        extras().putStringArrayList(p0, p1);
        return this;
    }
    /** AOSP {@code Intent.readFromParcel}, for the fields Droiduin has. */
    public void readFromParcel(android.os.Parcel p0) {
        mAction = p0.readString();
        mData = android.net.Uri.CREATOR.createFromParcel(p0);
        mType = p0.readString();
        mIdentifier = p0.readString();
        mFlags = p0.readInt();
        mPackage = p0.readString();
        mComponent = ComponentName.readFromParcel(p0);
        mSourceBounds = p0.readInt() != 0
                ? android.graphics.Rect.CREATOR.createFromParcel(p0) : null;
        int n = p0.readInt();
        mCategories = null;
        if (n > 0) {
            mCategories = new java.util.LinkedHashSet<>();
            for (int i = 0; i < n; i++) {
                mCategories.add(p0.readString());
            }
        }
        mSelector = p0.readInt() != 0 ? CREATOR.createFromParcel(p0) : null;
        mClipData = p0.readInt() != 0 ? ClipData.CREATOR.createFromParcel(p0) : null;
        mExtras = p0.readBundle();
    }
    public void removeCategory(String category) {
        if (mCategories != null) {
            mCategories.remove(category);
            if (mCategories.isEmpty()) {
                mCategories = null;
            }
        }
    }
    public void removeExtra(String p0) {
        if (mExtras != null) {
            mExtras.remove(p0);
            if (mExtras.isEmpty()) {
                mExtras = null;
            }
        }
    }
    public void removeFlags(int flags) {
        mFlags &= ~flags;
    }
    public void removeLaunchSecurityProtection() {
        throw new droiduin.NotImplemented("android.content.Intent#removeLaunchSecurityProtection()");
    }
    public android.content.Intent replaceExtras(android.content.Intent p0) {
        mExtras = p0.mExtras != null ? new android.os.Bundle(p0.mExtras) : null;
        return this;
    }
    public android.content.Intent replaceExtras(android.os.Bundle p0) {
        mExtras = p0 != null ? new android.os.Bundle(p0) : null;
        return this;
    }
    public android.content.ComponentName resolveActivity(android.content.pm.PackageManager p0) {
        if (mComponent != null) {
            return mComponent;
        }
        android.content.pm.ResolveInfo info = p0.resolveActivity(this,
                android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
        return info != null ? new ComponentName(info.activityInfo.packageName,
                info.activityInfo.name) : null;
    }
    public android.content.pm.ActivityInfo resolveActivityInfo(android.content.pm.PackageManager p0, int p1) {
        if (mComponent != null) {
            try {
                return p0.getActivityInfo(mComponent, p1);
            } catch (android.content.pm.PackageManager.NameNotFoundException e) {
                return null;
            }
        }
        android.content.pm.ResolveInfo info = p0.resolveActivity(this,
                android.content.pm.PackageManager.MATCH_DEFAULT_ONLY | p1);
        return info != null ? info.activityInfo : null;
    }
    public String resolveType(android.content.Context p0) {
        return mType != null || mData == null ? mType : resolveType(p0.getContentResolver());
    }
    public String resolveType(android.content.ContentResolver p0) {
        if (mType != null) {
            return mType;
        }
        if (mData != null && "content".equals(mData.getScheme())) {
            return p0.getType(mData);
        }
        return null;
    }
    /** AOSP: explicit intents need no type for resolution. */
    public String resolveTypeIfNeeded(android.content.ContentResolver p0) {
        return mComponent != null ? mType : resolveType(p0);
    }
    public android.content.Intent setAction(String action) {
        mAction = action != null ? action.intern() : null;
        return this;
    }
    public android.content.Intent setClass(android.content.Context packageContext, Class<?> cls) {
        mComponent = new ComponentName(packageContext, cls);
        return this;
    }
    public android.content.Intent setClassName(android.content.Context packageContext, String className) {
        mComponent = new ComponentName(packageContext, className);
        return this;
    }
    public android.content.Intent setClassName(String packageName, String className) {
        mComponent = new ComponentName(packageName, className);
        return this;
    }
    public void setClipData(android.content.ClipData clip) {
        mClipData = clip;
    }
    public android.content.Intent setComponent(android.content.ComponentName component) {
        mComponent = component;
        return this;
    }
    public android.content.Intent setData(android.net.Uri data) {
        mData = data;
        mType = null;
        return this;
    }
    public android.content.Intent setDataAndNormalize(android.net.Uri p0) {
        return setData(p0.normalizeScheme());
    }
    public android.content.Intent setDataAndType(android.net.Uri data, String type) {
        mData = data;
        mType = type;
        return this;
    }
    public android.content.Intent setDataAndTypeAndNormalize(android.net.Uri p0, String p1) {
        return setDataAndType(p0.normalizeScheme(), normalizeMimeType(p1));
    }
    public void setExtrasClassLoader(ClassLoader p0) {
        if (mExtras != null) {
            mExtras.setClassLoader(p0);
        }
    }
    public android.content.Intent setFlags(int flags) {
        mFlags = flags;
        return this;
    }
    public android.content.Intent setIdentifier(String identifier) {
        mIdentifier = identifier;
        return this;
    }
    public android.content.Intent setPackage(String packageName) {
        if (packageName != null && mSelector != null) {
            throw new IllegalArgumentException("Can't set package name when selector is already set");
        }
        mPackage = packageName;
        return this;
    }
    public void setSelector(android.content.Intent selector) {
        if (selector == this) {
            throw new IllegalArgumentException("Intent being set as a selector of itself");
        }
        if (selector != null && mPackage != null) {
            throw new IllegalArgumentException("Can't set selector when package name is already set");
        }
        mSelector = selector;
    }
    public void setSourceBounds(android.graphics.Rect r) {
        mSourceBounds = r != null ? new android.graphics.Rect(r) : null;
    }
    public android.content.Intent setType(String type) {
        mData = null;
        mType = type;
        return this;
    }
    public android.content.Intent setTypeAndNormalize(String p0) {
        return setType(normalizeMimeType(p0));
    }
    @Deprecated public String toURI() {
        return toUri(0);
    }
    public String toUri(int p0) {
        StringBuilder uri = new StringBuilder(128);
        if ((p0 & URI_ANDROID_APP_SCHEME) != 0) {
            if (mPackage == null) {
                throw new IllegalArgumentException(
                        "Intent must include an explicit package name to build an android-app: "
                        + this);
            }
            uri.append("android-app://");
            uri.append(android.net.Uri.encode(mPackage));
            String scheme = null;
            if (mData != null) {
                // All values here must be wrapped with Uri#encodeIfNotEncoded because it is
                // possible to exploit the Uri API to return a raw unencoded value, which will
                // not deserialize properly and may cause the resulting Intent to be transformed
                // to a malicious value.
                scheme = android.net.Uri.encodeIfNotEncoded(mData.getScheme(), null);
                if (scheme != null) {
                    uri.append('/');
                    uri.append(scheme);
                    String authority = android.net.Uri.encodeIfNotEncoded(mData.getEncodedAuthority(), null);
                    if (authority != null) {
                        uri.append('/');
                        uri.append(authority);
                        // Multiple path segments are allowed, don't encode the path / separator
                        String path = android.net.Uri.encodeIfNotEncoded(mData.getEncodedPath(), "/");
                        if (path != null) {
                            uri.append(path);
                        }
                        String queryParams = android.net.Uri.encodeIfNotEncoded(mData.getEncodedQuery(), null);
                        if (queryParams != null) {
                            uri.append('?');
                            uri.append(queryParams);
                        }
                        String fragment = android.net.Uri.encodeIfNotEncoded(mData.getEncodedFragment(), null);
                        if (fragment != null) {
                            uri.append('#');
                            uri.append(fragment);
                        }
                    }
                }
            }
            toUriFragment(uri, null, scheme == null ? Intent.ACTION_MAIN : Intent.ACTION_VIEW,
                    mPackage, p0);
            return uri.toString();
        }
        String scheme = null;
        if (mData != null) {
            String data = mData.toString();
            if ((p0 & URI_INTENT_SCHEME) != 0) {
                final int n = data.length();
                for (int i = 0; i < n; i++) {
                    char c = data.charAt(i);
                    if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                            || (c >= '0' && c <= '9') || c == '.' || c == '-' || c == '+') {
                        continue;
                    }
                    if (c == ':' && i > 0) {
                        // Valid scheme.
                        scheme = data.substring(0, i);
                        uri.append("intent:");
                        data = data.substring(i + 1);
                        break;
                    }
                    // No scheme.
                    break;
                }
            }
            uri.append(data);
        } else if ((p0 & URI_INTENT_SCHEME) != 0) {
            uri.append("intent:");
        }
        toUriFragment(uri, scheme, Intent.ACTION_VIEW, null, p0);
        return uri.toString();
    }
    /** AOSP {@code Intent.writeToParcel}, for the fields Droiduin has. */
    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeString(mAction);
        android.net.Uri.writeToParcel(p0, mData);
        p0.writeString(mType);
        p0.writeString(mIdentifier);
        p0.writeInt(mFlags);
        p0.writeString(mPackage);
        ComponentName.writeToParcel(mComponent, p0);
        if (mSourceBounds != null) {
            p0.writeInt(1);
            mSourceBounds.writeToParcel(p0, p1);
        } else {
            p0.writeInt(0);
        }
        if (mCategories != null) {
            p0.writeInt(mCategories.size());
            for (String category : mCategories) {
                p0.writeString(category);
            }
        } else {
            p0.writeInt(0);
        }
        if (mSelector != null) {
            p0.writeInt(1);
            mSelector.writeToParcel(p0, p1);
        } else {
            p0.writeInt(0);
        }
        if (mClipData != null) {
            p0.writeInt(1);
            mClipData.writeToParcel(p0, p1);
        } else {
            p0.writeInt(0);
        }
        p0.writeBundle(mExtras);
    }
    public static final class FilterComparison {
        private final Intent mIntent;
        private final int mHashCode;

        public FilterComparison(android.content.Intent p0) {
            mIntent = p0;
            mHashCode = p0.filterHashCode();
        }
        public android.content.Intent getIntent() {
            return mIntent;
        }

        @Override
        public boolean equals(Object obj) {
            if (obj instanceof FilterComparison other) {
                return mIntent.filterEquals(other.mIntent);
            }
            return false;
        }

        @Override
        public int hashCode() {
            return mHashCode;
        }
    }
    public static class ShortcutIconResource implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.content.Intent.ShortcutIconResource> CREATOR =
                new android.os.Parcelable.Creator<ShortcutIconResource>() {
            public ShortcutIconResource createFromParcel(android.os.Parcel source) {
                ShortcutIconResource icon = new ShortcutIconResource();
                icon.packageName = source.readString();
                icon.resourceName = source.readString();
                return icon;
            }

            public ShortcutIconResource[] newArray(int size) {
                return new ShortcutIconResource[size];
            }
        };
        public String packageName;
        public String resourceName;
        public ShortcutIconResource() {
        }
        public int describeContents() {
            return 0;
        }
        public static android.content.Intent.ShortcutIconResource fromContext(android.content.Context p0, int p1) {
            ShortcutIconResource icon = new ShortcutIconResource();
            icon.packageName = p0.getPackageName();
            icon.resourceName = p0.getResources().getResourceName(p1);
            return icon;
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            p0.writeString(packageName);
            p0.writeString(resourceName);
        }

        @Override
        public String toString() {
            return resourceName;
        }
    }

    /** AOSP's hidden IMMUTABLE_FLAGS: the URI grant flags. */
    private static final int IMMUTABLE_FLAGS = FLAG_GRANT_READ_URI_PERMISSION
            | FLAG_GRANT_WRITE_URI_PERMISSION | FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            | FLAG_GRANT_PREFIX_URI_PERMISSION;

    private static Intent parseUriInternal(String uri, int flags)
            throws java.net.URISyntaxException {
        int i = 0;
        try {
            final boolean androidApp = uri.startsWith("android-app:");

            // Validate intent scheme if requested.
            if ((flags & (URI_INTENT_SCHEME | URI_ANDROID_APP_SCHEME)) != 0) {
                if (!uri.startsWith("intent:") && !androidApp) {
                    Intent intent = new Intent(ACTION_VIEW);
                    try {
                        intent.setData(android.net.Uri.parse(uri));
                    } catch (IllegalArgumentException e) {
                        throw new java.net.URISyntaxException(uri, e.getMessage());
                    }
                    return intent;
                }
            }

            i = uri.lastIndexOf("#");
            // simple case
            if (i == -1) {
                if (!androidApp) {
                    return new Intent(ACTION_VIEW, android.net.Uri.parse(uri));
                }

            // old format Intent URI
            } else if (!uri.startsWith("#Intent;", i)) {
                if (!androidApp) {
                    return getIntentOld(uri, flags);
                } else {
                    i = -1;
                }
            }

            // new format
            Intent intent = new Intent(ACTION_VIEW);
            Intent baseIntent = intent;
            boolean explicitAction = false;
            boolean inSelector = false;

            // fetch data part, if present
            String scheme = null;
            String data;
            if (i >= 0) {
                data = uri.substring(0, i);
                i += 8; // length of "#Intent;"
            } else {
                data = uri;
            }

            // loop over contents of Intent, all name=value;
            while (i >= 0 && !uri.startsWith("end", i)) {
                int eq = uri.indexOf('=', i);
                if (eq < 0) eq = i - 1;
                int semi = uri.indexOf(';', i);
                if (semi < 0) {
                    throw new java.net.URISyntaxException(uri, "uri end not found");
                }
                String value = eq < semi ? android.net.Uri.decode(uri.substring(eq + 1, semi)) : "";

                if (uri.startsWith("action=", i)) {
                    intent.setAction(value);
                    if (!inSelector) {
                        explicitAction = true;
                    }
                } else if (uri.startsWith("category=", i)) {
                    intent.addCategory(value);
                } else if (uri.startsWith("type=", i)) {
                    intent.mType = value;
                } else if (uri.startsWith("identifier=", i)) {
                    intent.mIdentifier = value;
                } else if (uri.startsWith("launchFlags=", i)) {
                    intent.mFlags = decodeInteger(value);
                    if ((flags & URI_ALLOW_UNSAFE) == 0) {
                        intent.mFlags &= ~IMMUTABLE_FLAGS;
                    }
                } else if (uri.startsWith("extendedLaunchFlags=", i)) {
                    // Hidden extended flags: none exist here.
                } else if (uri.startsWith("package=", i)) {
                    intent.mPackage = value;
                } else if (uri.startsWith("component=", i)) {
                    intent.mComponent = ComponentName.unflattenFromString(value);
                } else if (uri.startsWith("scheme=", i)) {
                    if (inSelector) {
                        intent.mData = android.net.Uri.parse(value + ":");
                    } else {
                        scheme = value;
                    }
                } else if (uri.startsWith("sourceBounds=", i)) {
                    intent.mSourceBounds = android.graphics.Rect.unflattenFromString(value);
                } else if (semi == (i + 3) && uri.startsWith("SEL", i)) {
                    intent = new Intent();
                    inSelector = true;
                } else {
                    // extra
                    String key = android.net.Uri.decode(uri.substring(i + 2, eq));
                    android.os.Bundle b = intent.extras();
                    if      (uri.startsWith("S.", i)) b.putString(key, value);
                    else if (uri.startsWith("B.", i)) b.putBoolean(key, Boolean.parseBoolean(value));
                    else if (uri.startsWith("b.", i)) b.putByte(key, Byte.parseByte(value));
                    else if (uri.startsWith("c.", i)) b.putChar(key, value.charAt(0));
                    else if (uri.startsWith("d.", i)) b.putDouble(key, Double.parseDouble(value));
                    else if (uri.startsWith("f.", i)) b.putFloat(key, Float.parseFloat(value));
                    else if (uri.startsWith("i.", i)) b.putInt(key, Integer.parseInt(value));
                    else if (uri.startsWith("l.", i)) b.putLong(key, Long.parseLong(value));
                    else if (uri.startsWith("s.", i)) b.putShort(key, Short.parseShort(value));
                    else throw new java.net.URISyntaxException(uri, "unknown EXTRA type", i);
                }

                // move to the next item
                i = semi + 1;
            }

            if (inSelector) {
                // The Intent had a selector; fix it up.
                if (baseIntent.mPackage == null) {
                    baseIntent.setSelector(intent);
                }
                intent = baseIntent;
            }

            if (data != null) {
                if (data.startsWith("intent:")) {
                    data = data.substring(7);
                    if (scheme != null) {
                        data = scheme + ':' + data;
                    }
                } else if (data.startsWith("android-app:")) {
                    if (data.charAt(12) == '/' && data.charAt(13) == '/') {
                        // Correctly formed android-app, first part is package name.
                        int end = data.indexOf('/', 14);
                        if (end < 0) {
                            // All we have is a package name.
                            intent.mPackage = android.net.Uri.decodeIfNeeded(data.substring(14));
                            if (!explicitAction) {
                                intent.setAction(ACTION_MAIN);
                            }
                            data = "";
                        } else {
                            // Target the Intent at the given package name always.
                            String authority = null;
                            intent.mPackage = android.net.Uri.decodeIfNeeded(data.substring(14, end));
                            int newEnd;
                            if ((end + 1) < data.length()) {
                                if ((newEnd = data.indexOf('/', end + 1)) >= 0) {
                                    // Found a scheme, remember it.
                                    scheme = android.net.Uri.decodeIfNeeded(data.substring(end + 1, newEnd));
                                    end = newEnd;
                                    if (end < data.length() && (newEnd = data.indexOf('/', end + 1)) >= 0) {
                                        // Found a authority, remember it.
                                        authority = android.net.Uri.decodeIfNeeded(
                                                data.substring(end + 1, newEnd));
                                        end = newEnd;
                                    }
                                } else {
                                    // All we have is a scheme.
                                    scheme = android.net.Uri.decodeIfNeeded(data.substring(end + 1));
                                }
                            }
                            if (scheme == null) {
                                // If there was no scheme, then this just targets the package.
                                if (!explicitAction) {
                                    intent.setAction(ACTION_MAIN);
                                }
                                data = "";
                            } else if (authority == null) {
                                data = scheme + ":";
                            } else {
                                data = scheme + "://" + authority + data.substring(end);
                            }
                        }
                    } else {
                        data = "";
                    }
                }

                if (data.length() > 0) {
                    try {
                        intent.mData = android.net.Uri.parse(data);
                    } catch (IllegalArgumentException e) {
                        throw new java.net.URISyntaxException(uri, e.getMessage());
                    }
                }
            }

            return intent;

        } catch (IndexOutOfBoundsException e) {
            throw new java.net.URISyntaxException(uri, "illegal Intent URI format", i);
        }
    }

    /** The {@code #Intent;}-less legacy URI form, {@code data#action(..)categories(..)...}. */
    private static Intent getIntentOld(String uri, int flags) throws java.net.URISyntaxException {
        Intent intent;

        int i = uri.lastIndexOf('#');
        if (i >= 0) {
            String action = null;
            final int intentFragmentStart = i;
            boolean isIntentFragment = false;

            i++;

            if (uri.regionMatches(i, "action(", 0, 7)) {
                isIntentFragment = true;
                i += 7;
                int j = uri.indexOf(')', i);
                action = uri.substring(i, j);
                i = j + 1;
            }

            intent = new Intent(action);

            if (uri.regionMatches(i, "categories(", 0, 11)) {
                isIntentFragment = true;
                i += 11;
                int j = uri.indexOf(')', i);
                while (i < j) {
                    int sep = uri.indexOf('!', i);
                    if (sep < 0 || sep > j) sep = j;
                    if (i < sep) {
                        intent.addCategory(uri.substring(i, sep));
                    }
                    i = sep + 1;
                }
                i = j + 1;
            }

            if (uri.regionMatches(i, "type(", 0, 5)) {
                isIntentFragment = true;
                i += 5;
                int j = uri.indexOf(')', i);
                intent.mType = uri.substring(i, j);
                i = j + 1;
            }

            if (uri.regionMatches(i, "launchFlags(", 0, 12)) {
                isIntentFragment = true;
                i += 12;
                int j = uri.indexOf(')', i);
                intent.mFlags = decodeInteger(uri.substring(i, j));
                if ((flags & URI_ALLOW_UNSAFE) == 0) {
                    intent.mFlags &= ~IMMUTABLE_FLAGS;
                }
                i = j + 1;
            }

            if (uri.regionMatches(i, "component(", 0, 10)) {
                isIntentFragment = true;
                i += 10;
                int j = uri.indexOf(')', i);
                int sep = uri.indexOf('!', i);
                if (sep >= 0 && sep < j) {
                    String pkg = uri.substring(i, sep);
                    String cls = uri.substring(sep + 1, j);
                    intent.mComponent = new ComponentName(pkg, cls);
                }
                i = j + 1;
            }

            if (uri.regionMatches(i, "extras(", 0, 7)) {
                isIntentFragment = true;
                i += 7;

                final int closeParen = uri.indexOf(')', i);
                if (closeParen == -1) throw new java.net.URISyntaxException(uri,
                        "EXTRA missing trailing ')'", i);

                while (i < closeParen) {
                    // fetch the key value
                    int j = uri.indexOf('=', i);
                    if (j <= i + 1 || i >= closeParen) {
                        throw new java.net.URISyntaxException(uri, "EXTRA missing '='", i);
                    }
                    char type = uri.charAt(i);
                    i++;
                    String key = uri.substring(i, j);
                    i = j + 1;

                    // get type-value
                    j = uri.indexOf('!', i);
                    if (j == -1 || j >= closeParen) j = closeParen;
                    if (i >= j) throw new java.net.URISyntaxException(uri, "EXTRA missing '!'", i);
                    String value = uri.substring(i, j);
                    i = j;

                    android.os.Bundle b = intent.extras();
                    try {
                        switch (type) {
                            case 'S' -> b.putString(key, android.net.Uri.decode(value));
                            case 'B' -> b.putBoolean(key, Boolean.parseBoolean(value));
                            case 'b' -> b.putByte(key, Byte.parseByte(value));
                            case 'c' -> b.putChar(key, android.net.Uri.decode(value).charAt(0));
                            case 'd' -> b.putDouble(key, Double.parseDouble(value));
                            case 'f' -> b.putFloat(key, Float.parseFloat(value));
                            case 'i' -> b.putInt(key, Integer.parseInt(value));
                            case 'l' -> b.putLong(key, Long.parseLong(value));
                            case 's' -> b.putShort(key, Short.parseShort(value));
                            default -> throw new java.net.URISyntaxException(uri,
                                    "EXTRA has unknown type", i);
                        }
                    } catch (NumberFormatException e) {
                        throw new java.net.URISyntaxException(uri, "EXTRA value can't be parsed", i);
                    }

                    char ch = uri.charAt(i);
                    if (ch == ')') break;
                    if (ch != '!') throw new java.net.URISyntaxException(uri, "EXTRA missing '!'", i);
                    i++;
                }
            }

            if (isIntentFragment) {
                intent.mData = android.net.Uri.parse(uri.substring(0, intentFragmentStart));
            } else {
                intent.mData = android.net.Uri.parse(uri);
            }

            if (intent.mAction == null) {
                // By default, if no action is specified, then use VIEW.
                intent.mAction = ACTION_VIEW;
            }

        } else {
            intent = new Intent(ACTION_VIEW, android.net.Uri.parse(uri));
        }

        return intent;
    }

    private static Integer decodeInteger(String value) {
        try {
            return Integer.decode(value);
        } catch (NumberFormatException e) {
            try {
                if (value != null && value.startsWith("0x")) {
                    // In toUriInner, we do "0x".append(Integer.toHexString).
                    // Sometimes "decode" fails to parse, e.g. 0x90000000.
                    return Integer.parseUnsignedInt(value.substring(2), 16);
                }
            } catch (NumberFormatException ignored) {
                // ignored, throw the original exception
            }
            throw e;
        }
    }

    private void toUriFragment(StringBuilder uri, String scheme, String defAction,
            String defPackage, int flags) {
        StringBuilder frag = new StringBuilder(128);

        toUriInner(frag, scheme, defAction, defPackage, flags);
        if (mSelector != null) {
            frag.append("SEL;");
            // Note that for now we are not going to try to handle the
            // data part; not clear how to represent this as a URI, and
            // not much utility in it.
            mSelector.toUriInner(frag, mSelector.mData != null ? mSelector.mData.getScheme() : null,
                    null, null, flags);
        }

        if (frag.length() > 0) {
            uri.append("#Intent;");
            uri.append(frag);
            uri.append("end");
        }
    }

    private void toUriInner(StringBuilder uri, String scheme, String defAction,
            String defPackage, int flags) {
        if (scheme != null) {
            uri.append("scheme=").append(android.net.Uri.encode(scheme)).append(';');
        }
        if (mAction != null && !mAction.equals(defAction)) {
            uri.append("action=").append(android.net.Uri.encode(mAction)).append(';');
        }
        if (mCategories != null) {
            for (String category : mCategories) {
                uri.append("category=").append(android.net.Uri.encode(category)).append(';');
            }
        }
        if (mType != null) {
            uri.append("type=").append(android.net.Uri.encode(mType, "/")).append(';');
        }
        if (mIdentifier != null) {
            uri.append("identifier=").append(android.net.Uri.encode(mIdentifier, "/")).append(';');
        }
        if (mFlags != 0) {
            uri.append("launchFlags=0x").append(Integer.toHexString(mFlags)).append(';');
        }
        if (mPackage != null && !mPackage.equals(defPackage)) {
            uri.append("package=").append(android.net.Uri.encode(mPackage)).append(';');
        }
        if (mComponent != null) {
            uri.append("component=").append(android.net.Uri.encode(
                    mComponent.flattenToShortString(), "/")).append(';');
        }
        if (mSourceBounds != null) {
            uri.append("sourceBounds=")
                    .append(android.net.Uri.encode(mSourceBounds.flattenToString()))
                    .append(';');
        }
        if (mExtras != null) {
            for (String key : mExtras.keySet()) {
                @SuppressWarnings("deprecation")
                final Object value = mExtras.get(key);
                char entryType =
                        value instanceof String    ? 'S' :
                        value instanceof Boolean   ? 'B' :
                        value instanceof Byte      ? 'b' :
                        value instanceof Character ? 'c' :
                        value instanceof Double    ? 'd' :
                        value instanceof Float     ? 'f' :
                        value instanceof Integer   ? 'i' :
                        value instanceof Long      ? 'l' :
                        value instanceof Short     ? 's' :
                        '\0';

                if (entryType != '\0') {
                    uri.append(entryType);
                    uri.append('.');
                    uri.append(android.net.Uri.encode(key));
                    uri.append('=');
                    uri.append(android.net.Uri.encode(value.toString()));
                    uri.append(';');
                }
            }
        }
    }

    private String mAction;
    private android.net.Uri mData;
    private String mType;
    private String mPackage;
    private ComponentName mComponent;
    private int mFlags;
    private java.util.Set<String> mCategories;
    private android.os.Bundle mExtras;
    private String mIdentifier;
    private Intent mSelector;
    private android.content.ClipData mClipData;
    private android.graphics.Rect mSourceBounds;

    private android.os.Bundle extras() {
        if (mExtras == null) {
            mExtras = new android.os.Bundle();
        }
        return mExtras;
    }

    @Override
    public String toString() {
        StringBuilder b = new StringBuilder(128).append("Intent {");
        if (mAction != null) {
            b.append(" act=").append(mAction);
        }
        if (mCategories != null) {
            b.append(" cat=").append(mCategories);
        }
        if (mData != null) {
            b.append(" dat=").append(mData);
        }
        if (mType != null) {
            b.append(" typ=").append(mType);
        }
        if (mFlags != 0) {
            b.append(" flg=0x").append(Integer.toHexString(mFlags));
        }
        if (mPackage != null) {
            b.append(" pkg=").append(mPackage);
        }
        if (mComponent != null) {
            b.append(" cmp=").append(mComponent.flattenToShortString());
        }
        if (mExtras != null) {
            b.append(" (has extras)");
        }
        return b.append(" }").toString();
    }
}
