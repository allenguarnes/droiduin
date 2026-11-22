package droiduin.graphics;

import android.os.Looper;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/**
 * Per-frame main-thread timings for benchmarks, on when the {@code droiduin.framestats}
 * property names an output file (off: every hook is one static final check; other threads'
 * frames are ignored). Each frame that drew records its start and end ({@code System.nanoTime},
 * CLOCK_MONOTONIC like the render thread's own record), when it was first requested, the input
 * dispatch time since the previous frame, its measure+layout, view-tree record and submit
 * (display-list gather, Skia picture, hand-off) times, and the bytes the main thread allocated
 * since the previous frame. Marks (the F12 key) bound the
 * measured window. The file is written at the marks and at JVM exit, with any JFR recording
 * next to it ({@code <file>.jfr}).
 */
public final class FrameStats {
    private static final String PATH = System.getProperty("droiduin.framestats");
    public static final boolean ENABLED = PATH != null;

    private static final int FIELDS = 8;
    private static final int CAPACITY = 1 << 15;

    private static long[] sData;
    private static int sCount;
    private static long[] sMarks;
    private static int sMarkCount;

    private static int sDepth;
    private static long sStart;
    private static long sRequested;
    private static long sInput;
    private static long sLayout;
    private static long sRecord;
    private static long sSubmit;
    private static boolean sDrew;
    private static long sAllocated;
    private static com.sun.management.ThreadMXBean sThreads;

    private FrameStats() {
    }

    private static boolean onMain() {
        return Looper.getMainLooper().isCurrentThread();
    }

    static {
        if (ENABLED) {
            sData = new long[CAPACITY * FIELDS];
            sMarks = new long[64];
            sThreads = (com.sun.management.ThreadMXBean)
                    java.lang.management.ManagementFactory.getThreadMXBean();
            Runtime.getRuntime().addShutdownHook(new Thread(() -> write(false), "framestats"));
        }
    }

    /** A frame starts on the main thread (nested frames count as one). */
    public static void frameStart() {
        if (!onMain()) {
            return;
        }
        if (sDepth++ == 0) {
            sStart = System.nanoTime();
            sDrew = false;
        }
    }

    /** The frame from {@link #frameStart} ends; it is kept if it drew. */
    public static void frameEnd() {
        if (!onMain()) {
            return;
        }
        if (--sDepth != 0) {
            return;
        }
        if (!sDrew) {
            sRequested = 0;
            return;
        }
        long end = System.nanoTime();
        long allocated = sThreads.getCurrentThreadAllocatedBytes();
        if (sCount < CAPACITY) {
            int o = sCount++ * FIELDS;
            long[] d = sData;
            d[o] = sStart;
            d[o + 1] = end;
            d[o + 2] = sInput;
            d[o + 3] = sLayout;
            d[o + 4] = sRecord;
            d[o + 5] = sSubmit;
            d[o + 6] = sAllocated == 0 ? 0 : allocated - sAllocated;
            d[o + 7] = sRequested == 0 ? sStart : sRequested;
        }
        sAllocated = allocated;
        sInput = sLayout = sRecord = sSubmit = 0;
        sRequested = 0;
    }

    /** A frame was requested (the first request since the last frame counts). */
    public static void requested() {
        if (!onMain()) {
            return;
        }
        if (sRequested == 0) {
            sRequested = System.nanoTime();
        }
    }

    /** Input dispatch of {@code nanos}, outside frames. */
    public static void input(long nanos) {
        if (!onMain()) {
            return;
        }
        sInput += nanos;
    }

    public static void layout(long nanos) {
        if (!onMain()) {
            return;
        }
        sLayout += nanos;
    }

    public static void record(long nanos) {
        if (!onMain()) {
            return;
        }
        sRecord += nanos;
        sDrew = true;
    }

    public static void submit(long nanos) {
        if (!onMain()) {
            return;
        }
        sSubmit += nanos;
    }

    /**
     * A benchmark window boundary. The file is (re)written in the background from the second
     * mark on, so a run that ends by a signal still leaves it.
     */
    public static void mark() {
        if (sMarkCount < sMarks.length) {
            sMarks[sMarkCount++] = System.nanoTime();
        }
        if (sMarkCount >= 2) {
            Thread t = new Thread(() -> write(true), "framestats");
            t.setDaemon(true);
            t.start();
        }
    }

    private static synchronized void write(boolean jfr) {
        int marks = sMarkCount;
        int count = sCount;
        try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(Paths.get(PATH),
                StandardCharsets.UTF_8))) {
            // Wall clock against nanoTime, to line up other records (JFR) with the marks.
            w.println("w " + System.currentTimeMillis() + " " + System.nanoTime());
            for (int i = 0; i < marks; i++) {
                w.println("m " + sMarks[i]);
            }
            for (int i = 0; i < count; i++) {
                int o = i * FIELDS;
                w.print('f');
                for (int k = 0; k < FIELDS; k++) {
                    w.print(' ');
                    w.print(sData[o + k]);
                }
                w.println();
            }
        } catch (IOException e) {
            System.err.println("framestats: " + e);
        }
        // A JFR recording started with the run (-XX:StartFlightRecording) is dumped at the
        // marks: the CDS archive dump at exit stops JFR before it writes on its own.
        if (!jfr) {
            return;
        }
        try {
            for (jdk.jfr.Recording r : jdk.jfr.FlightRecorder.getFlightRecorder()
                    .getRecordings()) {
                r.dump(Paths.get(PATH + ".jfr"));
            }
        } catch (IOException | IllegalStateException e) {
            System.err.println("framestats: jfr " + e);
        }
    }
}
