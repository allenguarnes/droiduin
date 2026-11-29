// A method that fits the JVM's 64 KB limit as javac compiles it but not as translated from
// dex, shaped like a Kotlin coroutine's `invokeSuspend`: a switch on the saved state jumps
// to its resume point in a run of steps, each falling into the next, each in a try block,
// and suspending (saving its locals and returning) when a step says so. The switch spans
// every boundary, so the translator moves regions into helpers; many locals stay live
// across the steps, and the caller's code around the helpers must stay small.
public class HugeStateMachine {
    static final Object SUSPEND = new Object();
    static final StringBuilder log = new StringBuilder();

    static Object step(int k, int fail) {
        if (k == fail) {
            throw new IllegalStateException("s" + k);
        }
        return k % 37 == 0 ? SUSPEND : Integer.valueOf(k);
    }

    static Object resume(int[] st, int fail) {
        int x0 = st[1], x1 = st[2], x2 = st[3], x3 = st[4], x4 = st[5], x5 = st[6];
        int x6 = st[7], x7 = st[8], x8 = st[9], x9 = st[10];
        long acc = st[11];
        String t0 = "a", t1 = "bb", t2 = "ccc", t3 = "dddd";
        Object r;
        switch (st[0]) {
            //@repeat 330
            case $i:
                try {
                    r = step($i, fail);
                } catch (IllegalStateException e) {
                    log.append(e.getMessage()).append($i % 4 == 0 ? t0 : t1);
                    x3 += $i;
                    r = t2;
                }
                if (r == SUSPEND) {
                    st[0] = $i + 1; st[1] = x0; st[2] = x1; st[3] = x2; st[4] = x3; st[5] = x4;
                    st[6] = x5; st[7] = x6; st[8] = x7; st[9] = x8; st[10] = x9; st[11] = (int) acc;
                    return SUSPEND;
                }
                x0 += r.hashCode(); x1 ^= x0; x2 += $i; acc += x0 * 31 + x9;
                if (x1 < 0) { x4++; x9 = x4 + t3.length(); }
            //@end
            default:
                acc += x2 + x3 + x4 + x5 + x6 + x7 + x8;
        }
        return acc;
    }

    public static void main(String[] args) {
        for (int fail : new int[] {-1, 100}) {
            int[] st = new int[12];
            Object r;
            int n = 0;
            while ((r = resume(st, fail)) == SUSPEND) {
                n++;
            }
            System.out.println(fail + ": " + n + " suspensions, " + r + ", " + log);
        }
    }
}
