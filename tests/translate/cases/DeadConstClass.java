// Class constants whose value is never read (a class preloader's `X.class` statements):
// the translator drops them, since loading a class runs no static initializer, except
// inside a try whose handlers could catch a loading failure (NoClassDefFoundError,
// LinkageError, Error, Throwable, catch-all/finally), where feature checks need the load.
// Here every class exists, so each form must run as javac's code does; that a dropped
// constant of a missing class no longer throws is a unit test of codegen.
public class DeadConstClass {
    static StringBuilder log = new StringBuilder();

    static class Inited {
        static int x = init();

        static int init() {
            log.append("Inited.clinit ");
            return 7;
        }
    }

    static class A {}
    static class B {}
    static class C {}
    static class D {}

    // A preloader: unread constants, outside any try, with one of an initialized class.
    @SuppressWarnings("unused")
    static void preload() {
        Object o = A.class;
        o = B.class;
        o = C.class;
        o = Inited.class;
        Object p = D.class;
    }

    // Dead in a loop, between live values in the same register.
    static int loop(int n) {
        int sum = 0;
        for (int i = 0; i < n; i++) {
            @SuppressWarnings("unused")
            Object o = (i & 1) == 0 ? A.class : B.class;
            Object q = C.class;
            sum += q.hashCode() == C.class.hashCode() ? i : -1000;
        }
        return sum;
    }

    // Unread inside tries: kept for handlers that could catch a loading failure,
    // dropped for one that cannot (Exception).
    @SuppressWarnings("unused")
    static String tries() {
        StringBuilder sb = new StringBuilder();
        try {
            Object o = A.class;
            sb.append("ncdfe ");
        } catch (NoClassDefFoundError e) {
            sb.append("caught ");
        }
        try {
            Object o = B.class;
            sb.append("linkage ");
        } catch (LinkageError e) {
            sb.append("caught ");
        }
        try {
            Object o = C.class;
            sb.append("error ");
        } catch (Error e) {
            sb.append("caught ");
        }
        try {
            Object o = D.class;
            sb.append("throwable ");
        } catch (Throwable e) {
            sb.append("caught ");
        }
        try {
            Object o = Inited.class;
            sb.append("exception ");
        } catch (Exception e) {
            sb.append("caught ");
        }
        try {
            Object o = A.class;
            sb.append("finally ");
        } finally {
            sb.append("done");
        }
        return sb.toString();
    }

    // Read on one path only, later, and as a lock: kept.
    static String live(boolean flag) {
        Object o = A.class;
        if (flag) {
            o = "replaced";
        }
        synchronized (B.class) {
            return o + " " + C.class.getSimpleName();
        }
    }

    public static void main(String[] args) {
        preload();
        System.out.println("after preload: [" + log + "]");
        System.out.println("x " + Inited.x + " [" + log + "]");
        System.out.println("loop " + loop(9));
        System.out.println("tries " + tries());
        System.out.println("live " + live(false) + " / " + live(true));
    }
}
