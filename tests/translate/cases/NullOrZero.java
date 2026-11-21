// One dex register holding null on one path and int/float 0 on another:
// `const/4 vX, 0` is untyped, so the translator must infer the type per use.
public class NullOrZero {
    static int[] ints;
    static Object obj;

    static Object pick(boolean b) {
        Object o = null;
        int i = 0;
        if (b) return o;
        return Integer.valueOf(i);
    }

    static String nullOrZero(int sel) {
        Object ref = null;
        int n = 0;
        float f = 0f;
        long l = 0L;
        double d = 0.0;
        switch (sel) {
            case 0: return String.valueOf(ref);
            case 1: return String.valueOf(n);
            case 2: return String.valueOf(f);
            case 3: return String.valueOf(l);
            case 4: return String.valueOf(d);
            default: return ref == null ? "null-eq" : "non-null";
        }
    }

    // if-eqz on a reference vs on an int, same zero constant.
    static String cmpZero(Object o, int i) {
        StringBuilder sb = new StringBuilder();
        sb.append(o == null ? "o=null " : "o=obj ");
        sb.append(i == 0 ? "i=0" : "i!=0");
        return sb.toString();
    }

    // Array that is only ever null: aget/aput/array-length on a null constant.
    static void nullArray() {
        int[] a = null;
        try {
            a[0] = 1;
        } catch (NullPointerException e) {
            System.out.println("aput null: " + e.getClass().getName());
        }
        try {
            System.out.println(a[0]);
        } catch (NullPointerException e) {
            System.out.println("aget null: " + e.getClass().getName());
        }
        try {
            System.out.println(a.length);
        } catch (NullPointerException e) {
            System.out.println("length null: " + e.getClass().getName());
        }
        long[] la = null;
        try {
            la[1] = 5L;
        } catch (NullPointerException e) {
            System.out.println("aput-wide null: " + e.getClass().getName());
        }
        Object[] oa = null;
        try {
            System.out.println(oa[0]);
        } catch (NullPointerException e) {
            System.out.println("aget-object null: " + e.getClass().getName());
        }
    }

    // Null receiver: invoke, field get/put, monitor-enter, throw.
    static void nullUses() {
        String s = null;
        try {
            s.length();
        } catch (NullPointerException e) {
            System.out.println("invoke null: " + e.getClass().getName());
        }
        Holder h = null;
        try {
            h.x = 1;
        } catch (NullPointerException e) {
            System.out.println("iput null: " + e.getClass().getName());
        }
        try {
            System.out.println(h.x);
        } catch (NullPointerException e) {
            System.out.println("iget null: " + e.getClass().getName());
        }
        try {
            synchronized (h) {
                System.out.println("unreachable");
            }
        } catch (NullPointerException e) {
            System.out.println("monitor null: " + e.getClass().getName());
        }
        RuntimeException r = null;
        try {
            throw r;
        } catch (NullPointerException e) {
            System.out.println("throw null: " + e.getClass().getName());
        }
    }

    static class Holder { int x; }

    // A variable that is null/0 then reassigned in a loop.
    static int loopReuse(int n) {
        Integer boxed = null;
        int acc = 0;
        for (int i = 0; i < n; i++) {
            if (boxed == null) boxed = 0;
            boxed = boxed + i;
            acc += boxed;
        }
        return acc;
    }

    public static void main(String[] args) {
        System.out.println(pick(true));
        System.out.println(pick(false));
        for (int i = 0; i <= 5; i++) System.out.println("sel " + i + ": " + nullOrZero(i));
        System.out.println(cmpZero(null, 0));
        System.out.println(cmpZero("x", 3));
        System.out.println("static ints null: " + (ints == null) + ", obj null: " + (obj == null));
        ints = new int[0];
        obj = 0;
        System.out.println("now: " + ints.length + " " + obj);
        nullArray();
        nullUses();
        System.out.println("loopReuse " + loopReuse(5));
        Object[] mix = {null, 0, 0L, 0f, 0d, '\0', (byte) 0, (short) 0, false};
        for (Object o : mix) System.out.println(o == null ? "null" : o.getClass().getSimpleName() + ":" + (o instanceof Character ? (Object) (int) (Character) o : o));
    }
}
