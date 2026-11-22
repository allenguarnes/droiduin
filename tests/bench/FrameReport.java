import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Summarizes a scroll benchmark's frame records: {@code java FrameReport.java <stats> <label>...}.
 * The stats file holds the framework's {@code m}/{@code f} lines (droiduin.framestats) and the
 * render thread's {@code r} lines (DROIDUIN_FRAMESTATS). Consecutive marks bound the segments,
 * one label each; prints one row per segment.
 *
 * <p>Columns: frames; main thread per frame (input dispatch since the last frame + the frame:
 * animation, measure/layout, record, submit) avg/p50/p95/max; its record and submit averages;
 * render thread (replay + present) avg/p95/max; frame-to-frame interval (frame starts, gaps over
 * 100 ms are idle and skipped) p50/p95 and late frames (started over 25 ms, 1.5 vsyncs at 60 Hz,
 * after they were requested: a missed vsync); main-thread frames over 16.7 ms; main-thread allocation per frame and per second.
 */
public class FrameReport {
    public static void main(String[] args) throws Exception {
        List<Long> marks = new ArrayList<>();
        List<long[]> frames = new ArrayList<>();
        List<long[]> render = new ArrayList<>();
        for (String line : Files.readAllLines(Path.of(args[0]))) {
            String[] t = line.split(" ");
            long[] v = new long[t.length - 1];
            for (int i = 1; i < t.length; i++) {
                v[i - 1] = Long.parseLong(t[i]);
            }
            switch (t[0]) {
                case "m" -> marks.add(v[0]);
                case "f" -> frames.add(v);
                case "r" -> render.add(v);
                case "w" -> {
                }
                default -> throw new IllegalArgumentException(line);
            }
        }
        if (marks.size() < 2) {
            System.out.println("  (no benchmark window: " + marks.size() + " marks)");
            return;
        }
        System.out.printf("  %-10s %6s | %-29s | %-11s | %-19s | %-21s | %5s | %-15s%n",
                "segment", "frames", "main ms avg/p50/p95/max", "rec/sub avg",
                "render avg/p95/max", "interval p50/p95 late", ">16.7", "alloc KB/f MB/s");
        for (int s = 0; s + 1 < marks.size(); s++) {
            long from = marks.get(s);
            long to = marks.get(s + 1);
            String label = s + 1 < args.length ? args[s + 1] : "seg" + s;
            row(label, frames, render, from, to);
        }
    }

    private static void row(String label, List<long[]> frames, List<long[]> render, long from,
            long to) {
        List<Double> main = new ArrayList<>();
        List<Double> intervals = new ArrayList<>();
        double rec = 0;
        double sub = 0;
        long alloc = 0;
        int slow = 0;
        int missed = 0;
        long prev = -1;
        for (long[] f : frames) {
            if (f[0] < from || f[1] > to) {
                continue;
            }
            double ms = (f[1] - f[0] + f[2]) / 1e6;
            main.add(ms);
            rec += f[4] / 1e6;
            sub += f[5] / 1e6;
            alloc += f[6];
            if (ms > 16.7) {
                slow++;
            }
            if (f[0] - f[7] > 25_000_000L) {
                missed++;
            }
            if (prev >= 0) {
                double gap = (f[0] - prev) / 1e6;
                if (gap <= 100) {
                    intervals.add(gap);
                }
            }
            prev = f[0];
        }
        List<Double> r = new ArrayList<>();
        for (long[] f : render) {
            if (f[0] >= from && f[0] <= to) {
                r.add(f[1] / 1e6);
            }
        }
        int n = main.size();
        double secs = (to - from) / 1e9;
        double[] m = sorted(main);
        double[] rr = sorted(r);
        double[] iv = sorted(intervals);
        System.out.printf("  %-10s %6d | %6.2f %6.2f %6.2f %7.2f | %5.2f %5.2f | %5.2f %5.2f %7.2f |"
                        + " %6.2f %6.2f %6d | %5d | %6.1f %7.1f%n",
                label, n, avg(m), pct(m, 50), pct(m, 95), pct(m, 100), n == 0 ? 0 : rec / n,
                n == 0 ? 0 : sub / n, avg(rr), pct(rr, 95), pct(rr, 100), pct(iv, 50), pct(iv, 95),
                missed, slow, n == 0 ? 0 : alloc / 1024.0 / n, alloc / 1048576.0 / secs);
    }

    private static double[] sorted(List<Double> v) {
        double[] a = new double[v.size()];
        for (int i = 0; i < a.length; i++) {
            a[i] = v.get(i);
        }
        Arrays.sort(a);
        return a;
    }

    private static double avg(double[] a) {
        double s = 0;
        for (double v : a) {
            s += v;
        }
        return a.length == 0 ? 0 : s / a.length;
    }

    private static double pct(double[] a, int p) {
        if (a.length == 0) {
            return 0;
        }
        int i = (int) Math.ceil(p / 100.0 * a.length) - 1;
        return a[Math.max(0, Math.min(a.length - 1, i))];
    }
}
