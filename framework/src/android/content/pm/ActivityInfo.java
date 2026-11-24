package android.content.pm;

/**
 * An {@code <activity>} or {@code <activity-alias>} of a manifest: plain data. Parcels its
 * own and its component fields; the applicationInfo and windowLayout are not parceled.
 */
public class ActivityInfo extends android.content.pm.ComponentInfo implements android.os.Parcelable {
    public static final int COLOR_MODE_DEFAULT = 0;
    public static final int COLOR_MODE_HDR = 2;
    public static final int COLOR_MODE_WIDE_COLOR_GAMUT = 1;
    public static final int CONFIG_ASSETS_PATHS = -2147483648;
    public static final int CONFIG_COLOR_MODE = 16384;
    public static final int CONFIG_DENSITY = 4096;
    public static final int CONFIG_FONT_SCALE = 1073741824;
    public static final int CONFIG_FONT_WEIGHT_ADJUSTMENT = 268435456;
    public static final int CONFIG_GRAMMATICAL_GENDER = 32768;
    public static final int CONFIG_KEYBOARD = 16;
    public static final int CONFIG_KEYBOARD_HIDDEN = 32;
    public static final int CONFIG_LAYOUT_DIRECTION = 8192;
    public static final int CONFIG_LOCALE = 4;
    public static final int CONFIG_MCC = 1;
    public static final int CONFIG_MNC = 2;
    public static final int CONFIG_NAVIGATION = 64;
    public static final int CONFIG_ORIENTATION = 128;
    public static final int CONFIG_RESOURCES_UNUSED = 134217728;
    public static final int CONFIG_SCREEN_LAYOUT = 256;
    public static final int CONFIG_SCREEN_SIZE = 1024;
    public static final int CONFIG_SMALLEST_SCREEN_SIZE = 2048;
    public static final int CONFIG_TOUCHSCREEN = 8;
    public static final int CONFIG_UI_MODE = 512;
    public static final android.os.Parcelable.Creator<android.content.pm.ActivityInfo> CREATOR =
            new android.os.Parcelable.Creator<>() {
                @Override
                public ActivityInfo createFromParcel(android.os.Parcel in) {
                    ActivityInfo a = new ActivityInfo();
                    a.readItem(in);
                    a.processName = in.readString();
                    a.splitName = in.readString();
                    a.attributionTags = in.createStringArray();
                    a.descriptionRes = in.readInt();
                    a.enabled = in.readInt() != 0;
                    a.exported = in.readInt() != 0;
                    a.directBootAware = in.readInt() != 0;
                    a.theme = in.readInt();
                    a.launchMode = in.readInt();
                    a.documentLaunchMode = in.readInt();
                    a.permission = in.readString();
                    a.taskAffinity = in.readString();
                    a.targetActivity = in.readString();
                    a.parentActivityName = in.readString();
                    a.flags = in.readInt();
                    a.screenOrientation = in.readInt();
                    a.configChanges = in.readInt();
                    a.softInputMode = in.readInt();
                    a.uiOptions = in.readInt();
                    a.maxRecents = in.readInt();
                    a.persistableMode = in.readInt();
                    a.colorMode = in.readInt();
                    a.requiredDisplayCategory = in.readString();
                    a.maxAspectRatio = in.readFloat();
                    a.minAspectRatio = in.readFloat();
                    a.resizeable = in.readInt() != 0;
                    return a;
                }
                @Override
                public ActivityInfo[] newArray(int size) {
                    return new ActivityInfo[size];
                }
            };
    public static final int DOCUMENT_LAUNCH_ALWAYS = 2;
    public static final int DOCUMENT_LAUNCH_INTO_EXISTING = 1;
    public static final int DOCUMENT_LAUNCH_NEVER = 3;
    public static final int DOCUMENT_LAUNCH_NONE = 0;
    public static final int FLAG_ALLOW_TASK_REPARENTING = 64;
    public static final int FLAG_ALLOW_UNTRUSTED_ACTIVITY_EMBEDDING = 268435456;
    public static final int FLAG_ALWAYS_RETAIN_TASK_STATE = 8;
    public static final int FLAG_AUTO_REMOVE_FROM_RECENTS = 8192;
    public static final int FLAG_CLEAR_TASK_ON_LAUNCH = 4;
    public static final int FLAG_ENABLE_VR_MODE = 32768;
    public static final int FLAG_EXCLUDE_FROM_RECENTS = 32;
    public static final int FLAG_FINISH_ON_CLOSE_SYSTEM_DIALOGS = 256;
    public static final int FLAG_FINISH_ON_TASK_LAUNCH = 2;
    public static final int FLAG_HARDWARE_ACCELERATED = 512;
    public static final int FLAG_IMMERSIVE = 2048;
    public static final int FLAG_MULTIPROCESS = 1;
    public static final int FLAG_NO_HISTORY = 128;
    public static final int FLAG_PREFER_MINIMAL_POST_PROCESSING = 33554432;
    public static final int FLAG_RELINQUISH_TASK_IDENTITY = 4096;
    public static final int FLAG_RESUME_WHILE_PAUSING = 16384;
    public static final int FLAG_SINGLE_USER = 1073741824;
    public static final int FLAG_STATE_NOT_NEEDED = 16;
    public static final int LAUNCH_MULTIPLE = 0;
    public static final int LAUNCH_SINGLE_INSTANCE = 3;
    public static final int LAUNCH_SINGLE_INSTANCE_PER_TASK = 4;
    public static final int LAUNCH_SINGLE_TASK = 2;
    public static final int LAUNCH_SINGLE_TOP = 1;
    public static final int PERSIST_ACROSS_REBOOTS = 2;
    public static final int PERSIST_NEVER = 1;
    public static final int PERSIST_ROOT_ONLY = 0;
    public static final int SCREEN_ORIENTATION_BEHIND = 3;
    public static final int SCREEN_ORIENTATION_FULL_SENSOR = 10;
    public static final int SCREEN_ORIENTATION_FULL_USER = 13;
    public static final int SCREEN_ORIENTATION_LANDSCAPE = 0;
    public static final int SCREEN_ORIENTATION_LOCKED = 14;
    public static final int SCREEN_ORIENTATION_NOSENSOR = 5;
    public static final int SCREEN_ORIENTATION_PORTRAIT = 1;
    public static final int SCREEN_ORIENTATION_REVERSE_LANDSCAPE = 8;
    public static final int SCREEN_ORIENTATION_REVERSE_PORTRAIT = 9;
    public static final int SCREEN_ORIENTATION_SENSOR = 4;
    public static final int SCREEN_ORIENTATION_SENSOR_LANDSCAPE = 6;
    public static final int SCREEN_ORIENTATION_SENSOR_PORTRAIT = 7;
    public static final int SCREEN_ORIENTATION_UNSPECIFIED = -1;
    public static final int SCREEN_ORIENTATION_USER = 2;
    public static final int SCREEN_ORIENTATION_USER_LANDSCAPE = 11;
    public static final int SCREEN_ORIENTATION_USER_PORTRAIT = 12;
    public static final int UIOPTION_SPLIT_ACTION_BAR_WHEN_NARROW = 1;
    public int colorMode;
    public int configChanges;
    public int documentLaunchMode;
    public int flags;
    public int launchMode;
    public int maxRecents;
    public String parentActivityName;
    public String permission;
    public int persistableMode = PERSIST_ROOT_ONLY;
    public String requiredDisplayCategory;
    public int screenOrientation = SCREEN_ORIENTATION_UNSPECIFIED;
    public int softInputMode;
    public String targetActivity;
    public String taskAffinity;
    public int theme;
    public int uiOptions;
    public android.content.pm.ActivityInfo.WindowLayout windowLayout;
    /**
     * {@code android:maxAspectRatio} and {@code android:minAspectRatio} (long side over short
     * side; 0 when unset), the activity's or else the application's. Hidden on Android
     * ({@code getMaxAspectRatio}); the window sizes by them.
     */
    @droiduin.Internal
    public float maxAspectRatio;
    @droiduin.Internal
    public float minAspectRatio;
    /**
     * {@code android:resizeableActivity}, the activity's or else the application's; by default
     * true from target SDK 24 (AOSP {@code resizeMode}).
     */
    @droiduin.Internal
    public boolean resizeable = true;
    public ActivityInfo() {

    }
    public ActivityInfo(android.content.pm.ActivityInfo p0) {
        super(p0);
        colorMode = p0.colorMode;
        configChanges = p0.configChanges;
        documentLaunchMode = p0.documentLaunchMode;
        flags = p0.flags;
        launchMode = p0.launchMode;
        maxRecents = p0.maxRecents;
        parentActivityName = p0.parentActivityName;
        permission = p0.permission;
        persistableMode = p0.persistableMode;
        requiredDisplayCategory = p0.requiredDisplayCategory;
        screenOrientation = p0.screenOrientation;
        softInputMode = p0.softInputMode;
        targetActivity = p0.targetActivity;
        taskAffinity = p0.taskAffinity;
        theme = p0.theme;
        uiOptions = p0.uiOptions;
        windowLayout = p0.windowLayout;
        maxAspectRatio = p0.maxAspectRatio;
        minAspectRatio = p0.minAspectRatio;
        resizeable = p0.resizeable;
    }
    public int describeContents() {
        return 0;
    }
    @Override
    public void writeToParcel(android.os.Parcel p0, int p1) {
        super.writeToParcel(p0, p1);
        p0.writeString(processName);
        p0.writeString(splitName);
        p0.writeStringArray(attributionTags);
        p0.writeInt(descriptionRes);
        p0.writeInt(enabled ? 1 : 0);
        p0.writeInt(exported ? 1 : 0);
        p0.writeInt(directBootAware ? 1 : 0);
        p0.writeInt(theme);
        p0.writeInt(launchMode);
        p0.writeInt(documentLaunchMode);
        p0.writeString(permission);
        p0.writeString(taskAffinity);
        p0.writeString(targetActivity);
        p0.writeString(parentActivityName);
        p0.writeInt(flags);
        p0.writeInt(screenOrientation);
        p0.writeInt(configChanges);
        p0.writeInt(softInputMode);
        p0.writeInt(uiOptions);
        p0.writeInt(maxRecents);
        p0.writeInt(persistableMode);
        p0.writeInt(colorMode);
        p0.writeString(requiredDisplayCategory);
        p0.writeFloat(maxAspectRatio);
        p0.writeFloat(minAspectRatio);
        p0.writeInt(resizeable ? 1 : 0);
    }
    public void dump(android.util.Printer p0, String p1) {
        throw new droiduin.NotImplemented("android.content.pm.ActivityInfo#dump(android.util.Printer,java.lang.String)");
    }
    public java.util.Set<java.lang.String> getKnownActivityEmbeddingCerts() {
        throw new droiduin.NotImplemented("android.content.pm.ActivityInfo#getKnownActivityEmbeddingCerts()");
    }
    public final int getThemeResource() {
        return theme != 0 ? theme : applicationInfo != null ? applicationInfo.theme : 0;
    }
    public static final class WindowLayout {
        public final int gravity;
        public final int height;
        public final float heightFraction;
        public final int minHeight;
        public final int minWidth;
        public final int width;
        public final float widthFraction;
        public WindowLayout(int p0, float p1, int p2, float p3, int p4, int p5, int p6) {
            throw new droiduin.NotImplemented("android.content.pm.ActivityInfo.WindowLayout#<init>(int,float,int,float,int,int,int)");
        }
    }
}
