// Register liveness: values a handler reads that the try body overwrites, registers that
// die and come back in loops, the same constant read as int and as float, wide pairs whose
// halves are reused, values that live only on an exception path, and a lock held across a
// handler.
public class Liveness {
    static int sink;

    static int thrower(int x) {
        if (x % 3 == 0) throw new IllegalStateException("x" + x);
        return x * 2;
    }

    // `r` is overwritten inside the try; the handler must see the value before the throw.
    static int handlerSeesOld(int n) {
        int r = -1;
        int steps = 0;
        try {
            for (int i = 1; i <= n; i++) {
                r = thrower(i);
                steps++;
            }
        } catch (IllegalStateException e) {
            return r * 100 + steps;
        }
        return r;
    }

    // `a` dies after its last read in the first half of the body and is redefined later.
    static long loopReuse(int n) {
        long acc = 0;
        int a = 7;
        for (int i = 0; i < n; i++) {
            acc += a;
            a = i * 3;
            if ((i & 1) == 0) {
                int b = a + i;
                acc ^= b;
            } else {
                float f = a / 2f;
                acc += (long) f;
            }
        }
        return acc;
    }

    // d8 shares one constant register between int and float uses of the same bits.
    static String sharedBits(boolean flag) {
        int i = 0x3f800000;
        float f = 1.0f;
        int z = 0;
        Object o = null;
        if (flag) {
            return i + "/" + f + "/" + z;
        }
        return Float.intBitsToFloat(i) + f + "/" + (o == null) + z;
    }

    // Wide values whose registers get reused for narrow ones and vice versa.
    static String widePairs(long seed) {
        long x = seed * 31;
        double d = x / 7.0;
        int lo = (int) x;
        int hi = (int) (x >>> 32);
        long y = ((long) hi << 32) | (lo & 0xffffffffL);
        double e = d * 2;
        int k = (int) e;
        return x + " " + y + " " + (x == y) + " " + k + " " + lo;
    }

    // A value read only on the exception path and after the handler.
    static String onlyOnThrow(int v) {
        String msg = "v=" + v;
        int saved = v * 5;
        try {
            sink = thrower(v);
            msg = null;
        } catch (RuntimeException ex) {
            return msg + " saved=" + saved + " " + ex.getMessage();
        }
        return "ok " + sink + " " + (msg == null);
    }

    static final Object LOCK = new Object();
    static int counter;

    // The monitor register is read by the handler's monitor-exit.
    static int locked(int v) {
        synchronized (LOCK) {
            counter += thrower(v);
            return counter;
        }
    }

    public static void main(String[] args) {
        for (int n = 0; n < 5; n++) System.out.println("handlerSeesOld " + n + " " + handlerSeesOld(n));
        System.out.println("loopReuse " + loopReuse(10) + " " + loopReuse(0));
        System.out.println("sharedBits " + sharedBits(true) + " " + sharedBits(false));
        System.out.println("widePairs " + widePairs(123456789L) + " " + widePairs(-5));
        for (int v = 1; v <= 3; v++) System.out.println("onlyOnThrow " + onlyOnThrow(v));
        for (int v = 1; v <= 3; v++) {
            try {
                System.out.println("locked " + locked(v));
            } catch (IllegalStateException e) {
                System.out.println("locked threw " + e.getMessage() + " " + counter);
            }
        }
    }
}
