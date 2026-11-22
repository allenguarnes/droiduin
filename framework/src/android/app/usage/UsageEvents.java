package android.app.usage;

/**
 * A list of usage events from {@link UsageStatsManager}: always empty here (no usage history
 * is recorded). Parceling is not implemented.
 */
public final class UsageEvents implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.app.usage.UsageEvents> CREATOR = null;
    UsageEvents() {
    }
    public int describeContents() {
        return 0;
    }
    public boolean getNextEvent(android.app.usage.UsageEvents.Event p0) {
        return false;
    }
    public boolean hasNextEvent() {
        return false;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.app.usage.UsageEvents#writeToParcel(android.os.Parcel,int)");
    }
    /** An event; a new one is empty ({@link #NONE}), and none are ever filled in here. */
    public static final class Event {
        public static final int ACTIVITY_PAUSED = 2;
        public static final int ACTIVITY_RESUMED = 1;
        public static final int ACTIVITY_STOPPED = 23;
        public static final int CONFIGURATION_CHANGE = 5;
        public static final int DEVICE_SHUTDOWN = 26;
        public static final int DEVICE_STARTUP = 27;
        public static final int FOREGROUND_SERVICE_START = 19;
        public static final int FOREGROUND_SERVICE_STOP = 20;
        public static final int KEYGUARD_HIDDEN = 18;
        public static final int KEYGUARD_SHOWN = 17;
        @Deprecated public static final int MOVE_TO_BACKGROUND = 2;
        @Deprecated public static final int MOVE_TO_FOREGROUND = 1;
        public static final int NONE = 0;
        public static final int SCREEN_INTERACTIVE = 15;
        public static final int SCREEN_NON_INTERACTIVE = 16;
        public static final int SHORTCUT_INVOCATION = 8;
        public static final int STANDBY_BUCKET_CHANGED = 11;
        public static final int USER_INTERACTION = 7;
        public Event() {
        }
        public int getAppStandbyBucket() {
            return 0;
        }
        public String getClassName() {
            return null;
        }
        public android.content.res.Configuration getConfiguration() {
            return null;
        }
        public int getEventType() {
            return NONE;
        }
        public android.os.PersistableBundle getExtras() {
            return android.os.PersistableBundle.EMPTY;
        }
        public String getPackageName() {
            return null;
        }
        public String getShortcutId() {
            return null;
        }
        public long getTimeStamp() {
            return 0;
        }
    }
}
