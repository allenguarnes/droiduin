package android.os;

/**
 * Process and runtime figures: the native heap from glibc's malloc, memory from
 * {@code /proc/self/smaps_rollup}, GC and class counts from the JVM's management beans (under
 * ART's {@code art.gc.*} stat names). Heap dumps are the JVM's HPROF (HotSpot format, not
 * ART's); there is no binder, so binder counts are 0. Method tracing and debuggers are not
 * implemented.
 */
public final class Debug {
    static {
        droiduin.Native.bind(Debug.class);
    }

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
        java.io.File file = new java.io.File(p0);
        // AOSP overwrites; HotSpot refuses an existing file.
        file.delete();
        java.lang.management.ManagementFactory.getPlatformMXBean(
                com.sun.management.HotSpotDiagnosticMXBean.class).dumpHeap(file.getPath(), true);
    }
    /**
     * AOSP's hidden {@code dumpReferenceTables} (ART logs its JNI local and global reference
     * tables). HotSpot keeps JNI references in handle blocks with no table to list, so this
     * logs nothing. Native code resolves it by name (JUCE's JNI helpers, in Spotify's
     * libcomScore), so it must exist.
     */
    @droiduin.Internal
    public static final void dumpReferenceTables() {
    }
    public static boolean dumpService(String p0, java.io.FileDescriptor p1, String[] p2) {
        throw new droiduin.NotImplemented("android.os.Debug#dumpService(java.lang.String,java.io.FileDescriptor,java.lang.String[])");
    }
    @Deprecated public static void enableEmulatorTraceOutput() {
        throw new droiduin.NotImplemented("android.os.Debug#enableEmulatorTraceOutput()");
    }
    public static int getBinderDeathObjectCount() {
        return 0;
    }
    public static int getBinderLocalObjectCount() {
        return 0;
    }
    public static int getBinderProxyObjectCount() {
        return 0;
    }
    public static int getBinderReceivedTransactions() {
        return 0;
    }
    public static int getBinderSentTransactions() {
        return 0;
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
        return java.lang.management.ManagementFactory.getClassLoadingMXBean()
                .getLoadedClassCount();
    }
    public static void getMemoryInfo(android.os.Debug.MemoryInfo p0) {
        p0.read();
    }
    public static long getNativeHeapAllocatedSize() {
        return nativeHeap()[1];
    }
    public static long getNativeHeapFreeSize() {
        return nativeHeap()[2];
    }
    public static long getNativeHeapSize() {
        return nativeHeap()[0];
    }
    public static long getPss() {
        return MemoryInfo.rollup().getOrDefault("Pss", 0L);
    }
    public static long getRss() {
        return MemoryInfo.rollup().getOrDefault("Rss", 0L);
    }
    public static String getRuntimeStat(String p0) {
        return getRuntimeStats().get(p0);
    }
    public static java.util.Map<java.lang.String, java.lang.String> getRuntimeStats() {
        long count = 0;
        long time = 0;
        long blockingCount = 0;
        long blockingTime = 0;
        for (java.lang.management.GarbageCollectorMXBean gc
                : java.lang.management.ManagementFactory.getGarbageCollectorMXBeans()) {
            long c = Math.max(gc.getCollectionCount(), 0);
            long t = Math.max(gc.getCollectionTime(), 0);
            count += c;
            time += t;
            // Collections of the whole heap stop the app, as ART's blocking GCs.
            if (gc.getName().contains("Old") || gc.getName().contains("MarkSweep")) {
                blockingCount += c;
                blockingTime += t;
            }
        }
        long allocated = 0;
        if (java.lang.management.ManagementFactory.getThreadMXBean()
                instanceof com.sun.management.ThreadMXBean threads) {
            allocated = Math.max(threads.getTotalThreadAllocatedBytes(), 0);
        }
        Runtime rt = Runtime.getRuntime();
        java.util.HashMap<String, String> stats = new java.util.HashMap<>();
        stats.put("art.gc.gc-count", Long.toString(count));
        stats.put("art.gc.gc-time", Long.toString(time));
        stats.put("art.gc.bytes-allocated", Long.toString(allocated));
        stats.put("art.gc.bytes-freed",
                Long.toString(Math.max(allocated - (rt.totalMemory() - rt.freeMemory()), 0)));
        stats.put("art.gc.blocking-gc-count", Long.toString(blockingCount));
        stats.put("art.gc.blocking-gc-time", Long.toString(blockingTime));
        stats.put("art.gc.gc-count-rate-histogram", "");
        stats.put("art.gc.blocking-gc-count-rate-histogram", "");
        return stats;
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
        java.lang.management.ThreadMXBean threads =
                java.lang.management.ManagementFactory.getThreadMXBean();
        return threads.isCurrentThreadCpuTimeSupported() ? threads.getCurrentThreadCpuTime() : -1;
    }
    public static void waitForDebugger() {
        throw new droiduin.NotImplemented("android.os.Debug#waitForDebugger()");
    }
    public static boolean waitingForDebugger() {
        return false;
    }
    /** The native heap's size, allocated and free bytes (glibc's malloc). */
    static long[] nativeHeap() {
        long[] out = new long[3];
        nNativeHeap(out);
        return out;
    }

    private static native void nNativeHeap(long[] out);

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
        }
        public int describeContents() {
            return 0;
        }
        public String getMemoryStat(String p0) {
            return getMemoryStats().get(p0);
        }
        public java.util.Map<java.lang.String, java.lang.String> getMemoryStats() {
            java.util.HashMap<String, String> stats = new java.util.HashMap<>();
            stats.put("summary.java-heap", Integer.toString(dalvikPrivateDirty));
            stats.put("summary.native-heap", Integer.toString(nativePrivateDirty));
            stats.put("summary.code", "0");
            stats.put("summary.stack", "0");
            stats.put("summary.graphics", "0");
            stats.put("summary.private-other",
                    Integer.toString(otherPrivateDirty + privateClean));
            stats.put("summary.system", Integer.toString(Math.max(
                    getTotalPss() - getTotalPrivateDirty() - privateClean, 0)));
            stats.put("summary.total-pss", Integer.toString(getTotalPss()));
            stats.put("summary.total-swap", Integer.toString(swap));
            return stats;
        }
        public int getTotalPrivateClean() {
            return privateClean;
        }
        public int getTotalPrivateDirty() {
            return dalvikPrivateDirty + nativePrivateDirty + otherPrivateDirty;
        }
        public int getTotalPss() {
            return dalvikPss + nativePss + otherPss;
        }
        public int getTotalSharedClean() {
            return sharedClean;
        }
        public int getTotalSharedDirty() {
            return dalvikSharedDirty + nativeSharedDirty + otherSharedDirty;
        }
        public int getTotalSwappablePss() {
            return swapPss;
        }
        public void readFromParcel(android.os.Parcel p0) {
            int[] v = new int[13];
            for (int i = 0; i < v.length; i++) {
                v[i] = p0.readInt();
            }
            set(v);
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            for (int v : values()) {
                p0.writeInt(v);
            }
        }

        private int privateClean;
        private int sharedClean;
        private int swap;
        private int swapPss;

        private int[] values() {
            return new int[] {dalvikPss, dalvikPrivateDirty, dalvikSharedDirty, nativePss,
                nativePrivateDirty, nativeSharedDirty, otherPss, otherPrivateDirty,
                otherSharedDirty, privateClean, sharedClean, swap, swapPss};
        }

        private void set(int[] v) {
            dalvikPss = v[0];
            dalvikPrivateDirty = v[1];
            dalvikSharedDirty = v[2];
            nativePss = v[3];
            nativePrivateDirty = v[4];
            nativeSharedDirty = v[5];
            otherPss = v[6];
            otherPrivateDirty = v[7];
            otherSharedDirty = v[8];
            privateClean = v[9];
            sharedClean = v[10];
            swap = v[11];
            swapPss = v[12];
        }

        /**
         * Fills this from the process's {@code /proc/self/smaps_rollup}: the Java heap in use
         * counts as the Dalvik heap, malloc's bytes in use as the native heap, both private
         * dirty; everything else is "other".
         */
        void read() {
            java.util.Map<String, Long> r = rollup();
            Runtime rt = Runtime.getRuntime();
            int dalvik = (int) ((rt.totalMemory() - rt.freeMemory()) / 1024);
            int nativeHeap = (int) (nativeHeap()[1] / 1024);
            int pss = (int) (long) r.getOrDefault("Pss", 0L);
            int privateDirty = (int) (long) r.getOrDefault("Private_Dirty", 0L);
            dalvikPss = dalvikPrivateDirty = Math.min(dalvik, privateDirty);
            nativePss = nativePrivateDirty = Math.min(nativeHeap, privateDirty - dalvikPss);
            dalvikSharedDirty = nativeSharedDirty = 0;
            otherPss = Math.max(pss - dalvikPss - nativePss, 0);
            otherPrivateDirty = Math.max(privateDirty - dalvikPss - nativePss, 0);
            otherSharedDirty = (int) (long) r.getOrDefault("Shared_Dirty", 0L);
            privateClean = (int) (long) r.getOrDefault("Private_Clean", 0L);
            sharedClean = (int) (long) r.getOrDefault("Shared_Clean", 0L);
            swap = (int) (long) r.getOrDefault("Swap", 0L);
            swapPss = (int) (long) r.getOrDefault("SwapPss", 0L);
        }

        /** {@code /proc/self/smaps_rollup}'s fields in kB; empty when unreadable. */
        static java.util.Map<String, Long> rollup() {
            java.util.HashMap<String, Long> out = new java.util.HashMap<>();
            try {
                for (String line : java.nio.file.Files.readAllLines(
                        java.nio.file.Path.of("/proc/self/smaps_rollup"))) {
                    int colon = line.indexOf(':');
                    if (colon > 0 && line.endsWith(" kB")) {
                        out.put(line.substring(0, colon), Long.parseLong(
                                line.substring(colon + 1, line.length() - 3).trim()));
                    }
                }
            } catch (java.io.IOException | NumberFormatException e) {
                // Unreadable: no figures.
            }
            return out;
        }
    }
}
