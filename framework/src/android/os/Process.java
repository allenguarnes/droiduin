package android.os;

public class Process {
    // Droiduin: the name of this app process (set by the launcher): the package name for the
    // main one, else its android:process name (droiduin.app.Processes).
    private static volatile String sProcessName;

    @droiduin.Internal
    public static void setProcessName(String name) {
        sProcessName = name;
    }

    public static final int BLUETOOTH_UID = 1002;
    public static final int FIRST_APPLICATION_UID = 10000;
    public static final int INVALID_PID = -1;
    public static final int INVALID_UID = -1;
    public static final int LAST_APPLICATION_UID = 19999;
    public static final int PHONE_UID = 1001;
    public static final int ROOT_UID = 0;
    public static final int SHELL_UID = 2000;
    public static final int SIGNAL_KILL = 9;
    public static final int SIGNAL_QUIT = 3;
    public static final int SIGNAL_USR1 = 10;
    public static final int SYSTEM_UID = 1000;
    public static final int THREAD_PRIORITY_AUDIO = -16;
    public static final int THREAD_PRIORITY_BACKGROUND = 10;
    public static final int THREAD_PRIORITY_DEFAULT = 0;
    public static final int THREAD_PRIORITY_DISPLAY = -4;
    public static final int THREAD_PRIORITY_FOREGROUND = -2;
    public static final int THREAD_PRIORITY_LESS_FAVORABLE = 1;
    public static final int THREAD_PRIORITY_LOWEST = 19;
    public static final int THREAD_PRIORITY_MORE_FAVORABLE = -1;
    public static final int THREAD_PRIORITY_URGENT_AUDIO = -19;
    public static final int THREAD_PRIORITY_URGENT_DISPLAY = -8;
    public static final int THREAD_PRIORITY_VIDEO = -10;
    public static final int WIFI_UID = 1010;
    public Process() {
        throw new droiduin.NotImplemented("android.os.Process#<init>()");
    }
    public static final int getAppUidForSdkSandboxUid(int p0) {
        throw new droiduin.NotImplemented("android.os.Process#getAppUidForSdkSandboxUid(int)");
    }
    public static final long getElapsedCpuTime() {
        return ProcessHandle.current().info().totalCpuDuration()
                .map(java.time.Duration::toMillis).orElse(0L);
    }
    public static final int[] getExclusiveCores() {
        throw new droiduin.NotImplemented("android.os.Process#getExclusiveCores()");
    }
    public static final int getGidForName(String p0) {
        throw new droiduin.NotImplemented("android.os.Process#getGidForName(java.lang.String)");
    }
    public static final int getSdkSandboxUidForAppUid(int p0) {
        throw new droiduin.NotImplemented("android.os.Process#getSdkSandboxUidForAppUid(int)");
    }
    public static long getStartElapsedRealtime() {
        return getStartUptimeMillis();
    }
    public static long getStartRequestedElapsedRealtime() {
        return getStartUptimeMillis();
    }
    public static long getStartRequestedUptimeMillis() {
        return getStartUptimeMillis();
    }
    public static long getStartUptimeMillis() {
        // The JVM start, on the uptimeMillis clock (elapsedRealtime is the same clock here).
        return SystemClock.uptimeMillis()
                - java.lang.management.ManagementFactory.getRuntimeMXBean().getUptime();
    }
    public static final int getThreadPriority(int p0) throws java.lang.IllegalArgumentException {
        return THREAD_PRIORITY_DEFAULT; // setThreadPriority is ignored (see below)
    }
    public static final int getUidForName(String p0) {
        throw new droiduin.NotImplemented("android.os.Process#getUidForName(java.lang.String)");
    }
    public static final boolean is64Bit() {
        return System.getProperty("os.arch").contains("64");
    }
    public static boolean isApplicationUid(int p0) {
        int appId = p0 % 100000; // UserHandle.PER_USER_RANGE
        return appId >= FIRST_APPLICATION_UID && appId <= LAST_APPLICATION_UID;
    }
    public static final boolean isIsolated() {
        return isIsolatedUid(myUid()); // an isolated service's process (droiduin.app.Processes)
    }
    public static final boolean isIsolatedUid(int p0) {
        int appId = p0 % 100000; // isolated and app-zygote isolated uids, as in AOSP
        return appId >= 90000 && appId <= 99999;
    }
    public static final boolean isSdkSandbox() {
        return false;
    }
    public static final boolean isSdkSandboxUid(int p0) {
        int appId = p0 % 100000; // AOSP FIRST_SDK_SANDBOX_UID..LAST_SDK_SANDBOX_UID
        return appId >= 20000 && appId <= 29999;
    }
    public static final void killProcess(int p0) {
        sendSignal(p0, SIGNAL_KILL);
    }
    public static final int myPid() {
        return (int) ProcessHandle.current().pid();
    }
    public static String myProcessName() {
        return sProcessName;
    }
    public static final int myTid() {
        // The Linux thread id, as on Android: /proc/thread-self links to <pid>/task/<tid>.
        try {
            return Integer.parseInt(java.nio.file.Files.readSymbolicLink(
                    java.nio.file.Path.of("/proc/thread-self")).getFileName().toString());
        } catch (java.io.IOException | NumberFormatException e) {
            throw new IllegalStateException("no /proc/thread-self", e);
        }
    }
    public static final int myUid() {
        return MY_UID;
    }

    /**
     * The package's uid, given at install (packages.list) and passed by the launcher;
     * FIRST_APPLICATION_UID for an APK file run without an install.
     */
    private static final int MY_UID = Integer.getInteger("droiduin.uid", FIRST_APPLICATION_UID);
    public static android.os.UserHandle myUserHandle() {
        return UserHandle.of(UserHandle.getUserId(myUid()));
    }
    /**
     * SIGKILL to this process ends it at once ({@link droiduin.app.Processes#end}: no shutdown
     * hooks, status 137, as the kernel ends it); SIGUSR1 to it is ignored (ART's GC request; it would end HotSpot); any other
     * signal goes to the app's own processes only, through their supervisor
     * ({@link droiduin.app.Processes}).
     */
    public static final void sendSignal(int p0, int p1) {
        if (p0 == myPid()) {
            if (p1 == SIGNAL_KILL) {
                droiduin.app.Processes.exiting(128 + SIGNAL_KILL);
                droiduin.app.Processes.end(128 + SIGNAL_KILL);
                Runtime.getRuntime().halt(128 + SIGNAL_KILL);
            } else if (p1 == SIGNAL_USR1) {
                return;
            }
        }
        if (!droiduin.app.Processes.signal(p0, p1)) {
            android.util.Log.w("Process", "Cannot send signal " + p1 + " to " + p0);
        }
    }
    // ponytail: priorities are accepted and ignored (all app threads share the host default);
    // map to setpriority(2) through a native if scheduling ever matters.
    public static final void setThreadPriority(int tid, int priority) throws java.lang.IllegalArgumentException, java.lang.SecurityException {
        if (priority < THREAD_PRIORITY_URGENT_AUDIO - 1 || priority > THREAD_PRIORITY_LOWEST) {
            throw new IllegalArgumentException("priority " + priority);
        }
    }
    public static final void setThreadPriority(int priority) throws java.lang.IllegalArgumentException, java.lang.SecurityException {
        setThreadPriority(0, priority);
    }
    @Deprecated public static final boolean supportsProcesses() {
        return true;
    }
}
