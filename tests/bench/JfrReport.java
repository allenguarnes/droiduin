import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipFile;
import jdk.jfr.consumer.RecordedClass;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordedStackTrace;
import jdk.jfr.consumer.RecordedThread;
import jdk.jfr.consumer.RecordingFile;

/**
 * Attributes a JFR recording's CPU samples and allocation samples to the framework's own
 * methods: {@code java JfrReport.java [options] <recording.jfr>}.
 *
 * <p>A frame is the framework's when its class is in framework.jar, the JDK's when its class
 * comes from a {@code java.*}, {@code jdk.*}, {@code sun.*} or {@code javax.*} package outside
 * that jar, and the app's otherwise. A sample belongs to the first framework frame reached
 * from the top of its stack through JDK frames only (the framework's own code, or JDK code it
 * called directly); samples whose first non-JDK frame is the app's are counted as app.
 *
 * <p>Prints, each as a top-N list: CPU samples by framework method, self (the sample's own
 * method, with the JDK leaf methods it was in) and total (the method anywhere on the stack);
 * allocated bytes by framework site (method and line) with the classes allocated there, by
 * class allocated from framework sites, and by framework method total.
 *
 * <p>Options: {@code --framework <jar>} (default target/framework/framework.jar),
 * {@code --top N} (default 40), {@code --thread <name>} (only that thread, e.g. main),
 * {@code --stats <frames.txt> --window startup|marks} (only the samples before the first
 * benchmark mark, or between the first and last marks of a droiduin.framestats file),
 * {@code --callers <method substring>} (the framework callers of matching self methods).
 */
public class JfrReport {
    private static final Set<String> OURS = new HashSet<>();

    private static final class Count {
        long n;
        final Map<String, long[]> detail = new HashMap<>();

        void add(long w, String d) {
            n += w;
            if (d != null) {
                detail.computeIfAbsent(d, k -> new long[1])[0] += w;
            }
        }
    }

    public static void main(String[] args) throws Exception {
        String jar = "target/framework/framework.jar";
        String stats = null;
        String window = null;
        String thread = null;
        String callers = null;
        int top = 40;
        String file = null;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--framework" -> jar = args[++i];
                case "--top" -> top = Integer.parseInt(args[++i]);
                case "--thread" -> thread = args[++i];
                case "--stats" -> stats = args[++i];
                case "--window" -> window = args[++i];
                case "--callers" -> callers = args[++i];
                default -> file = args[i];
            }
        }
        try (ZipFile zip = new ZipFile(jar)) {
            zip.stream().forEach(e -> {
                String n = e.getName();
                if (n.endsWith(".class")) {
                    OURS.add(n.substring(0, n.length() - 6).replace('/', '.'));
                }
            });
        }
        long from = Long.MIN_VALUE;
        long to = Long.MAX_VALUE;
        if (stats != null && window != null) {
            long wall = 0;
            long nano = 0;
            List<Long> marks = new ArrayList<>();
            for (String line : Files.readAllLines(Path.of(stats))) {
                String[] t = line.split(" ");
                if (t[0].equals("w")) {
                    wall = Long.parseLong(t[1]);
                    nano = Long.parseLong(t[2]);
                } else if (t[0].equals("m")) {
                    marks.add(Long.parseLong(t[1]));
                }
            }
            long first = wall + (marks.get(0) - nano) / 1_000_000;
            long last = wall + (marks.get(marks.size() - 1) - nano) / 1_000_000;
            if (window.equals("startup")) {
                to = first;
            } else {
                from = first;
                to = last;
            }
        }

        Map<String, Count> cpuSelf = new HashMap<>();
        Map<String, Count> cpuTotal = new HashMap<>();
        Map<String, Count> cpuCallers = new HashMap<>();
        Map<String, Count> allocSite = new HashMap<>();
        Map<String, Count> allocClass = new HashMap<>();
        Map<String, Count> allocTotal = new HashMap<>();
        long cpuAll = 0;
        long cpuOurs = 0;
        long cpuApp = 0;
        long allocAll = 0;
        long allocOurs = 0;
        long allocApp = 0;
        Set<String> seen = new HashSet<>();
        try (RecordingFile rf = new RecordingFile(Path.of(file))) {
            while (rf.hasMoreEvents()) {
                RecordedEvent e = rf.readEvent();
                String type = e.getEventType().getName();
                boolean cpu = type.equals("jdk.ExecutionSample")
                        || type.equals("jdk.CPUTimeSample");
                boolean alloc = type.equals("jdk.ObjectAllocationSample");
                if (!cpu && !alloc) {
                    continue;
                }
                long at = e.getStartTime().toEpochMilli();
                if (at < from || at > to) {
                    continue;
                }
                RecordedStackTrace st = e.getStackTrace();
                if (st == null) {
                    continue;
                }
                if (thread != null) {
                    RecordedThread t = cpu && e.hasField("sampledThread")
                            ? e.getThread("sampledThread") : e.getThread("eventThread");
                    if (t == null || !thread.equals(t.getJavaName())) {
                        continue;
                    }
                }
                List<RecordedFrame> frames = st.getFrames();
                long w = alloc ? e.getLong("weight") : 1;
                // The owner: the first framework frame reached through JDK frames only.
                int owner = -1;
                boolean app = false;
                for (int i = 0; i < frames.size(); i++) {
                    String c = frames.get(i).getMethod().getType().getName();
                    if (OURS.contains(c)) {
                        owner = i;
                        break;
                    }
                    if (!jdk(c)) {
                        app = true;
                        break;
                    }
                }
                if (cpu) {
                    cpuAll += w;
                    cpuApp += app ? w : 0;
                } else {
                    allocAll += w;
                    allocApp += app ? w : 0;
                }
                seen.clear();
                for (RecordedFrame f : frames) {
                    if (OURS.contains(f.getMethod().getType().getName())) {
                        String m = method(f);
                        if (seen.add(m)) {
                            (cpu ? cpuTotal : allocTotal).computeIfAbsent(m, k -> new Count())
                                    .add(w, null);
                        }
                    }
                }
                if (owner < 0) {
                    continue;
                }
                RecordedFrame f = frames.get(owner);
                String m = method(f);
                if (cpu) {
                    cpuOurs += w;
                    cpuSelf.computeIfAbsent(m, k -> new Count())
                            .add(w, owner == 0 ? "self" : method(frames.get(0)));
                    if (callers != null && m.contains(callers)) {
                        StringBuilder sb = new StringBuilder();
                        int shown = 0;
                        for (int i = owner + 1; i < frames.size() && shown < 4; i++) {
                            if (OURS.contains(frames.get(i).getMethod().getType().getName())) {
                                sb.append(shown++ == 0 ? "" : " < ").append(method(frames.get(i)));
                            }
                        }
                        cpuCallers.computeIfAbsent(m, k -> new Count()).add(w, sb.toString());
                    }
                } else {
                    allocOurs += w;
                    RecordedClass oc = e.getClass("objectClass");
                    String cls = oc == null ? "?" : oc.getName();
                    allocSite.computeIfAbsent(m + ":" + f.getLineNumber(), k -> new Count())
                            .add(w, cls + (owner == 0 ? "" : " via " + method(frames.get(0))));
                    allocClass.computeIfAbsent(cls, k -> new Count()).add(w, m);
                }
            }
        }
        System.out.printf("CPU samples: %d (framework-owned %d = %.1f%%, app-owned %d = %.1f%%)%n",
                cpuAll, cpuOurs, pct(cpuOurs, cpuAll), cpuApp, pct(cpuApp, cpuAll));
        print("CPU self by framework method (with JDK leaves)", cpuSelf, cpuAll, top, 3, false);
        print("CPU total by framework method", cpuTotal, cpuAll, top, 0, false);
        if (callers != null) {
            print("Framework callers of *" + callers + "*", cpuCallers, cpuAll, top, 8, false);
        }
        System.out.printf("%nAllocation: %.1f MB (framework-owned %.1f MB = %.1f%%, app-owned"
                        + " %.1f MB = %.1f%%)%n", allocAll / 1e6, allocOurs / 1e6,
                pct(allocOurs, allocAll), allocApp / 1e6, pct(allocApp, allocAll));
        print("Allocated bytes by framework site", allocSite, allocAll, top, 3, true);
        print("Allocated bytes by class (framework sites)", allocClass, allocAll, top, 3, true);
        print("Allocated bytes total by framework method", allocTotal, allocAll, top, 0, true);
    }

    private static boolean jdk(String c) {
        return c.startsWith("java.") || c.startsWith("jdk.") || c.startsWith("sun.")
                || c.startsWith("javax.") || c.startsWith("com.sun.");
    }

    private static String method(RecordedFrame f) {
        return f.getMethod().getType().getName() + "." + f.getMethod().getName();
    }

    private static double pct(long a, long b) {
        return b == 0 ? 0 : 100.0 * a / b;
    }

    private static void print(String title, Map<String, Count> map, long all, int top,
            int details, boolean bytes) {
        System.out.println("\n" + title + ":");
        List<Map.Entry<String, Count>> list = new ArrayList<>(map.entrySet());
        list.sort((a, b) -> Long.compare(b.getValue().n, a.getValue().n));
        for (int i = 0; i < Math.min(top, list.size()); i++) {
            Count c = list.get(i).getValue();
            StringBuilder sb = new StringBuilder();
            List<Map.Entry<String, long[]>> d = new ArrayList<>(c.detail.entrySet());
            d.sort((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
            for (int k = 0; k < Math.min(details, d.size()); k++) {
                sb.append(k == 0 ? "  [" : "; ").append(d.get(k).getKey()).append(' ')
                        .append(Math.round(pct(d.get(k).getValue()[0], c.n))).append('%');
            }
            if (sb.length() > 0) {
                sb.append(']');
            }
            if (bytes) {
                System.out.printf("  %8.2f MB %5.1f%%  %s%s%n", c.n / 1e6, pct(c.n, all),
                        list.get(i).getKey(), sb);
            } else {
                System.out.printf("  %7d %5.1f%%  %s%s%n", c.n, pct(c.n, all),
                        list.get(i).getKey(), sb);
            }
        }
    }
}
