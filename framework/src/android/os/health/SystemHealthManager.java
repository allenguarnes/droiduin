package android.os.health;

/**
 * Health snapshots of the app's own uid: user and system CPU time from
 * {@code /proc/self/stat}. There is no battery stats service, so wakelocks, sensors, jobs and
 * the other timers are absent from the snapshot; other uids are refused, as without
 * BATTERY_STATS. There are no power monitors, as on a device without the power stats HAL:
 * none is supported and readings fail. Headroom is not implemented.
 */
public class SystemHealthManager {
    private static final SystemHealthManager INSTANCE = new SystemHealthManager();

    SystemHealthManager() {
    }

    /** The process-wide instance behind the {@code systemhealth} service. */
    @droiduin.Internal
    public static SystemHealthManager get() {
        return INSTANCE;
    }

    /** utime and stime of {@code /proc/self/stat} (fields 14 and 15), in milliseconds. */
    private static long[] cpuTimesMs() {
        try {
            String stat = new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Path.of("/proc/self/stat")));
            // Fields after the parenthesized command name, which may contain spaces.
            String[] f = stat.substring(stat.lastIndexOf(')') + 2).split(" ");
            long hz = android.system.Os.sysconf(android.system.OsConstants._SC_CLK_TCK);
            return new long[] {Long.parseLong(f[11]) * 1000 / hz, Long.parseLong(f[12]) * 1000 / hz};
        } catch (java.io.IOException | RuntimeException e) {
            return new long[] {0, 0};
        }
    }
    public float getCpuHeadroom(android.os.CpuHeadroomParams p0) {
        throw new droiduin.NotImplemented("android.os.health.SystemHealthManager#getCpuHeadroom(android.os.CpuHeadroomParams)");
    }
    public long getCpuHeadroomMinIntervalMillis() {
        throw new droiduin.NotImplemented("android.os.health.SystemHealthManager#getCpuHeadroomMinIntervalMillis()");
    }
    public float getGpuHeadroom(android.os.GpuHeadroomParams p0) {
        throw new droiduin.NotImplemented("android.os.health.SystemHealthManager#getGpuHeadroom(android.os.GpuHeadroomParams)");
    }
    public long getGpuHeadroomMinIntervalMillis() {
        throw new droiduin.NotImplemented("android.os.health.SystemHealthManager#getGpuHeadroomMinIntervalMillis()");
    }
    /** Fails as AOSP's without the power stats service: no monitor is supported. */
    public void getPowerMonitorReadings(java.util.List<android.os.PowerMonitor> p0, java.util.concurrent.Executor p1, android.os.OutcomeReceiver<android.os.PowerMonitorReadings, java.lang.RuntimeException> p2) {
        IllegalArgumentException error = new IllegalArgumentException("Unsupported power monitor");
        run(p1, () -> p2.onError(error));
    }
    /** None, as AOSP's without the power stats service. */
    public void getSupportedPowerMonitors(java.util.concurrent.Executor p0, java.util.function.Consumer<java.util.List<android.os.PowerMonitor>> p1) {
        run(p0, () -> p1.accept(java.util.Collections.emptyList()));
    }
    /** {@code r} on {@code executor}, or on the calling thread without one (both may be null). */
    private static void run(java.util.concurrent.Executor executor, Runnable r) {
        if (executor != null) {
            executor.execute(r);
        } else {
            r.run();
        }
    }
    public android.os.health.HealthStats takeMyUidSnapshot() {
        return takeUidSnapshot(android.os.Process.myUid());
    }
    public android.os.health.HealthStats takeUidSnapshot(int p0) {
        if (p0 != android.os.Process.myUid()) {
            throw new SecurityException("Requires android.permission.BATTERY_STATS for uid " + p0);
        }
        long[] cpu = cpuTimesMs();
        return new HealthStats("UidHealthStats",
                new int[] {UidHealthStats.MEASUREMENT_USER_CPU_TIME_MS,
                        UidHealthStats.MEASUREMENT_SYSTEM_CPU_TIME_MS},
                cpu);
    }
    public android.os.health.HealthStats[] takeUidSnapshots(int[] p0) {
        HealthStats[] out = new HealthStats[p0.length];
        for (int i = 0; i < p0.length; i++) {
            out[i] = takeUidSnapshot(p0[i]);
        }
        return out;
    }
}
