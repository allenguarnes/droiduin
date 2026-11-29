// A method that fits the JVM's 64 KB limit as javac compiles it but not as translated from
// dex, so the translator splits it into parts; one part holds an `if` whose body is over
// 32 KB, so its branch widens to `goto_w` and the part needs a frame at the fallthrough (the
// shape of a generated dependency factory).
public class HugeWideBranch {
    static final Object[] A = new Object[1800];
    static final Object[] B = new Object[1200];

    static Object v(int i) {
        return i % 7 == 0 ? null : Integer.valueOf(i);
    }

    static int build(boolean full) {
        int hits = 0;
        if (full) {
            //@repeat 1800
            A[$i] = v($i);
            //@end
            hits++;
        }
        //@repeat 1200
        B[$i] = v($i);
        //@end
        return hits;
    }

    public static void main(String[] args) {
        System.out.println(build(false) + " " + A[1] + " " + B[1199]);
        System.out.println(build(true) + " " + A[1] + " " + A[1799] + " " + B[8]);
    }
}
