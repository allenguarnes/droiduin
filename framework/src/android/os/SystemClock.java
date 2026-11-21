package android.os;

import java.lang.management.ManagementFactory;
import java.time.Clock;
import java.time.DateTimeException;

/**
 * Core timekeeping facilities, on the host clocks.
 *
 * <p>{@link #uptimeMillis} is {@code CLOCK_MONOTONIC} (HotSpot's {@link System#nanoTime} on
 * Linux), the same clock as on Android and as the main Looper's epoll timeouts.
 * {@link #elapsedRealtime} uses the same clock: the host JVM exposes no
 * {@code CLOCK_BOOTTIME}, so time spent in suspend is not counted.
 */
public final class SystemClock {
    private SystemClock() {}

    /**
     * Waits a given number of milliseconds (of uptimeMillis) before returning. Like
     * {@link Thread#sleep(long)}, but does not throw {@link InterruptedException};
     * an interrupt is deferred until the next interruptible operation.
     */
    public static void sleep(long ms) {
        long start = uptimeMillis();
        long duration = ms;
        boolean interrupted = false;
        do {
            try {
                Thread.sleep(duration);
            } catch (InterruptedException e) {
                interrupted = true;
            }
            duration = start + ms - uptimeMillis();
        } while (duration > 0);
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /** Setting the wall clock needs privileges apps do not have: always {@code false}. */
    public static boolean setCurrentTimeMillis(long millis) {
        return false;
    }

    /** Milliseconds since boot, not counting time spent in deep sleep. */
    public static long uptimeMillis() {
        return System.nanoTime() / 1_000_000L;
    }

    /** Nanoseconds since boot, not counting time spent in deep sleep. */
    public static long uptimeNanos() {
        return System.nanoTime();
    }

    /** Milliseconds since boot (see the class note on suspend). */
    public static long elapsedRealtime() {
        return System.nanoTime() / 1_000_000L;
    }

    /** Nanoseconds since boot (see the class note on suspend). */
    public static long elapsedRealtimeNanos() {
        return System.nanoTime();
    }

    /** Milliseconds of CPU time used by the current thread. */
    public static long currentThreadTimeMillis() {
        return ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime() / 1_000_000L;
    }

    /** No network time source on the host. */
    public static Clock currentNetworkTimeClock() {
        throw new DateTimeException("Network based time is not available.");
    }

    /** No GNSS time source on the host. */
    public static Clock currentGnssTimeClock() {
        throw new DateTimeException("Gnss based time is not available.");
    }
}
