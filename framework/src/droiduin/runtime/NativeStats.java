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
 * kernel, what is in use and what is free but kept; and the bytes in use into the app's own
 * native code (counted from the start: the property also makes app libraries bind to counting
 * allocator wrappers), bitmap pixels, Skia's caches, the JVM's own (with
 * {@code -XX:NativeMemoryTracking=summary}) and the rest. With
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
            FIELDS = 13;

    private static final Pattern NMT_TOTAL =
            Pattern.compile("Total: reserved=(\\d+)KB, committed=(\\d+)KB");
    private static final Pattern NMT_MALLOC = Pattern.compile("malloc: (\\d+)KB");

    /**
     * Whether this run records the AOT cache: JDK 25's NMT report then crashes the VM
     * ({@code FileMapInfo::readonly_total} with no mapped archive), so it is not asked for.
     */
    private static boolean sRecording;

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
        sRecording = ManagementFactory.getRuntimeMXBean().getInputArguments()
                .contains("-XX:AOTMode=record");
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
                + ", free kept " + mb(trimmed[FREE] - collected[FREE]));
    }

    /** The line for snapshot {@code s} and the JVM's {committed, malloc} bytes, or null. */
    private static String describe(long[] s, long[] jvm) {
        long inUse = s[IN_USE] + s[MMAPPED];
        long bitmaps = android.graphics.Bitmap.nativeBytes();
        long rest = inUse - Math.max(0, s[APP]) - bitmaps - s[SKIA] - s[FONTS]
                - (jvm == null ? 0 : jvm[1]);
        // Anonymous memory outside malloc's arenas and mmapped blocks: the JVM's heap,
        // metaspace, code and stacks (NMT's committed figure counts pages never touched, so it
        // is not subtracted), drivers' and libraries' own mappings. Arena pages trimmed back to
        // the kernel still count in ARENA, so this is a lower bound.
        long outside = s[ANON] - s[ARENA] - s[MMAPPED];
        StringBuilder sb = new StringBuilder(320);
        sb.append("rss ").append(mb(s[ANON] + s[FILE] + s[SHMEM]))
                .append(" (anon ").append(mb(s[ANON]))
                .append(", file ").append(mb(s[FILE]))
                .append(", shmem ").append(mb(s[SHMEM]))
                .append(") | malloc arenas ").append(mb(s[ARENA]))
                .append(" + mmapped ").append(mb(s[MMAPPED]))
                .append(": in use ").append(mb(inUse))
                .append(", free kept ").append(mb(s[FREE]))
                .append(" (top ").append(mb(s[TOP]))
                .append(") | in use: app native ").append(s[APP] < 0 ? "?" : mb(s[APP]))
                .append(", bitmaps ").append(mb(bitmaps))
                .append(", skia ").append(mb(s[SKIA]))
                .append(" + glyphs ").append(mb(s[FONTS]))
                .append(", jvm ").append(jvm == null ? "?" : mb(jvm[1]))
                .append(", rest ").append(mb(rest))
                .append(" | jvm committed ").append(jvm == null ? "?" : mb(jvm[0]))
                .append(", anon outside malloc ").append(mb(outside))
                .append(" | gpu cache ").append(s[GPU] < 0 ? "-" : mb(s[GPU]))
                .append(", webview frames ").append(mb(s[WEBVIEW]));
        return sb.toString();
    }

    private static String mb(long bytes) {
        return Math.round((double) bytes / MB) + "M";
    }

    /**
     * The JVM's committed and malloc'd bytes from its native memory tracking, or null when
     * tracking is off or the run records the AOT cache.
     */
    private static long[] nmt() {
        if (sRecording) {
            return null;
        }
        try {
            String out = (String) ManagementFactory.getPlatformMBeanServer().invoke(
                    new ObjectName("com.sun.management:type=DiagnosticCommand"),
                    "vmNativeMemory", new Object[] {new String[] {"summary"}},
                    new String[] {String[].class.getName()});
            Matcher total = NMT_TOTAL.matcher(out);
            Matcher malloc = NMT_MALLOC.matcher(out);
            if (!total.find() || !malloc.find(total.end())) {
                return null;
            }
            return new long[] {
                Long.parseLong(total.group(2)) * 1024, Long.parseLong(malloc.group(1)) * 1024
            };
        } catch (Exception | LinkageError e) {
            return null;
        }
    }

    /** Fills {@code out} with the native figures (bytes; -1 for one not available). */
    private static native void nSnapshot(long[] out);

    /** Runs {@code malloc_trim(0)}; returns the nanoseconds it took. */
    private static native long nTrim();
}
