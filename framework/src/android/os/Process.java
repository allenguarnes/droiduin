package android.os;

public class Process {
    // Droiduin: the app is one host process; its name is the package name (set by the
    // launcher), as for an Android app without android:process.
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
        throw new droiduin.NotImplemented("android.os.Process#getElapsedCpuTime()");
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
        throw new droiduin.NotImplemented("android.os.Process#getStartElapsedRealtime()");
    }
    public static long getStartRequestedElapsedRealtime() {
        throw new droiduin.NotImplemented("android.os.Process#getStartRequestedElapsedRealtime()");
    }
    public static long getStartRequestedUptimeMillis() {
        throw new droiduin.NotImplemented("android.os.Process#getStartRequestedUptimeMillis()");
    }
    public static long getStartUptimeMillis() {
        throw new droiduin.NotImplemented("android.os.Process#getStartUptimeMillis()");
    }
    public static final int getThreadPriority(int p0) throws java.lang.IllegalArgumentException {
        throw new droiduin.NotImplemented("android.os.Process#getThreadPriority(int)");
    }
    public static final int getUidForName(String p0) {
        throw new droiduin.NotImplemented("android.os.Process#getUidForName(java.lang.String)");
    }
    public static final boolean is64Bit() {
        throw new droiduin.NotImplemented("android.os.Process#is64Bit()");
    }
    public static boolean isApplicationUid(int p0) {
        throw new droiduin.NotImplemented("android.os.Process#isApplicationUid(int)");
    }
    public static final boolean isIsolated() {
        throw new droiduin.NotImplemented("android.os.Process#isIsolated()");
    }
    public static final boolean isIsolatedUid(int p0) {
        throw new droiduin.NotImplemented("android.os.Process#isIsolatedUid(int)");
    }
    public static final boolean isSdkSandbox() {
        throw new droiduin.NotImplemented("android.os.Process#isSdkSandbox()");
    }
    public static final boolean isSdkSandboxUid(int p0) {
        throw new droiduin.NotImplemented("android.os.Process#isSdkSandboxUid(int)");
    }
    public static final void killProcess(int p0) {
        throw new droiduin.NotImplemented("android.os.Process#killProcess(int)");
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
        // One app per process: the uid ApplicationInfo reports (Process.FIRST_APPLICATION_UID).
        return FIRST_APPLICATION_UID;
    }
    public static android.os.UserHandle myUserHandle() {
        throw new droiduin.NotImplemented("android.os.Process#myUserHandle()");
    }
    public static final void sendSignal(int p0, int p1) {
        throw new droiduin.NotImplemented("android.os.Process#sendSignal(int,int)");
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
        throw new droiduin.NotImplemented("android.os.Process#supportsProcesses()");
    }
}
