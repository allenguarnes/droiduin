package droiduin.graphics;

import android.graphics.RenderNode;
import android.util.Log;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;

/**
 * Frame dumps for diagnosing drawing bugs: with {@code -Ddroiduin.dump_frame=<dir>}, the next
 * frame each window draws {@code droiduin.dump_frame_delay} seconds after the app's first frame
 * (default 10),
 * and again after each time a file named {@code dump-now} is created in that directory (looked
 * for at most once a second), is written to {@code <dir>/frame-<n>/}: per window (root list
 * {@code <id>}), {@code list-<id>.skp}, the frame as a Skia picture for Skia's debugger, with
 * every layer drawn in place and the bitmaps embedded as PNG; {@code list-<id>.png}, that
 * picture rendered on the CPU; and {@code list-<id>.txt}, the frame's lists and the
 * properties of the render nodes that draw them. Windows draw only when something changes, so
 * after a trigger, hover or scroll a window to dump it. Off (and free) without the property.
 */
public final class FrameDump {
    private static final String DIR = System.getProperty("droiduin.dump_frame");
    static final boolean ON = DIR != null && !DIR.isEmpty();
    private static final String TAG = "FrameDump";
    /** Nanoseconds a dump stays open for windows that have not drawn yet. */
    private static final long OPEN_NS = 3_000_000_000L;
    private static final long CHECK_NS = 1_000_000_000L;
    private static final long DELAY_NS = ON ? (long) (delaySeconds() * 1e9) : 0;

    private static final long sStart = System.nanoTime();
    private static boolean sFirstDone;
    /** The open dump's number (0 before the first) and when it closes (0: none open). */
    private static int sDump;
    private static long sCloses;
    private static long sNextCheck;
    /** Root lists the open dump has written. */
    private static final HashSet<Integer> sWritten = new HashSet<>();

    private FrameDump() {}

    /** Whether the frame root list {@code id} is drawing now goes into a dump. */
    static synchronized boolean due(int id) {
        long now = System.nanoTime();
        if (sCloses == 0 || now - sCloses > 0) {
            sCloses = 0;
            if (!triggered(now)) {
                return false;
            }
            sDump++;
            sCloses = now + OPEN_NS;
            sWritten.clear();
            Log.i(TAG, "dumping the next frame of each window to "
                    + new File(DIR, "frame-" + sDump));
        }
        return sWritten.add(id);
    }

    private static boolean triggered(long now) {
        if (!sFirstDone && now - sStart >= DELAY_NS) {
            sFirstDone = true;
            return true;
        }
        if (now - sNextCheck < 0) {
            return false;
        }
        sNextCheck = now + CHECK_NS;
        return new File(DIR, "dump-now").delete();
    }

    private static double delaySeconds() {
        try {
            return Math.max(0, Double.parseDouble(
                    System.getProperty("droiduin.dump_frame_delay", "10")));
        } catch (NumberFormatException e) {
            return 10;
        }
    }

    /** Writes frame {@code f} of root list {@code id}; failures are logged, never thrown. */
    static void write(Frame f, int id, int width, int height) {
        int dump;
        synchronized (FrameDump.class) {
            dump = sDump;
        }
        try {
            File dir = new File(DIR, "frame-" + dump);
            Files.createDirectories(dir.toPath());
            String prefix = new File(dir, "list-" + id).getPath();
            Files.write(new File(prefix + ".txt").toPath(),
                    describe(f, width, height).getBytes(StandardCharsets.UTF_8));
            nDumpFrame(f.buffers, f.lists, f.listCount, f.refs, f.handles, f.handleCount,
                    f.propsBuffer(), f.propsSize(), f.sync, width, height, prefix);
            Log.i(TAG, "wrote " + prefix + ".{skp,png,txt}");
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "frame dump failed", e);
        }
    }

    /**
     * The frame's lists: per list (by slot), its id, recording version, op bytes, bitmaps and
     * the slots it draws (its node table), then its render node's properties.
     */
    private static String describe(Frame f, int width, int height) {
        StringBuilder sb = new StringBuilder(256 * f.listCount);
        sb.append("# ").append(width).append('x').append(height)
                .append(" px; slot 0 is the window's root. draws: slots of the list's render"
                        + " nodes\n");
        for (int k = 0; k < f.listCount; k++) {
            int o = k * Frame.STRIDE;
            DisplayList l = f.listAt(k);
            sb.append("list ").append(f.lists[o + 10]);
            if (l == null) {
                sb.append(" draws nothing\n");
                continue;
            }
            sb.append(" id=").append(l.id())
                    .append(" version=").append(l.version())
                    .append(" opBytes=").append(f.lists[o])
                    .append(" bitmaps=").append(f.lists[o + 2])
                    .append(" draws=[");
            for (int j = 0; j < f.lists[o + 4]; j++) {
                sb.append(j == 0 ? "" : " ").append(f.refs[f.lists[o + 3] + j]);
            }
            sb.append("]\n");
            RenderNode node = f.nodeAt(k);
            if (node != null) {
                sb.append("    ");
                node.describe(sb);
                sb.append('\n');
            }
        }
        return sb.toString();
    }

    private static native void nDumpFrame(Object[] buffers, int[] lists, int listCount,
            int[] refs, long[] handles, int handleCount, ByteBuffer props, int propsSize,
            int[] sync, int width, int height, String prefix);
}
