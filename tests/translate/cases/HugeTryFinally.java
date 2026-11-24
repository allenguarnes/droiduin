// A method that fits the JVM's 64 KB limit as javac compiles it but not as translated from
// dex, all inside one try/finally (the shape of a generated dependency provider wrapped in
// a trace section), so no boundary is free of control flow and the translator moves regions
// into helpers. Exceptions thrown inside a helper reach the finally code in the caller.
import java.util.ArrayList;
import java.util.List;

public class HugeTryFinally {
    static int depth;
    static final StringBuilder log = new StringBuilder();

    static Object make(int k, int fail) {
        if (k == fail) {
            throw new IllegalStateException("make " + k);
        }
        return k % 3 == 0 ? null : Integer.valueOf(k);
    }

    static List<Object> build(int fail) {
        depth++;
        log.append('[');
        try {
            List<Object> list = new ArrayList<>();
            Object o;
            long sum = 0;
            //@repeat 1500
            o = make($i, fail); if (o == null) { o = "d$i"; sum += $i; } list.add(o);
            //@end
            list.add(sum);
            return list;
        } finally {
            depth--;
            log.append(']');
        }
    }

    public static void main(String[] args) {
        List<Object> a = build(-1);
        System.out.println(a.size() + " " + a.get(0) + " " + a.get(1) + " " + a.get(1499) + " "
                + a.get(1500) + " " + a.hashCode());
        for (int fail : new int[] {0, 700, 1499}) {
            try {
                build(fail);
                System.out.println("no exception");
            } catch (IllegalStateException e) {
                System.out.println(e.getMessage() + " " + depth);
            }
        }
        System.out.println(log);
    }
}
