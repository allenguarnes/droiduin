import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Summarizes a benchmark's frame records: {@code java FrameReport.java <stats> <label>...}.
 * The stats file holds the framework's {@code m}/{@code f} lines (droiduin.framestats) and the
 * render thread's {@code r} lines (DROIDUIN_FRAMESTATS). Consecutive marks bound the segments,
 * one label each; segments sharing a label are pooled into one row (transition benchmarks
 * repeat a label per open/close). Prints one row per label.
 *
 * <p>Columns: frames; main thread per frame, wall (input dispatch since the last frame + the
 * frame: animation, measure/layout, record, submit) p50/p95/p99/max and the frame's own CPU
 * time p50/p95 (wall above CPU is waiting or being descheduled: a loaded machine); record and
 * submit averages; render thread (replay + present) p50/p95/p99/max; frame-to-frame interval
 * (frame starts, gaps over 100 ms are idle and skipped) p50/p95; jank: frames started over
 * 25 ms (1.5 vsyncs at 60 Hz) after they were requested, a missed vsync; main-thread
 * allocation per frame; per segment, the main thread's whole CPU time (frames and everything
 * between them: activity starts, inflation), the time from the segment's start to the end
 * of its first frame (presented, when the render thread's lines are there: a window shown
 * again) and of its last frame (a transition's settle time), median/max over the label's
 * segments.
 * When the render thread's lines carry its phases, a second row splits its time p50/p99/max:
 * acquiring the buffer, drawing the frame's picture into it, and flush + submit + present.
 */
public class FrameReport {
    public static void main(String[] args) throws Exception {
        List<long[]> marks = new ArrayList<>();
        List<long[]> frames = new ArrayList<>();
        List<long[]> render = new ArrayList<>();
        for (String line : Files.readAllLines(Path.of(args[0]))) {
            String[] t = line.split(" ");
            long[] v = new long[t.length - 1];
            for (int i = 1; i < t.length; i++) {
                v[i - 1] = Long.parseLong(t[i]);
            }
            switch (t[0]) {
                case "m" -> marks.add(v);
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
        Map<String, List<long[]>> segments = new LinkedHashMap<>();
        for (int s = 0; s + 1 < marks.size(); s++) {
            String label = s + 1 < args.length ? args[s + 1] : "seg" + s;
            long[] from = marks.get(s);
            long[] to = marks.get(s + 1);
            long cpu = from.length > 1 && to.length > 1 ? to[1] - from[1] : 0;
            segments.computeIfAbsent(label, k -> new ArrayList<>())
                    .add(new long[] {from[0], to[0], cpu});
        }
        System.out.printf("  %-8s %5s | %-27s | %-11s | %-11s | %-27s | %-11s %4s | %5s | %-13s"
                + " | %-13s | %-13s%n", "segment", "frames", "main ms p50/p95/p99/max", "cpu p50/p95",
                "rec/sub avg", "render ms p50/p95/p99/max", "interval p50/p95", "jank",
                "KB/f", "seg cpu ms", "first ms", "settle ms");
        segments.forEach((label, list) -> row(label, list, frames, render));
    }

    private static void row(String label, List<long[]> segs, List<long[]> frames,
            List<long[]> render) {
        List<Double> main = new ArrayList<>();
        List<Double> cpu = new ArrayList<>();
        List<Double> intervals = new ArrayList<>();
        List<Double> r = new ArrayList<>();
        List<List<Double>> phases = List.of(new ArrayList<>(), new ArrayList<>(),
                new ArrayList<>());
        List<Double> segCpu = new ArrayList<>();
        List<Double> settle = new ArrayList<>();
        List<Double> first = new ArrayList<>();
        double rec = 0;
        double sub = 0;
        long alloc = 0;
        int missed = 0;
        for (long[] seg : segs) {
            long from = seg[0];
            long to = seg[1];
            segCpu.add(seg[2] / 1e6);
            long prev = -1;
            long last = from;
            long firstEnd = -1;
            for (long[] f : frames) {
                if (f[0] < from || f[1] > to) {
                    continue;
                }
                main.add((f[1] - f[0] + f[2]) / 1e6);
                if (f.length > 8) {
                    cpu.add(f[8] / 1e6);
                }
                rec += f[4] / 1e6;
                sub += f[5] / 1e6;
                alloc += f[6];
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
                last = f[1];
                if (firstEnd < 0) {
                    firstEnd = f[1];
                }
            }
            settle.add((last - from) / 1e6);
            boolean presented = false;
            for (long[] f : render) {
                if (f[0] >= from && f[0] <= to) {
                    if (!presented) {
                        presented = true;
                        firstEnd = f[0] + f[1];
                    }
                    r.add(f[1] / 1e6);
                    for (int p = 0; p < 3 && f.length > 4; p++) {
                        phases.get(p).add(f[2 + p] / 1e6);
                    }
                }
            }
            if (firstEnd >= 0) {
                first.add((firstEnd - from) / 1e6);
            }
        }
        int n = main.size();
        double[] m = sorted(main);
        double[] c = sorted(cpu);
        double[] rr = sorted(r);
        double[] iv = sorted(intervals);
        double[] sc = sorted(segCpu);
        double[] st = sorted(settle);
        double[] fi = sorted(first);
        System.out.printf("  %-8s %5d | %6.2f %6.2f %6.2f %6.1f | %5.2f %5.2f | %5.2f %5.2f |"
                        + " %6.2f %6.2f %6.2f %6.1f | %5.2f %5.2f %4d | %5.1f | %6.1f %6.1f"
                        + " | %6.0f %6.0f | %6.0f %6.0f%n",
                label, n, pct(m, 50), pct(m, 95), pct(m, 99), pct(m, 100), pct(c, 50),
                pct(c, 95), n == 0 ? 0 : rec / n, n == 0 ? 0 : sub / n, pct(rr, 50),
                pct(rr, 95), pct(rr, 99), pct(rr, 100), pct(iv, 50), pct(iv, 95), missed,
                n == 0 ? 0 : alloc / 1024.0 / n, pct(sc, 50), pct(sc, 100), pct(fi, 50), pct(fi, 100), pct(st, 50),
                pct(st, 100));
        if (!phases.get(0).isEmpty()) {
            double[] a = sorted(phases.get(0));
            double[] d = sorted(phases.get(1));
            double[] p = sorted(phases.get(2));
            System.out.printf("  %-14s render acquire %5.2f %5.2f %5.1f | draw %5.2f %5.2f %5.1f"
                            + " | present %5.2f %5.2f %5.1f%n", "", pct(a, 50), pct(a, 99),
                    pct(a, 100), pct(d, 50), pct(d, 99), pct(d, 100), pct(p, 50), pct(p, 99),
                    pct(p, 100));
        }
    }

    private static double[] sorted(List<Double> v) {
        double[] a = new double[v.size()];
        for (int i = 0; i < a.length; i++) {
            a[i] = v.get(i);
        }
        Arrays.sort(a);
        return a;
    }

    private static double pct(double[] a, int p) {
        if (a.length == 0) {
            return 0;
        }
        int i = (int) Math.ceil(p / 100.0 * a.length) - 1;
        return a[Math.max(0, Math.min(a.length - 1, i))];
    }
}
