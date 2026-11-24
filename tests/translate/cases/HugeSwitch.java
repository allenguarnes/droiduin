// Methods that fit the JVM's 64 KB limit as javac compiles them but not as translated from
// dex, where every boundary is crossed by control flow, so the translator moves regions
// into helper methods: a giant switch whose cases return (a string table), and a loop over
// a giant switch whose cases join after it, inside a try covering all of it, inside a
// synchronized block (a lazily built value table). Exceptions are caught by the
// method-wide try, or escape it from inside a helper and leave the monitor released.
public class HugeSwitch {
    static final int N = 3200;
    static final Object LOCK = new Object();

    static String name(int k) {
        switch (k) {
            //@repeat 7000
            case $i: return "n$i";
            //@end
            default: return null;
        }
    }

    static int f(int k, boolean boom) {
        if (boom && k == 1234) {
            throw new IllegalArgumentException("boom " + k);
        }
        if (k % 97 == 0) {
            throw new IllegalStateException("f" + k);
        }
        return k * 31;
    }

    static int[] values(boolean boom) {
        synchronized (LOCK) {
            int[] a = new int[N + 2];
            for (int i = 0; i < a.length; i++) {
                int v;
                try {
                    switch (i) {
                        //@repeat 3200
                        case $i: v = f($i, boom); break;
                        //@end
                        default: v = -1;
                    }
                } catch (IllegalStateException e) {
                    v = -2 - e.getMessage().length();
                }
                a[i] = v + i;
            }
            return a;
        }
    }

    public static void main(String[] args) {
        long h = 0;
        int nulls = 0;
        for (int k = -1; k <= 7001; k++) {
            String s = name(k);
            if (s == null) {
                nulls++;
            } else {
                h = h * 31 + s.hashCode();
            }
        }
        System.out.println(name(0) + " " + name(3500) + " " + name(6999) + " " + h + " " + nulls);
        System.out.println(name(42) == "n42");

        int[] a = values(false);
        long sum = 0;
        for (int v : a) {
            sum = sum * 17 + v;
        }
        System.out.println(a.length + " " + a[0] + " " + a[97] + " " + a[1234] + " " + a[N + 1]
                + " " + sum);
        try {
            values(true);
            System.out.println("no exception");
        } catch (IllegalArgumentException e) {
            System.out.println("caught " + e.getMessage() + " " + Thread.holdsLock(LOCK));
        }
        System.out.println(values(false)[1234] == a[1234]);
    }
}
