package android.app;

/**
 * The {@code activity} service, answering for this process only: there is no activity
 * manager. Memory classes come from the JVM's maximum heap, memory info from
 * {@code /proc/meminfo}; the one running process is this one (foreground while an Activity
 * is resumed); the app's one task is not reported as tasks.
 */
public class ActivityManager {
    public static final String ACTION_REPORT_HEAP_LIMIT = "android.app.action.REPORT_HEAP_LIMIT";
    public static final int LOCK_TASK_MODE_LOCKED = 1;
    public static final int LOCK_TASK_MODE_NONE = 0;
    public static final int LOCK_TASK_MODE_PINNED = 2;
    public static final String META_HOME_ALTERNATE = "android.app.home.alternate";
    public static final int MOVE_TASK_NO_USER_ACTION = 2;
    public static final int MOVE_TASK_WITH_HOME = 1;
    public static final int RECENT_IGNORE_UNAVAILABLE = 2;
    public static final int RECENT_WITH_EXCLUDED = 1;
    private ActivityManager(android.content.Context context) {
        mContext = context;
    }
    public int addAppTask(android.app.Activity p0, android.content.Intent p1, android.app.ActivityManager.TaskDescription p2, android.graphics.Bitmap p3) {
        throw new droiduin.NotImplemented("android.app.ActivityManager#addAppTask(android.app.Activity,android.content.Intent,android.app.ActivityManager.TaskDescription,android.graphics.Bitmap)");
    }
    public void addApplicationStartInfoCompletionListener(java.util.concurrent.Executor p0, java.util.function.Consumer<android.app.ApplicationStartInfo> p1) {
        // No start records are kept, so none ever completes.
        java.util.Objects.requireNonNull(p0);
        java.util.Objects.requireNonNull(p1);
    }
    public void addStartInfoTimestamp(int p0, long p1) {
        // No start records are kept.
    }
    public void appNotResponding(String p0) {
        throw new droiduin.NotImplemented("android.app.ActivityManager#appNotResponding(java.lang.String)");
    }
    public boolean clearApplicationUserData() {
        return false; // only the user clears app data ({@code droiduin clear-data})
    }
    public void clearWatchHeapLimit() {
        throw new droiduin.NotImplemented("android.app.ActivityManager#clearWatchHeapLimit()");
    }
    public void dumpPackageState(java.io.FileDescriptor p0, String p1) {
        throw new droiduin.NotImplemented("android.app.ActivityManager#dumpPackageState(java.io.FileDescriptor,java.lang.String)");
    }
    public android.util.Size getAppTaskThumbnailSize() {
        throw new droiduin.NotImplemented("android.app.ActivityManager#getAppTaskThumbnailSize()");
    }
    public java.util.List<android.app.ActivityManager.AppTask> getAppTasks() {
        return new java.util.ArrayList<>();
    }
    /**
     * The input hardware of the app's configuration (AOSP ActivityTaskManagerService
     * getDeviceConfigurationInfo) and OpenGL ES 3.2, what the host's libGLESv2 (Mesa, NVIDIA)
     * gives the app through EGL14.
     */
    public android.content.pm.ConfigurationInfo getDeviceConfigurationInfo() {
        android.content.res.Configuration c = mContext.getResources().getConfiguration();
        android.content.pm.ConfigurationInfo info = new android.content.pm.ConfigurationInfo();
        info.reqTouchScreen = c.touchscreen;
        info.reqKeyboardType = c.keyboard;
        info.reqNavigation = c.navigation;
        if (c.navigation == android.content.res.Configuration.NAVIGATION_DPAD
                || c.navigation == android.content.res.Configuration.NAVIGATION_TRACKBALL) {
            info.reqInputFeatures |= android.content.pm.ConfigurationInfo.INPUT_FEATURE_FIVE_WAY_NAV;
        }
        if (c.keyboard != android.content.res.Configuration.KEYBOARD_UNDEFINED
                && c.keyboard != android.content.res.Configuration.KEYBOARD_NOKEYS) {
            info.reqInputFeatures |= android.content.pm.ConfigurationInfo.INPUT_FEATURE_HARD_KEYBOARD;
        }
        info.reqGlEsVersion = 0x30002;
        return info;
    }
    public java.util.List<android.app.ApplicationExitInfo> getHistoricalProcessExitReasons(String p0, int p1, int p2) {
        return new java.util.ArrayList<>(); // no exit records are kept
    }
    public java.util.List<android.app.ApplicationStartInfo> getHistoricalProcessStartReasons(int p0) {
        return new java.util.ArrayList<>(); // no start records are kept
    }
    public int getLargeMemoryClass() {
        // The app's real limit: 512 MB unless the user raised it (droiduin's -Xmx).
        return Math.max(getMemoryClass(), heapMegabytes());
    }
    public int getLauncherLargeIconDensity() {
        return mContext.getResources().getDisplayMetrics().densityDpi;
    }
    public int getLauncherLargeIconSize() {
        return Math.round(48 * mContext.getResources().getDisplayMetrics().density);
    }
    public int getLockTaskModeState() {
        return LOCK_TASK_MODE_NONE;
    }
    public int getMemoryClass() {
        // A phone's heap limits are 128-512 MB; the JVM's may be gigabytes.
        return Math.max(16, Math.min(heapMegabytes(), 256));
    }
    public void getMemoryInfo(android.app.ActivityManager.MemoryInfo p0) {
        long total = 0;
        long available = 0;
        try {
            for (String line : java.nio.file.Files.readAllLines(
                    java.nio.file.Paths.get("/proc/meminfo"))) {
                if (line.startsWith("MemTotal:")) {
                    total = kilobytes(line) * 1024;
                } else if (line.startsWith("MemAvailable:")) {
                    available = kilobytes(line) * 1024;
                }
            }
        } catch (java.io.IOException | RuntimeException e) {
            total = Runtime.getRuntime().maxMemory();
            available = total - Runtime.getRuntime().totalMemory()
                    + Runtime.getRuntime().freeMemory();
        }
        p0.totalMem = p0.advertisedMem = total;
        p0.availMem = available;
        p0.threshold = total / 16;
        p0.lowMemory = available < p0.threshold;
    }
    public static void getMyMemoryState(android.app.ActivityManager.RunningAppProcessInfo p0) {
        p0.pid = android.os.Process.myPid();
        p0.uid = android.os.Process.myUid();
        p0.processName = android.os.Process.myProcessName();
        p0.importance = droiduin.app.ActivityTask.hasResumed()
                ? RunningAppProcessInfo.IMPORTANCE_FOREGROUND
                : RunningAppProcessInfo.IMPORTANCE_CACHED;
        p0.lastTrimLevel = 0;
        p0.importanceReasonCode = RunningAppProcessInfo.REASON_UNKNOWN;
    }
    /**
     * The memory of each process in {@code p0}: this process's as {@link
     * android.os.Debug#getMemoryInfo} gives it; any other process's stays empty (zeros), as
     * Android answers an app for processes it may not see.
     */
    public android.os.Debug.MemoryInfo[] getProcessMemoryInfo(int[] p0) {
        android.os.Debug.MemoryInfo[] out = new android.os.Debug.MemoryInfo[p0.length];
        int self = android.os.Process.myPid();
        for (int i = 0; i < p0.length; i++) {
            out[i] = new android.os.Debug.MemoryInfo();
            if (p0[i] == self) {
                android.os.Debug.getMemoryInfo(out[i]);
            }
        }
        return out;
    }
    public java.util.List<android.app.ActivityManager.ProcessErrorStateInfo> getProcessesInErrorState() {
        return null; // none, as Android reports it
    }
    @Deprecated public java.util.List<android.app.ActivityManager.RecentTaskInfo> getRecentTasks(int p0, int p1) throws java.lang.SecurityException {
        throw new droiduin.NotImplemented("android.app.ActivityManager#getRecentTasks(int,int)");
    }
    public java.util.List<android.app.ActivityManager.RunningAppProcessInfo> getRunningAppProcesses() {
        RunningAppProcessInfo info = new RunningAppProcessInfo(
                android.os.Process.myProcessName(), android.os.Process.myPid(),
                new String[] {mContext.getPackageName()});
        getMyMemoryState(info);
        java.util.ArrayList<RunningAppProcessInfo> list = new java.util.ArrayList<>();
        list.add(info);
        return list;
    }
    public android.app.PendingIntent getRunningServiceControlPanel(android.content.ComponentName p0) throws java.lang.SecurityException {
        throw new droiduin.NotImplemented("android.app.ActivityManager#getRunningServiceControlPanel(android.content.ComponentName)");
    }
    @Deprecated public java.util.List<android.app.ActivityManager.RunningServiceInfo> getRunningServices(int p0) throws java.lang.SecurityException {
        return new java.util.ArrayList<>(); // ponytail: the app's own services are not listed
    }
    @Deprecated public java.util.List<android.app.ActivityManager.RunningTaskInfo> getRunningTasks(int p0) throws java.lang.SecurityException {
        return new java.util.ArrayList<>();
    }
    /**
     * Whether {@code intent}'s activity may start on display {@code displayId}: the one display
     * (as DisplayManager lists it) takes any; AOSP refuses a display that does not exist.
     */
    public boolean isActivityStartAllowedOnDisplay(android.content.Context context, int displayId, android.content.Intent intent) {
        return displayId == android.view.Display.DEFAULT_DISPLAY;
    }
    /** The user's "Background activity" switch for this app, off: restricted. */
    public boolean isBackgroundRestricted() {
        return droiduin.app.Processes.backgroundRestricted();
    }
    @Deprecated public boolean isInLockTaskMode() {
        return false;
    }
    public static boolean isLowMemoryKillReportSupported() {
        return false;
    }
    public boolean isLowRamDevice() {
        return false;
    }
    @Deprecated public static boolean isRunningInTestHarness() {
        return false;
    }
    public static boolean isRunningInUserTestHarness() {
        return false; // AOSP reads persist.sys.test_harness, never set here
    }
    public static boolean isUserAMonkey() {
        return false;
    }
    public void killBackgroundProcesses(String p0) {
    }
    public void moveTaskToFront(int p0, int p1) {
        throw new droiduin.NotImplemented("android.app.ActivityManager#moveTaskToFront(int,int)");
    }
    public void moveTaskToFront(int p0, int p1, android.os.Bundle p2) {
        throw new droiduin.NotImplemented("android.app.ActivityManager#moveTaskToFront(int,int,android.os.Bundle)");
    }
    public void removeApplicationStartInfoCompletionListener(java.util.function.Consumer<android.app.ApplicationStartInfo> p0) {
        java.util.Objects.requireNonNull(p0);
    }
    @Deprecated public void restartPackage(String p0) {
        throw new droiduin.NotImplemented("android.app.ActivityManager#restartPackage(java.lang.String)");
    }
    public void setProcessStateSummary(byte[] p0) {
    }
    public static void setVrThread(int p0) {
        throw new droiduin.NotImplemented("android.app.ActivityManager#setVrThread(int)");
    }
    public void setWatchHeapLimit(long p0) {
        throw new droiduin.NotImplemented("android.app.ActivityManager#setWatchHeapLimit(long)");
    }
    public static class AppTask {
        AppTask() {
        }
        public void finishAndRemoveTask() {
            throw new droiduin.NotImplemented("android.app.ActivityManager.AppTask#finishAndRemoveTask()");
        }
        public android.app.ActivityManager.RecentTaskInfo getTaskInfo() {
            throw new droiduin.NotImplemented("android.app.ActivityManager.AppTask#getTaskInfo()");
        }
        public void moveToFront() {
            throw new droiduin.NotImplemented("android.app.ActivityManager.AppTask#moveToFront()");
        }
        public void setExcludeFromRecents(boolean p0) {
            throw new droiduin.NotImplemented("android.app.ActivityManager.AppTask#setExcludeFromRecents(boolean)");
        }
        public void startActivity(android.content.Context p0, android.content.Intent p1, android.os.Bundle p2) {
            throw new droiduin.NotImplemented("android.app.ActivityManager.AppTask#startActivity(android.content.Context,android.content.Intent,android.os.Bundle)");
        }
    }
    public static class MemoryInfo implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.app.ActivityManager.MemoryInfo> CREATOR = null;
        public long advertisedMem;
        public long availMem;
        public boolean lowMemory;
        public long threshold;
        public long totalMem;
        public MemoryInfo() {
        }
        public int describeContents() {
            throw new droiduin.NotImplemented("android.app.ActivityManager.MemoryInfo#describeContents()");
        }
        public void readFromParcel(android.os.Parcel p0) {
            throw new droiduin.NotImplemented("android.app.ActivityManager.MemoryInfo#readFromParcel(android.os.Parcel)");
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.app.ActivityManager.MemoryInfo#writeToParcel(android.os.Parcel,int)");
        }
    }
    public static class ProcessErrorStateInfo implements android.os.Parcelable {
        public static final int CRASHED = 1;
        public static final android.os.Parcelable.Creator<android.app.ActivityManager.ProcessErrorStateInfo> CREATOR = null;
        public static final int NOT_RESPONDING = 2;
        public static final int NO_ERROR = 0;
        public int condition;
        public byte[] crashData;
        public String longMsg;
        public int pid;
        public String processName;
        public String shortMsg;
        public String stackTrace;
        public String tag;
        public int uid;
        public ProcessErrorStateInfo() {
            throw new droiduin.NotImplemented("android.app.ActivityManager.ProcessErrorStateInfo#<init>()");
        }
        public int describeContents() {
            throw new droiduin.NotImplemented("android.app.ActivityManager.ProcessErrorStateInfo#describeContents()");
        }
        public void readFromParcel(android.os.Parcel p0) {
            throw new droiduin.NotImplemented("android.app.ActivityManager.ProcessErrorStateInfo#readFromParcel(android.os.Parcel)");
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.app.ActivityManager.ProcessErrorStateInfo#writeToParcel(android.os.Parcel,int)");
        }
    }
    public static class RecentTaskInfo extends android.app.TaskInfo implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.app.ActivityManager.RecentTaskInfo> CREATOR = null;
        @Deprecated public int affiliatedTaskId;
        @Deprecated public CharSequence description;
        @Deprecated public int id;
        @Deprecated public int persistentId;
        public RecentTaskInfo() {
            throw new droiduin.NotImplemented("android.app.ActivityManager.RecentTaskInfo#<init>()");
        }
        public int describeContents() {
            throw new droiduin.NotImplemented("android.app.ActivityManager.RecentTaskInfo#describeContents()");
        }
        public void readFromParcel(android.os.Parcel p0) {
            throw new droiduin.NotImplemented("android.app.ActivityManager.RecentTaskInfo#readFromParcel(android.os.Parcel)");
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.app.ActivityManager.RecentTaskInfo#writeToParcel(android.os.Parcel,int)");
        }
    }
    public static class RunningAppProcessInfo implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.app.ActivityManager.RunningAppProcessInfo> CREATOR = null;
        @Deprecated public static final int IMPORTANCE_BACKGROUND = 400;
        public static final int IMPORTANCE_CACHED = 400;
        public static final int IMPORTANCE_CANT_SAVE_STATE = 350;
        @Deprecated public static final int IMPORTANCE_EMPTY = 500;
        public static final int IMPORTANCE_FOREGROUND = 100;
        public static final int IMPORTANCE_FOREGROUND_SERVICE = 125;
        public static final int IMPORTANCE_GONE = 1000;
        public static final int IMPORTANCE_PERCEPTIBLE = 230;
        public static final int IMPORTANCE_PERCEPTIBLE_PRE_26 = 130;
        public static final int IMPORTANCE_SERVICE = 300;
        public static final int IMPORTANCE_TOP_SLEEPING = 325;
        @Deprecated public static final int IMPORTANCE_TOP_SLEEPING_PRE_28 = 150;
        public static final int IMPORTANCE_VISIBLE = 200;
        public static final int REASON_PROVIDER_IN_USE = 1;
        public static final int REASON_SERVICE_IN_USE = 2;
        public static final int REASON_UNKNOWN = 0;
        public int importance;
        public int importanceReasonCode;
        public android.content.ComponentName importanceReasonComponent;
        public int importanceReasonPid;
        public int lastTrimLevel;
        public int lru;
        public int pid;
        public String[] pkgList;
        public String processName;
        public int uid;
        public RunningAppProcessInfo() {
            importance = IMPORTANCE_FOREGROUND;
            importanceReasonCode = REASON_UNKNOWN;
        }
        public RunningAppProcessInfo(String p0, int p1, String[] p2) {
            processName = p0;
            pid = p1;
            pkgList = p2;
            importance = IMPORTANCE_FOREGROUND;
        }
        public int describeContents() {
            throw new droiduin.NotImplemented("android.app.ActivityManager.RunningAppProcessInfo#describeContents()");
        }
        public void readFromParcel(android.os.Parcel p0) {
            throw new droiduin.NotImplemented("android.app.ActivityManager.RunningAppProcessInfo#readFromParcel(android.os.Parcel)");
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.app.ActivityManager.RunningAppProcessInfo#writeToParcel(android.os.Parcel,int)");
        }
    }
    public static class RunningServiceInfo implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.app.ActivityManager.RunningServiceInfo> CREATOR = null;
        public static final int FLAG_FOREGROUND = 2;
        public static final int FLAG_PERSISTENT_PROCESS = 8;
        public static final int FLAG_STARTED = 1;
        public static final int FLAG_SYSTEM_PROCESS = 4;
        public long activeSince;
        public int clientCount;
        public int clientLabel;
        public String clientPackage;
        public int crashCount;
        public int flags;
        public boolean foreground;
        public long lastActivityTime;
        public int pid;
        public String process;
        public long restarting;
        public android.content.ComponentName service;
        public boolean started;
        public int uid;
        public RunningServiceInfo() {
            throw new droiduin.NotImplemented("android.app.ActivityManager.RunningServiceInfo#<init>()");
        }
        public int describeContents() {
            throw new droiduin.NotImplemented("android.app.ActivityManager.RunningServiceInfo#describeContents()");
        }
        public void readFromParcel(android.os.Parcel p0) {
            throw new droiduin.NotImplemented("android.app.ActivityManager.RunningServiceInfo#readFromParcel(android.os.Parcel)");
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.app.ActivityManager.RunningServiceInfo#writeToParcel(android.os.Parcel,int)");
        }
    }
    public static class RunningTaskInfo extends android.app.TaskInfo implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.app.ActivityManager.RunningTaskInfo> CREATOR = null;
        @Deprecated public CharSequence description;
        @Deprecated public int id;
        @Deprecated public int numRunning;
        @Deprecated public android.graphics.Bitmap thumbnail;
        public RunningTaskInfo() {
            throw new droiduin.NotImplemented("android.app.ActivityManager.RunningTaskInfo#<init>()");
        }
        public int describeContents() {
            throw new droiduin.NotImplemented("android.app.ActivityManager.RunningTaskInfo#describeContents()");
        }
        public void readFromParcel(android.os.Parcel p0) {
            throw new droiduin.NotImplemented("android.app.ActivityManager.RunningTaskInfo#readFromParcel(android.os.Parcel)");
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.app.ActivityManager.RunningTaskInfo#writeToParcel(android.os.Parcel,int)");
        }
    }
    /**
     * What an Activity's task looks like in recents: label, icon and colors, stored as given.
     * Parceling throws {@link droiduin.NotImplemented}.
     */
    public static class TaskDescription implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.app.ActivityManager.TaskDescription> CREATOR = null;
        private String mLabel;
        private android.graphics.Bitmap mIcon;
        private int mIconRes;
        private int mPrimaryColor;
        private int mBackgroundColor;
        private int mStatusBarColor;
        private int mNavigationBarColor;

        private TaskDescription(String label, android.graphics.Bitmap icon, int iconRes,
                int primaryColor, int backgroundColor, int statusBarColor,
                int navigationBarColor) {
            mLabel = label;
            mIcon = icon;
            mIconRes = iconRes;
            mPrimaryColor = primaryColor;
            mBackgroundColor = backgroundColor;
            mStatusBarColor = statusBarColor;
            mNavigationBarColor = navigationBarColor;
        }

        /** AOSP: primary and background colors must be opaque (or 0, unset). */
        private static int opaque(int color, String what) {
            if (color != 0 && android.graphics.Color.alpha(color) != 255) {
                throw new RuntimeException("A TaskDescription's " + what
                        + " color should be opaque");
            }
            return color;
        }

        @Deprecated public TaskDescription(String p0, int p1, int p2) {
            this(p0, null, p1, opaque(p2, "primary"), 0, 0, 0);
        }
        @Deprecated public TaskDescription(String p0, int p1) {
            this(p0, p1, 0);
        }
        @Deprecated public TaskDescription(String p0) {
            this(p0, null, 0, 0, 0, 0, 0);
        }
        @Deprecated public TaskDescription() {
            this((String) null);
        }
        @Deprecated public TaskDescription(String p0, android.graphics.Bitmap p1, int p2) {
            this(p0, p1, 0, opaque(p2, "primary"), 0, 0, 0);
        }
        @Deprecated public TaskDescription(String p0, android.graphics.Bitmap p1) {
            this(p0, p1, 0);
        }
        public TaskDescription(android.app.ActivityManager.TaskDescription p0) {
            this(p0.mLabel, p0.mIcon, p0.mIconRes, p0.mPrimaryColor, p0.mBackgroundColor,
                    p0.mStatusBarColor, p0.mNavigationBarColor);
        }
        public int describeContents() {
            return 0;
        }
        public int getBackgroundColor() {
            return mBackgroundColor;
        }
        /** The bitmap icon given; a resource icon is not loaded (null), as Android. */
        @Deprecated public android.graphics.Bitmap getIcon() {
            return mIcon;
        }
        public String getLabel() {
            return mLabel;
        }
        public int getNavigationBarColor() {
            return mNavigationBarColor;
        }
        public int getPrimaryColor() {
            return mPrimaryColor;
        }
        public int getStatusBarColor() {
            return mStatusBarColor;
        }
        public void readFromParcel(android.os.Parcel p0) {
            throw new droiduin.NotImplemented("android.app.ActivityManager.TaskDescription#readFromParcel(android.os.Parcel)");
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.app.ActivityManager.TaskDescription#writeToParcel(android.os.Parcel,int)");
        }
        @Override
        public String toString() {
            return "TaskDescription Label: " + mLabel + " Icon: " + mIcon + " colorPrimary: "
                    + mPrimaryColor + " colorBackground: " + mBackgroundColor
                    + " statusBarColor: " + mStatusBarColor + " navigationBarColor: "
                    + mNavigationBarColor;
        }
        public static final class Builder {
            private String mLabel;
            private int mIconRes;
            private int mPrimaryColor;
            private int mBackgroundColor;
            private int mStatusBarColor;
            private int mNavigationBarColor;

            public Builder() {
            }
            public android.app.ActivityManager.TaskDescription build() {
                return new TaskDescription(mLabel, null, mIconRes, mPrimaryColor,
                        mBackgroundColor, mStatusBarColor, mNavigationBarColor);
            }
            public android.app.ActivityManager.TaskDescription.Builder setBackgroundColor(int p0) {
                mBackgroundColor = opaque(p0, "background");
                return this;
            }
            public android.app.ActivityManager.TaskDescription.Builder setIcon(int p0) {
                mIconRes = p0;
                return this;
            }
            public android.app.ActivityManager.TaskDescription.Builder setLabel(String p0) {
                mLabel = p0;
                return this;
            }
            public android.app.ActivityManager.TaskDescription.Builder setNavigationBarColor(int p0) {
                mNavigationBarColor = p0;
                return this;
            }
            public android.app.ActivityManager.TaskDescription.Builder setPrimaryColor(int p0) {
                mPrimaryColor = opaque(p0, "primary");
                return this;
            }
            public android.app.ActivityManager.TaskDescription.Builder setStatusBarColor(int p0) {
                mStatusBarColor = p0;
                return this;
            }
        }
    }

    private final android.content.Context mContext;

    /** The {@code activity} service of {@code context}. */
    @droiduin.Internal
    public static ActivityManager create(android.content.Context context) {
        return new ActivityManager(context);
    }

    private static int heapMegabytes() {
        long max = Runtime.getRuntime().maxMemory();
        return max == Long.MAX_VALUE ? Integer.MAX_VALUE : (int) (max >> 20);
    }

    /** The number in a {@code /proc/meminfo} line ("MemTotal:  16314764 kB"). */
    private static long kilobytes(String line) {
        String[] parts = line.trim().split("\\s+");
        return Long.parseLong(parts[1]);
    }
}
