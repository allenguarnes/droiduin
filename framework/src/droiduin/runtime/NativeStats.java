package droiduin.runtime;

import android.util.Log;
import java.lang.management.ManagementFactory;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.management.ObjectName;

/**
 * Native memory statistics, for finding who holds an app's native memory: with
 * {@code -Ddroiduin.native_stats=<seconds>}, one {@code I/droiduin: native memory: ...} line
 * every that many seconds (default 10 when the value is not a number). The line splits resident
 * memory into anonymous, file and shared; glibc's malloc into what its arenas hold from the
 * kernel (and how much of that is resident), what is in use and what is free but kept (and how
 * much of that is resident: glibc still counts free memory it returned to the kernel); and the
 * bytes in use into the app's own native code (counted from the start: the property also makes
 * app libraries bind to counting allocator wrappers), bitmap pixels (those of HARDWARE bitmaps
 * on the GPU apart), Skia's caches, the JVM's
 * own (with {@code -XX:NativeMemoryTracking=summary}, which also splits what the JVM
 * committed) and the rest. With
 * {@code -Ddroiduin.native_stats_trim=1} each line is followed by a collection, then a
 * {@code malloc_trim(0)}, and what each gave back (this changes the app's memory behavior: use
 * it to tell live memory from garbage and from freed memory malloc keeps). Off (and free)
 * without the property.
 */
public final class NativeStats {
    private static final String TAG = "droiduin";
    private static final long MB = 1 << 20;

    /** {@link #nSnapshot} fields. */
    private static final int APP = 0, ARENA = 1, MMAPPED = 2, IN_USE = 3, FREE = 4, TOP = 5,
            SKIA = 6, FONTS = 7, GPU = 8, WEBVIEW = 9, ANON = 10, FILE = 11, SHMEM = 12,
            ARENA_RSS = 13, GPU_BITMAPS = 14, FIELDS = 15;

    private static final Pattern NMT_TOTAL =
            Pattern.compile("Total: reserved=\\d+KB(?: [+-]\\d+KB)?, committed=(\\d+)KB");
    private static final Pattern NMT_MALLOC = Pattern.compile("malloc[=:] ?(\\d+)KB");
    private static final Pattern NMT_CATEGORY = Pattern.compile(
            "(?m)^- +([A-Za-z ]+) \\(reserved=\\d+KB(?: [+-]\\d+KB)?, committed=(\\d+)KB");

    /** {@link #nmt} fields: all committed, all malloc'd, then committed per category. */
    private static final int JVM_COMMITTED = 0, JVM_MALLOC = 1, JVM_HEAP = 2, JVM_CLASS = 3,
            JVM_CODE = 4, JVM_THREADS = 5, JVM_GC = 6, JVM_FIELDS = 7;

    /** Whether {@link #nmt} has taken the baseline its reports are differences to. */
    private static boolean sBaseline;

    private NativeStats() {}

    /** Starts the statistics thread when {@code droiduin.native_stats} is set. */
    public static void start() {
        String value = System.getProperty("droiduin.native_stats");
        if (value == null || value.isEmpty() || value.equals("0")) {
            return;
        }
        double seconds;
        try {
            seconds = Double.parseDouble(value);
        } catch (NumberFormatException e) {
            seconds = 10;
        }
        long periodMs = (long) (Math.max(1, seconds) * 1000);
        boolean trim = "1".equals(System.getProperty("droiduin.native_stats_trim"));
        Thread t = new Thread(() -> run(periodMs, trim), "NativeStats");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private static void run(long periodMs, boolean trim) {
        long[] s = new long[FIELDS];
        while (true) {
            try {
                Thread.sleep(periodMs);
            } catch (InterruptedException e) {
                return;
            }
            nSnapshot(s);
            Log.i(TAG, "native memory: " + describe(s, nmt()));
            if (trim) {
                trim(s);
            }
        }
    }

    /**
     * Collects garbage, then trims malloc's free memory, logging what each gave back: dead
     * bitmaps' pixels wait for a collection, and freed malloc memory stays resident until
     * trimmed.
     */
    private static void trim(long[] before) {
        long bitmaps = android.graphics.Bitmap.nativeBytes();
        System.gc();
        try {
            // The Cleaner frees the dead bitmaps' pixels on its own thread.
            Thread.sleep(500);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        long[] collected = new long[FIELDS];
        nSnapshot(collected);
        long ns = nTrim();
        long[] trimmed = new long[FIELDS];
        nSnapshot(trimmed);
        Log.i(TAG, "native memory: gc: bitmaps " + mb(android.graphics.Bitmap.nativeBytes()
                - bitmaps) + ", anon " + mb(collected[ANON] - before[ANON]) + "; malloc_trim(0) "
                + ns / 1000 + " us: anon " + mb(trimmed[ANON] - collected[ANON])
                + ", arenas resident " + mb(trimmed[ARENA_RSS] - collected[ARENA_RSS]));
    }

    /** The line for snapshot {@code s} and the JVM's own figures ({@link #nmt}), or null. */
    private static String describe(long[] s, long[] jvm) {
        long inUse = s[IN_USE] + s[MMAPPED];
        long bitmaps = android.graphics.Bitmap.nativeBytes();
        // HARDWARE bitmaps on the GPU hold no CPU pixels.
        long cpuBitmaps = bitmaps - s[GPU_BITMAPS];
        long rest = inUse - Math.max(0, s[APP]) - cpuBitmaps - s[SKIA] - s[FONTS]
                - (jvm == null ? 0 : jvm[JVM_MALLOC]);
        // Anonymous memory outside malloc's arenas and mmapped blocks: the JVM's heap,
        // metaspace, code and stacks (NMT's committed figure counts pages never touched, so it
        // is not subtracted), drivers' and libraries' own mappings.
        long outside = s[ANON] - (s[ARENA_RSS] < 0 ? s[ARENA] : s[ARENA_RSS]) - s[MMAPPED];
        // glibc counts free memory it returned to the kernel as still free and kept: what of
        // it is resident is the arenas' resident pages less the bytes in use in them (about:
        // blocks in use never written to are not resident either).
        long freeResident = Math.max(0, s[ARENA_RSS] - s[IN_USE]);
        StringBuilder sb = new StringBuilder(320);
        sb.append("rss ").append(mb(s[ANON] + s[FILE] + s[SHMEM]))
                .append(" (anon ").append(mb(s[ANON]))
                .append(", file ").append(mb(s[FILE]))
                .append(", shmem ").append(mb(s[SHMEM]))
                .append(") | malloc arenas ").append(mb(s[ARENA]))
                .append(" (resident ").append(s[ARENA_RSS] < 0 ? "?" : mb(s[ARENA_RSS]))
                .append(") + mmapped ").append(mb(s[MMAPPED]))
                .append(": in use ").append(mb(inUse))
                .append(", free kept ").append(mb(s[FREE]))
                .append(" (resident ").append(s[ARENA_RSS] < 0 ? "?" : mb(freeResident))
                .append(", top ").append(mb(s[TOP]))
                .append(") | in use: app native ").append(s[APP] < 0 ? "?" : mb(s[APP]))
                .append(", bitmaps ").append(mb(cpuBitmaps))
                .append(", skia ").append(mb(s[SKIA]))
                .append(" + glyphs ").append(mb(s[FONTS]))
                .append(", jvm ").append(jvm == null ? "?" : mb(jvm[JVM_MALLOC]))
                .append(", rest ").append(mb(rest))
                .append(" | jvm committed ").append(jvm == null ? "?" : committed(jvm))
                .append(", anon outside malloc ").append(mb(outside))
                .append(" | gpu cache ").append(s[GPU] < 0 ? "-" : mb(s[GPU]))
                .append(", gpu bitmaps ").append(mb(s[GPU_BITMAPS]))
                .append(", webview frames ").append(mb(s[WEBVIEW]));
        return sb.toString();
    }

    private static String mb(long bytes) {
        return Math.round((double) bytes / MB) + "M";
    }

    /**
     * The JVM's committed memory by what it is for (the heap's and the stacks' count pages
     * never touched or given back, so the sum is above what is resident).
     */
    private static String committed(long[] jvm) {
        long other = jvm[JVM_COMMITTED] - jvm[JVM_HEAP] - jvm[JVM_CLASS] - jvm[JVM_CODE]
                - jvm[JVM_THREADS] - jvm[JVM_GC];
        return mb(jvm[JVM_COMMITTED]) + " (heap " + mb(jvm[JVM_HEAP])
                + ", classes " + mb(jvm[JVM_CLASS]) + ", code " + mb(jvm[JVM_CODE])
                + ", threads " + mb(jvm[JVM_THREADS]) + ", gc " + mb(jvm[JVM_GC])
                + ", other " + mb(other) + ")";
    }

    /**
     * The JVM's figures from its native memory tracking ({@code JVM_*} order, bytes), or null
     * when tracking is off. Asked for as the difference to a baseline: JDK 25's plain summary
     * crashes a VM that records the AOT cache ({@code FileMapInfo::readonly_total} with no
     * mapped archive), and the difference report, which has the same current figures, does
     * not.
     */
    private static long[] nmt() {
        try {
            if (!sBaseline) {
                diagnostic("baseline");
                sBaseline = true;
            }
            return parseNmt(diagnostic("summary.diff"));
        } catch (Exception | LinkageError e) {
            return null;
        }
    }

    private static String diagnostic(String argument) throws Exception {
        return (String) ManagementFactory.getPlatformMBeanServer().invoke(
                new ObjectName("com.sun.management:type=DiagnosticCommand"),
                "vmNativeMemory", new Object[] {new String[] {argument}},
                new String[] {String[].class.getName()});
    }

    /** {@link #nmt}'s figures from a summary or difference report, or null for none. */
    private static long[] parseNmt(String report) {
        Matcher total = NMT_TOTAL.matcher(report);
        Matcher malloc = NMT_MALLOC.matcher(report);
        if (!total.find() || !malloc.find(total.end())) {
            return null;
        }
        long[] jvm = new long[JVM_FIELDS];
        jvm[JVM_COMMITTED] = Long.parseLong(total.group(1)) * 1024;
        jvm[JVM_MALLOC] = Long.parseLong(malloc.group(1)) * 1024;
        Matcher category = NMT_CATEGORY.matcher(report);
        while (category.find()) {
            int field = switch (category.group(1)) {
                case "Java Heap" -> JVM_HEAP;
                case "Class", "Shared class space" -> JVM_CLASS;
                case "Code" -> JVM_CODE;
                case "Thread" -> JVM_THREADS;
                case "GC" -> JVM_GC;
                default -> -1;
            };
            if (field >= 0) {
                jvm[field] += Long.parseLong(category.group(2)) * 1024;
            }
        }
        return jvm;
    }

    /** Fills {@code out} with the native figures (bytes; -1 for one not available). */
    private static native void nSnapshot(long[] out);

    /** Runs {@code malloc_trim(0)}; returns the nanoseconds it took. */
    private static native long nTrim();
}
