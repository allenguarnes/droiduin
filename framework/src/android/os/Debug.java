package android.os;

public final class Debug {
    public static final int SHOW_CLASSLOADER = 2;
    public static final int SHOW_FULL_DETAIL = 1;
    public static final int SHOW_INITIALIZED = 4;
    @Deprecated public static final int TRACE_COUNT_ALLOCS = 1;
    Debug() {
    }
    public static void attachJvmtiAgent(String p0, String p1, ClassLoader p2) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.os.Debug#attachJvmtiAgent(java.lang.String,java.lang.String,java.lang.ClassLoader)");
    }
    @Deprecated public static void changeDebugPort(int p0) {
        throw new droiduin.NotImplemented("android.os.Debug#changeDebugPort(int)");
    }
    public static void dumpHprofData(String p0) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.os.Debug#dumpHprofData(java.lang.String)");
    }
    public static boolean dumpService(String p0, java.io.FileDescriptor p1, String[] p2) {
        throw new droiduin.NotImplemented("android.os.Debug#dumpService(java.lang.String,java.io.FileDescriptor,java.lang.String[])");
    }
    @Deprecated public static void enableEmulatorTraceOutput() {
        throw new droiduin.NotImplemented("android.os.Debug#enableEmulatorTraceOutput()");
    }
    public static int getBinderDeathObjectCount() {
        throw new droiduin.NotImplemented("android.os.Debug#getBinderDeathObjectCount()");
    }
    public static int getBinderLocalObjectCount() {
        throw new droiduin.NotImplemented("android.os.Debug#getBinderLocalObjectCount()");
    }
    public static int getBinderProxyObjectCount() {
        throw new droiduin.NotImplemented("android.os.Debug#getBinderProxyObjectCount()");
    }
    public static int getBinderReceivedTransactions() {
        throw new droiduin.NotImplemented("android.os.Debug#getBinderReceivedTransactions()");
    }
    public static int getBinderSentTransactions() {
        throw new droiduin.NotImplemented("android.os.Debug#getBinderSentTransactions()");
    }
    @Deprecated public static int getGlobalAllocCount() {
        throw new droiduin.NotImplemented("android.os.Debug#getGlobalAllocCount()");
    }
    @Deprecated public static int getGlobalAllocSize() {
        throw new droiduin.NotImplemented("android.os.Debug#getGlobalAllocSize()");
    }
    @Deprecated public static int getGlobalClassInitCount() {
        throw new droiduin.NotImplemented("android.os.Debug#getGlobalClassInitCount()");
    }
    @Deprecated public static int getGlobalClassInitTime() {
        throw new droiduin.NotImplemented("android.os.Debug#getGlobalClassInitTime()");
    }
    @Deprecated public static int getGlobalExternalAllocCount() {
        throw new droiduin.NotImplemented("android.os.Debug#getGlobalExternalAllocCount()");
    }
    @Deprecated public static int getGlobalExternalAllocSize() {
        throw new droiduin.NotImplemented("android.os.Debug#getGlobalExternalAllocSize()");
    }
    @Deprecated public static int getGlobalExternalFreedCount() {
        throw new droiduin.NotImplemented("android.os.Debug#getGlobalExternalFreedCount()");
    }
    @Deprecated public static int getGlobalExternalFreedSize() {
        throw new droiduin.NotImplemented("android.os.Debug#getGlobalExternalFreedSize()");
    }
    @Deprecated public static int getGlobalFreedCount() {
        throw new droiduin.NotImplemented("android.os.Debug#getGlobalFreedCount()");
    }
    @Deprecated public static int getGlobalFreedSize() {
        throw new droiduin.NotImplemented("android.os.Debug#getGlobalFreedSize()");
    }
    @Deprecated public static int getGlobalGcInvocationCount() {
        throw new droiduin.NotImplemented("android.os.Debug#getGlobalGcInvocationCount()");
    }
    public static int getLoadedClassCount() {
        throw new droiduin.NotImplemented("android.os.Debug#getLoadedClassCount()");
    }
    public static void getMemoryInfo(android.os.Debug.MemoryInfo p0) {
        throw new droiduin.NotImplemented("android.os.Debug#getMemoryInfo(android.os.Debug.MemoryInfo)");
    }
    public static long getNativeHeapAllocatedSize() {
        throw new droiduin.NotImplemented("android.os.Debug#getNativeHeapAllocatedSize()");
    }
    public static long getNativeHeapFreeSize() {
        throw new droiduin.NotImplemented("android.os.Debug#getNativeHeapFreeSize()");
    }
    public static long getNativeHeapSize() {
        throw new droiduin.NotImplemented("android.os.Debug#getNativeHeapSize()");
    }
    public static long getPss() {
        throw new droiduin.NotImplemented("android.os.Debug#getPss()");
    }
    public static long getRss() {
        throw new droiduin.NotImplemented("android.os.Debug#getRss()");
    }
    public static String getRuntimeStat(String p0) {
        throw new droiduin.NotImplemented("android.os.Debug#getRuntimeStat(java.lang.String)");
    }
    public static java.util.Map<java.lang.String, java.lang.String> getRuntimeStats() {
        throw new droiduin.NotImplemented("android.os.Debug#getRuntimeStats()");
    }
    @Deprecated public static int getThreadAllocCount() {
        throw new droiduin.NotImplemented("android.os.Debug#getThreadAllocCount()");
    }
    @Deprecated public static int getThreadAllocSize() {
        throw new droiduin.NotImplemented("android.os.Debug#getThreadAllocSize()");
    }
    @Deprecated public static int getThreadExternalAllocCount() {
        throw new droiduin.NotImplemented("android.os.Debug#getThreadExternalAllocCount()");
    }
    @Deprecated public static int getThreadExternalAllocSize() {
        throw new droiduin.NotImplemented("android.os.Debug#getThreadExternalAllocSize()");
    }
    @Deprecated public static int getThreadGcInvocationCount() {
        throw new droiduin.NotImplemented("android.os.Debug#getThreadGcInvocationCount()");
    }
    public static boolean isDebuggerConnected() {
        return false; // no Android debugger (JDWP over adb) attaches to an app here
    }
    public static void printLoadedClasses(int p0) {
        throw new droiduin.NotImplemented("android.os.Debug#printLoadedClasses(int)");
    }
    @Deprecated public static void resetAllCounts() {
        throw new droiduin.NotImplemented("android.os.Debug#resetAllCounts()");
    }
    @Deprecated public static void resetGlobalAllocCount() {
        throw new droiduin.NotImplemented("android.os.Debug#resetGlobalAllocCount()");
    }
    @Deprecated public static void resetGlobalAllocSize() {
        throw new droiduin.NotImplemented("android.os.Debug#resetGlobalAllocSize()");
    }
    @Deprecated public static void resetGlobalClassInitCount() {
        throw new droiduin.NotImplemented("android.os.Debug#resetGlobalClassInitCount()");
    }
    @Deprecated public static void resetGlobalClassInitTime() {
        throw new droiduin.NotImplemented("android.os.Debug#resetGlobalClassInitTime()");
    }
    @Deprecated public static void resetGlobalExternalAllocCount() {
        throw new droiduin.NotImplemented("android.os.Debug#resetGlobalExternalAllocCount()");
    }
    @Deprecated public static void resetGlobalExternalAllocSize() {
        throw new droiduin.NotImplemented("android.os.Debug#resetGlobalExternalAllocSize()");
    }
    @Deprecated public static void resetGlobalExternalFreedCount() {
        throw new droiduin.NotImplemented("android.os.Debug#resetGlobalExternalFreedCount()");
    }
    @Deprecated public static void resetGlobalExternalFreedSize() {
        throw new droiduin.NotImplemented("android.os.Debug#resetGlobalExternalFreedSize()");
    }
    @Deprecated public static void resetGlobalFreedCount() {
        throw new droiduin.NotImplemented("android.os.Debug#resetGlobalFreedCount()");
    }
    @Deprecated public static void resetGlobalFreedSize() {
        throw new droiduin.NotImplemented("android.os.Debug#resetGlobalFreedSize()");
    }
    @Deprecated public static void resetGlobalGcInvocationCount() {
        throw new droiduin.NotImplemented("android.os.Debug#resetGlobalGcInvocationCount()");
    }
    @Deprecated public static void resetThreadAllocCount() {
        throw new droiduin.NotImplemented("android.os.Debug#resetThreadAllocCount()");
    }
    @Deprecated public static void resetThreadAllocSize() {
        throw new droiduin.NotImplemented("android.os.Debug#resetThreadAllocSize()");
    }
    @Deprecated public static void resetThreadExternalAllocCount() {
        throw new droiduin.NotImplemented("android.os.Debug#resetThreadExternalAllocCount()");
    }
    @Deprecated public static void resetThreadExternalAllocSize() {
        throw new droiduin.NotImplemented("android.os.Debug#resetThreadExternalAllocSize()");
    }
    @Deprecated public static void resetThreadGcInvocationCount() {
        throw new droiduin.NotImplemented("android.os.Debug#resetThreadGcInvocationCount()");
    }
    @Deprecated public static int setAllocationLimit(int p0) {
        throw new droiduin.NotImplemented("android.os.Debug#setAllocationLimit(int)");
    }
    @Deprecated public static int setGlobalAllocationLimit(int p0) {
        throw new droiduin.NotImplemented("android.os.Debug#setGlobalAllocationLimit(int)");
    }
    @Deprecated public static void startAllocCounting() {
        throw new droiduin.NotImplemented("android.os.Debug#startAllocCounting()");
    }
    public static void startMethodTracing() {
        throw new droiduin.NotImplemented("android.os.Debug#startMethodTracing()");
    }
    public static void startMethodTracing(String p0) {
        throw new droiduin.NotImplemented("android.os.Debug#startMethodTracing(java.lang.String)");
    }
    public static void startMethodTracing(String p0, int p1) {
        throw new droiduin.NotImplemented("android.os.Debug#startMethodTracing(java.lang.String,int)");
    }
    public static void startMethodTracing(String p0, int p1, int p2) {
        throw new droiduin.NotImplemented("android.os.Debug#startMethodTracing(java.lang.String,int,int)");
    }
    public static void startMethodTracingSampling(String p0, int p1, int p2) {
        throw new droiduin.NotImplemented("android.os.Debug#startMethodTracingSampling(java.lang.String,int,int)");
    }
    public static void startNativeTracing() {
        throw new droiduin.NotImplemented("android.os.Debug#startNativeTracing()");
    }
    @Deprecated public static void stopAllocCounting() {
        throw new droiduin.NotImplemented("android.os.Debug#stopAllocCounting()");
    }
    public static void stopMethodTracing() {
        throw new droiduin.NotImplemented("android.os.Debug#stopMethodTracing()");
    }
    public static void stopNativeTracing() {
        throw new droiduin.NotImplemented("android.os.Debug#stopNativeTracing()");
    }
    public static long threadCpuTimeNanos() {
        throw new droiduin.NotImplemented("android.os.Debug#threadCpuTimeNanos()");
    }
    public static void waitForDebugger() {
        throw new droiduin.NotImplemented("android.os.Debug#waitForDebugger()");
    }
    public static boolean waitingForDebugger() {
        return false;
    }
    @Deprecated public static class InstructionCount {
        @Deprecated public InstructionCount() {
            throw new droiduin.NotImplemented("android.os.Debug.InstructionCount#<init>()");
        }
        @Deprecated public boolean collect() {
            throw new droiduin.NotImplemented("android.os.Debug.InstructionCount#collect()");
        }
        @Deprecated public int globalMethodInvocations() {
            throw new droiduin.NotImplemented("android.os.Debug.InstructionCount#globalMethodInvocations()");
        }
        @Deprecated public int globalTotal() {
            throw new droiduin.NotImplemented("android.os.Debug.InstructionCount#globalTotal()");
        }
        @Deprecated public boolean resetAndStart() {
            throw new droiduin.NotImplemented("android.os.Debug.InstructionCount#resetAndStart()");
        }
    }
    public static class MemoryInfo implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.os.Debug.MemoryInfo> CREATOR = null;
        public int dalvikPrivateDirty;
        public int dalvikPss;
        public int dalvikSharedDirty;
        public int nativePrivateDirty;
        public int nativePss;
        public int nativeSharedDirty;
        public int otherPrivateDirty;
        public int otherPss;
        public int otherSharedDirty;
        public MemoryInfo() {
            throw new droiduin.NotImplemented("android.os.Debug.MemoryInfo#<init>()");
        }
        public int describeContents() {
            throw new droiduin.NotImplemented("android.os.Debug.MemoryInfo#describeContents()");
        }
        public String getMemoryStat(String p0) {
            throw new droiduin.NotImplemented("android.os.Debug.MemoryInfo#getMemoryStat(java.lang.String)");
        }
        public java.util.Map<java.lang.String, java.lang.String> getMemoryStats() {
            throw new droiduin.NotImplemented("android.os.Debug.MemoryInfo#getMemoryStats()");
        }
        public int getTotalPrivateClean() {
            throw new droiduin.NotImplemented("android.os.Debug.MemoryInfo#getTotalPrivateClean()");
        }
        public int getTotalPrivateDirty() {
            throw new droiduin.NotImplemented("android.os.Debug.MemoryInfo#getTotalPrivateDirty()");
        }
        public int getTotalPss() {
            throw new droiduin.NotImplemented("android.os.Debug.MemoryInfo#getTotalPss()");
        }
        public int getTotalSharedClean() {
            throw new droiduin.NotImplemented("android.os.Debug.MemoryInfo#getTotalSharedClean()");
        }
        public int getTotalSharedDirty() {
            throw new droiduin.NotImplemented("android.os.Debug.MemoryInfo#getTotalSharedDirty()");
        }
        public int getTotalSwappablePss() {
            throw new droiduin.NotImplemented("android.os.Debug.MemoryInfo#getTotalSwappablePss()");
        }
        public void readFromParcel(android.os.Parcel p0) {
            throw new droiduin.NotImplemented("android.os.Debug.MemoryInfo#readFromParcel(android.os.Parcel)");
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.os.Debug.MemoryInfo#writeToParcel(android.os.Parcel,int)");
        }
    }
}
