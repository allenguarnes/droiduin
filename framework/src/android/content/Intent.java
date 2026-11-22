package android.content;

/**
 * A description of an operation to perform. Holds action, data, type, package, component,
 * categories and flags; extras and parceling throw {@link droiduin.NotImplemented} (no
 * {@code Bundle} yet), so the extra getters return their defaults.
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
    public static final android.os.Parcelable.Creator<android.content.Intent> CREATOR = null;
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
        if (o.mCategories != null) {
            mCategories = new java.util.LinkedHashSet<>(o.mCategories);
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
        throw new droiduin.NotImplemented("android.content.Intent#cloneFilter()");
    }
    public static android.content.Intent createChooser(android.content.Intent p0, CharSequence p1) {
        throw new droiduin.NotImplemented("android.content.Intent#createChooser(android.content.Intent,java.lang.CharSequence)");
    }
    public static android.content.Intent createChooser(android.content.Intent p0, CharSequence p1, android.content.IntentSender p2) {
        throw new droiduin.NotImplemented("android.content.Intent#createChooser(android.content.Intent,java.lang.CharSequence,android.content.IntentSender)");
    }
    public int describeContents() {
        return 0;
    }
    public int fillIn(android.content.Intent p0, int p1) {
        throw new droiduin.NotImplemented("android.content.Intent#fillIn(android.content.Intent,int)");
    }
    public boolean filterEquals(android.content.Intent p0) {
        throw new droiduin.NotImplemented("android.content.Intent#filterEquals(android.content.Intent)");
    }
    public int filterHashCode() {
        throw new droiduin.NotImplemented("android.content.Intent#filterHashCode()");
    }
    public String getAction() {
        return mAction;
    }
    public boolean[] getBooleanArrayExtra(String p0) {
        throw new droiduin.NotImplemented("android.content.Intent#getBooleanArrayExtra(java.lang.String)");
    }
    public boolean getBooleanExtra(String name, boolean defaultValue) {
        return defaultValue;
    }
    public android.os.Bundle getBundleExtra(String p0) {
        throw new droiduin.NotImplemented("android.content.Intent#getBundleExtra(java.lang.String)");
    }
    public byte[] getByteArrayExtra(String p0) {
        throw new droiduin.NotImplemented("android.content.Intent#getByteArrayExtra(java.lang.String)");
    }
    public byte getByteExtra(String p0, byte p1) {
        throw new droiduin.NotImplemented("android.content.Intent#getByteExtra(java.lang.String,byte)");
    }
    public java.util.Set<java.lang.String> getCategories() {
        return mCategories;
    }
    public char[] getCharArrayExtra(String p0) {
        throw new droiduin.NotImplemented("android.content.Intent#getCharArrayExtra(java.lang.String)");
    }
    public char getCharExtra(String p0, char p1) {
        throw new droiduin.NotImplemented("android.content.Intent#getCharExtra(java.lang.String,char)");
    }
    public CharSequence[] getCharSequenceArrayExtra(String p0) {
        throw new droiduin.NotImplemented("android.content.Intent#getCharSequenceArrayExtra(java.lang.String)");
    }
    public java.util.ArrayList<java.lang.CharSequence> getCharSequenceArrayListExtra(String p0) {
        throw new droiduin.NotImplemented("android.content.Intent#getCharSequenceArrayListExtra(java.lang.String)");
    }
    public CharSequence getCharSequenceExtra(String p0) {
        throw new droiduin.NotImplemented("android.content.Intent#getCharSequenceExtra(java.lang.String)");
    }
    public android.content.ClipData getClipData() {
        throw new droiduin.NotImplemented("android.content.Intent#getClipData()");
    }
    public android.content.ComponentName getComponent() {
        return mComponent;
    }
    public android.net.Uri getData() {
        return mData;
    }
    public String getDataString() {
        throw new droiduin.NotImplemented("android.content.Intent#getDataString()");
    }
    public double[] getDoubleArrayExtra(String p0) {
        throw new droiduin.NotImplemented("android.content.Intent#getDoubleArrayExtra(java.lang.String)");
    }
    public double getDoubleExtra(String p0, double p1) {
        throw new droiduin.NotImplemented("android.content.Intent#getDoubleExtra(java.lang.String,double)");
    }
    public android.os.Bundle getExtras() {
        return null;
    }
    public int getFlags() {
        return mFlags;
    }
    public float[] getFloatArrayExtra(String p0) {
        throw new droiduin.NotImplemented("android.content.Intent#getFloatArrayExtra(java.lang.String)");
    }
    public float getFloatExtra(String p0, float p1) {
        throw new droiduin.NotImplemented("android.content.Intent#getFloatExtra(java.lang.String,float)");
    }
    public String getIdentifier() {
        throw new droiduin.NotImplemented("android.content.Intent#getIdentifier()");
    }
    public int[] getIntArrayExtra(String p0) {
        throw new droiduin.NotImplemented("android.content.Intent#getIntArrayExtra(java.lang.String)");
    }
    public int getIntExtra(String name, int defaultValue) {
        return defaultValue;
    }
    public java.util.ArrayList<java.lang.Integer> getIntegerArrayListExtra(String p0) {
        throw new droiduin.NotImplemented("android.content.Intent#getIntegerArrayListExtra(java.lang.String)");
    }
    @Deprecated public static android.content.Intent getIntent(String p0) throws java.net.URISyntaxException {
        throw new droiduin.NotImplemented("android.content.Intent#getIntent(java.lang.String)");
    }
    public static android.content.Intent getIntentOld(String p0) throws java.net.URISyntaxException {
        throw new droiduin.NotImplemented("android.content.Intent#getIntentOld(java.lang.String)");
    }
    public long[] getLongArrayExtra(String p0) {
        throw new droiduin.NotImplemented("android.content.Intent#getLongArrayExtra(java.lang.String)");
    }
    public long getLongExtra(String name, long defaultValue) {
        return defaultValue;
    }
    public String getPackage() {
        return mPackage;
    }
    @Deprecated public android.os.Parcelable[] getParcelableArrayExtra(String p0) {
        throw new droiduin.NotImplemented("android.content.Intent#getParcelableArrayExtra(java.lang.String)");
    }
    public <T> T[] getParcelableArrayExtra(String p0, Class<T> p1) {
        throw new droiduin.NotImplemented("android.content.Intent#getParcelableArrayExtra(java.lang.String,java.lang.Class)");
    }
    @Deprecated public <T extends android.os.Parcelable> java.util.ArrayList<T> getParcelableArrayListExtra(String p0) {
        throw new droiduin.NotImplemented("android.content.Intent#getParcelableArrayListExtra(java.lang.String)");
    }
    public <T> java.util.ArrayList<T> getParcelableArrayListExtra(String p0, Class<? extends T> p1) {
        throw new droiduin.NotImplemented("android.content.Intent#getParcelableArrayListExtra(java.lang.String,java.lang.Class)");
    }
    @Deprecated public <T extends android.os.Parcelable> T getParcelableExtra(String p0) {
        throw new droiduin.NotImplemented("android.content.Intent#getParcelableExtra(java.lang.String)");
    }
    public <T> T getParcelableExtra(String p0, Class<T> p1) {
        throw new droiduin.NotImplemented("android.content.Intent#getParcelableExtra(java.lang.String,java.lang.Class)");
    }
    public String getScheme() {
        return mData != null ? mData.getScheme() : null;
    }
    public android.content.Intent getSelector() {
        throw new droiduin.NotImplemented("android.content.Intent#getSelector()");
    }
    @Deprecated public java.io.Serializable getSerializableExtra(String p0) {
        throw new droiduin.NotImplemented("android.content.Intent#getSerializableExtra(java.lang.String)");
    }
    public <T extends java.io.Serializable> T getSerializableExtra(String p0, Class<T> p1) {
        throw new droiduin.NotImplemented("android.content.Intent#getSerializableExtra(java.lang.String,java.lang.Class)");
    }
    public short[] getShortArrayExtra(String p0) {
        throw new droiduin.NotImplemented("android.content.Intent#getShortArrayExtra(java.lang.String)");
    }
    public short getShortExtra(String p0, short p1) {
        throw new droiduin.NotImplemented("android.content.Intent#getShortExtra(java.lang.String,short)");
    }
    public android.graphics.Rect getSourceBounds() {
        throw new droiduin.NotImplemented("android.content.Intent#getSourceBounds()");
    }
    public String[] getStringArrayExtra(String p0) {
        throw new droiduin.NotImplemented("android.content.Intent#getStringArrayExtra(java.lang.String)");
    }
    public java.util.ArrayList<java.lang.String> getStringArrayListExtra(String p0) {
        throw new droiduin.NotImplemented("android.content.Intent#getStringArrayListExtra(java.lang.String)");
    }
    public String getStringExtra(String p0) {
        return null;
    }
    public String getType() {
        return mType;
    }
    public boolean hasCategory(String category) {
        return mCategories != null && mCategories.contains(category);
    }
    public boolean hasExtra(String p0) {
        return false;
    }
    public boolean hasFileDescriptors() {
        throw new droiduin.NotImplemented("android.content.Intent#hasFileDescriptors()");
    }
    public boolean isMismatchingFilter() {
        throw new droiduin.NotImplemented("android.content.Intent#isMismatchingFilter()");
    }
    public static android.content.Intent makeMainActivity(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.content.Intent#makeMainActivity(android.content.ComponentName)");
    }
    public static android.content.Intent makeMainSelectorActivity(String p0, String p1) {
        throw new droiduin.NotImplemented("android.content.Intent#makeMainSelectorActivity(java.lang.String,java.lang.String)");
    }
    public static android.content.Intent makeRestartActivityTask(android.content.ComponentName p0) {
        throw new droiduin.NotImplemented("android.content.Intent#makeRestartActivityTask(android.content.ComponentName)");
    }
    public static String normalizeMimeType(String p0) {
        throw new droiduin.NotImplemented("android.content.Intent#normalizeMimeType(java.lang.String)");
    }
    public static android.content.Intent parseIntent(android.content.res.Resources p0, org.xmlpull.v1.XmlPullParser p1, android.util.AttributeSet p2) throws java.io.IOException, org.xmlpull.v1.XmlPullParserException {
        throw new droiduin.NotImplemented("android.content.Intent#parseIntent(android.content.res.Resources,org.xmlpull.v1.XmlPullParser,android.util.AttributeSet)");
    }
    public static android.content.Intent parseUri(String p0, int p1) throws java.net.URISyntaxException {
        throw new droiduin.NotImplemented("android.content.Intent#parseUri(java.lang.String,int)");
    }
    public android.content.Intent putCharSequenceArrayListExtra(String p0, java.util.ArrayList<java.lang.CharSequence> p1) {
        throw new droiduin.NotImplemented("android.content.Intent#putCharSequenceArrayListExtra(java.lang.String,java.util.ArrayList)");
    }
    public android.content.Intent putExtra(String p0, boolean p1) {
        throw new droiduin.NotImplemented("android.content.Intent#putExtra(java.lang.String,boolean)");
    }
    public android.content.Intent putExtra(String p0, byte p1) {
        throw new droiduin.NotImplemented("android.content.Intent#putExtra(java.lang.String,byte)");
    }
    public android.content.Intent putExtra(String p0, char p1) {
        throw new droiduin.NotImplemented("android.content.Intent#putExtra(java.lang.String,char)");
    }
    public android.content.Intent putExtra(String p0, short p1) {
        throw new droiduin.NotImplemented("android.content.Intent#putExtra(java.lang.String,short)");
    }
    public android.content.Intent putExtra(String p0, int p1) {
        throw new droiduin.NotImplemented("android.content.Intent#putExtra(java.lang.String,int)");
    }
    public android.content.Intent putExtra(String p0, long p1) {
        throw new droiduin.NotImplemented("android.content.Intent#putExtra(java.lang.String,long)");
    }
    public android.content.Intent putExtra(String p0, float p1) {
        throw new droiduin.NotImplemented("android.content.Intent#putExtra(java.lang.String,float)");
    }
    public android.content.Intent putExtra(String p0, double p1) {
        throw new droiduin.NotImplemented("android.content.Intent#putExtra(java.lang.String,double)");
    }
    public android.content.Intent putExtra(String p0, String p1) {
        throw new droiduin.NotImplemented("android.content.Intent#putExtra(java.lang.String,java.lang.String)");
    }
    public android.content.Intent putExtra(String p0, CharSequence p1) {
        throw new droiduin.NotImplemented("android.content.Intent#putExtra(java.lang.String,java.lang.CharSequence)");
    }
    public android.content.Intent putExtra(String p0, android.os.Parcelable p1) {
        throw new droiduin.NotImplemented("android.content.Intent#putExtra(java.lang.String,android.os.Parcelable)");
    }
    public android.content.Intent putExtra(String p0, android.os.Parcelable[] p1) {
        throw new droiduin.NotImplemented("android.content.Intent#putExtra(java.lang.String,android.os.Parcelable[])");
    }
    public android.content.Intent putExtra(String p0, java.io.Serializable p1) {
        throw new droiduin.NotImplemented("android.content.Intent#putExtra(java.lang.String,java.io.Serializable)");
    }
    public android.content.Intent putExtra(String p0, boolean[] p1) {
        throw new droiduin.NotImplemented("android.content.Intent#putExtra(java.lang.String,boolean[])");
    }
    public android.content.Intent putExtra(String p0, byte[] p1) {
        throw new droiduin.NotImplemented("android.content.Intent#putExtra(java.lang.String,byte[])");
    }
    public android.content.Intent putExtra(String p0, short[] p1) {
        throw new droiduin.NotImplemented("android.content.Intent#putExtra(java.lang.String,short[])");
    }
    public android.content.Intent putExtra(String p0, char[] p1) {
        throw new droiduin.NotImplemented("android.content.Intent#putExtra(java.lang.String,char[])");
    }
    public android.content.Intent putExtra(String p0, int[] p1) {
        throw new droiduin.NotImplemented("android.content.Intent#putExtra(java.lang.String,int[])");
    }
    public android.content.Intent putExtra(String p0, long[] p1) {
        throw new droiduin.NotImplemented("android.content.Intent#putExtra(java.lang.String,long[])");
    }
    public android.content.Intent putExtra(String p0, float[] p1) {
        throw new droiduin.NotImplemented("android.content.Intent#putExtra(java.lang.String,float[])");
    }
    public android.content.Intent putExtra(String p0, double[] p1) {
        throw new droiduin.NotImplemented("android.content.Intent#putExtra(java.lang.String,double[])");
    }
    public android.content.Intent putExtra(String p0, String[] p1) {
        throw new droiduin.NotImplemented("android.content.Intent#putExtra(java.lang.String,java.lang.String[])");
    }
    public android.content.Intent putExtra(String p0, CharSequence[] p1) {
        throw new droiduin.NotImplemented("android.content.Intent#putExtra(java.lang.String,java.lang.CharSequence[])");
    }
    public android.content.Intent putExtra(String p0, android.os.Bundle p1) {
        throw new droiduin.NotImplemented("android.content.Intent#putExtra(java.lang.String,android.os.Bundle)");
    }
    public android.content.Intent putExtras(android.content.Intent p0) {
        throw new droiduin.NotImplemented("android.content.Intent#putExtras(android.content.Intent)");
    }
    public android.content.Intent putExtras(android.os.Bundle p0) {
        throw new droiduin.NotImplemented("android.content.Intent#putExtras(android.os.Bundle)");
    }
    public android.content.Intent putIntegerArrayListExtra(String p0, java.util.ArrayList<java.lang.Integer> p1) {
        throw new droiduin.NotImplemented("android.content.Intent#putIntegerArrayListExtra(java.lang.String,java.util.ArrayList)");
    }
    public android.content.Intent putParcelableArrayListExtra(String p0, java.util.ArrayList<? extends android.os.Parcelable> p1) {
        throw new droiduin.NotImplemented("android.content.Intent#putParcelableArrayListExtra(java.lang.String,java.util.ArrayList)");
    }
    public android.content.Intent putStringArrayListExtra(String p0, java.util.ArrayList<java.lang.String> p1) {
        throw new droiduin.NotImplemented("android.content.Intent#putStringArrayListExtra(java.lang.String,java.util.ArrayList)");
    }
    public void readFromParcel(android.os.Parcel p0) {
        throw new droiduin.NotImplemented("android.content.Intent#readFromParcel(android.os.Parcel)");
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
        throw new droiduin.NotImplemented("android.content.Intent#removeExtra(java.lang.String)");
    }
    public void removeFlags(int flags) {
        mFlags &= ~flags;
    }
    public void removeLaunchSecurityProtection() {
        throw new droiduin.NotImplemented("android.content.Intent#removeLaunchSecurityProtection()");
    }
    public android.content.Intent replaceExtras(android.content.Intent p0) {
        throw new droiduin.NotImplemented("android.content.Intent#replaceExtras(android.content.Intent)");
    }
    public android.content.Intent replaceExtras(android.os.Bundle p0) {
        throw new droiduin.NotImplemented("android.content.Intent#replaceExtras(android.os.Bundle)");
    }
    public android.content.ComponentName resolveActivity(android.content.pm.PackageManager p0) {
        throw new droiduin.NotImplemented("android.content.Intent#resolveActivity(android.content.pm.PackageManager)");
    }
    public android.content.pm.ActivityInfo resolveActivityInfo(android.content.pm.PackageManager p0, int p1) {
        throw new droiduin.NotImplemented("android.content.Intent#resolveActivityInfo(android.content.pm.PackageManager,int)");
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
    public String resolveTypeIfNeeded(android.content.ContentResolver p0) {
        throw new droiduin.NotImplemented("android.content.Intent#resolveTypeIfNeeded(android.content.ContentResolver)");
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
    public void setClipData(android.content.ClipData p0) {
        throw new droiduin.NotImplemented("android.content.Intent#setClipData(android.content.ClipData)");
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
        throw new droiduin.NotImplemented("android.content.Intent#setDataAndNormalize(android.net.Uri)");
    }
    public android.content.Intent setDataAndType(android.net.Uri data, String type) {
        mData = data;
        mType = type;
        return this;
    }
    public android.content.Intent setDataAndTypeAndNormalize(android.net.Uri p0, String p1) {
        throw new droiduin.NotImplemented("android.content.Intent#setDataAndTypeAndNormalize(android.net.Uri,java.lang.String)");
    }
    public void setExtrasClassLoader(ClassLoader p0) {
        throw new droiduin.NotImplemented("android.content.Intent#setExtrasClassLoader(java.lang.ClassLoader)");
    }
    public android.content.Intent setFlags(int flags) {
        mFlags = flags;
        return this;
    }
    public android.content.Intent setIdentifier(String p0) {
        throw new droiduin.NotImplemented("android.content.Intent#setIdentifier(java.lang.String)");
    }
    public android.content.Intent setPackage(String packageName) {
        mPackage = packageName;
        return this;
    }
    public void setSelector(android.content.Intent p0) {
        throw new droiduin.NotImplemented("android.content.Intent#setSelector(android.content.Intent)");
    }
    public void setSourceBounds(android.graphics.Rect p0) {
        throw new droiduin.NotImplemented("android.content.Intent#setSourceBounds(android.graphics.Rect)");
    }
    public android.content.Intent setType(String type) {
        mData = null;
        mType = type;
        return this;
    }
    public android.content.Intent setTypeAndNormalize(String p0) {
        throw new droiduin.NotImplemented("android.content.Intent#setTypeAndNormalize(java.lang.String)");
    }
    @Deprecated public String toURI() {
        throw new droiduin.NotImplemented("android.content.Intent#toURI()");
    }
    public String toUri(int p0) {
        throw new droiduin.NotImplemented("android.content.Intent#toUri(int)");
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.content.Intent#writeToParcel(android.os.Parcel,int)");
    }
    public static final class FilterComparison {
        public FilterComparison(android.content.Intent p0) {
            throw new droiduin.NotImplemented("android.content.Intent.FilterComparison#<init>(android.content.Intent)");
        }
        public android.content.Intent getIntent() {
            throw new droiduin.NotImplemented("android.content.Intent.FilterComparison#getIntent()");
        }
    }
    public static class ShortcutIconResource implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.content.Intent.ShortcutIconResource> CREATOR = null;
        public String packageName;
        public String resourceName;
        public ShortcutIconResource() {
            throw new droiduin.NotImplemented("android.content.Intent.ShortcutIconResource#<init>()");
        }
        public int describeContents() {
            throw new droiduin.NotImplemented("android.content.Intent.ShortcutIconResource#describeContents()");
        }
        public static android.content.Intent.ShortcutIconResource fromContext(android.content.Context p0, int p1) {
            throw new droiduin.NotImplemented("android.content.Intent.ShortcutIconResource#fromContext(android.content.Context,int)");
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.content.Intent.ShortcutIconResource#writeToParcel(android.os.Parcel,int)");
        }
    }

    private String mAction;
    private android.net.Uri mData;
    private String mType;
    private String mPackage;
    private ComponentName mComponent;
    private int mFlags;
    private java.util.Set<String> mCategories;

    @Override
    public String toString() {
        StringBuilder b = new StringBuilder(128).append("Intent {");
        if (mAction != null) {
            b.append(" act=").append(mAction);
        }
        if (mCategories != null) {
            b.append(" cat=").append(mCategories);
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
        return b.append(" }").toString();
    }
}
