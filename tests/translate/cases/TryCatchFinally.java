// Exception tables: nested try/catch/finally, rethrow, multi-catch,
// finally that overrides a return or an exception, finally on break/continue,
// and catch handlers whose ranges overlap.
public class TryCatchFinally {
    static StringBuilder log = new StringBuilder();

    @SuppressWarnings("finally")
    static int finallyReturn() {
        try {
            throw new IllegalStateException();
        } finally {
            return 42;
        }
    }

    @SuppressWarnings("finally")
    static int finallyOverrides() {
        int x = 1;
        try {
            return x;
        } finally {
            x = 2;
            log.append("[fo x=").append(x).append(']');
        }
    }

    static int nested(int mode) {
        int r = 0;
        try {
            r += 1;
            try {
                r += 10;
                if (mode == 1) throw new IllegalArgumentException();
                if (mode == 2) throw new UnsupportedOperationException();
                if (mode == 3) throw new Error("e");
                r += 100;
            } catch (IllegalArgumentException e) {
                r += 1000;
            } finally {
                r += 10000;
            }
            r += 100000;
        } catch (UnsupportedOperationException e) {
            r += 1000000;
        } catch (Error e) {
            r += 2000000;
        } finally {
            r += 10000000;
        }
        return r;
    }

    static void rethrow(int mode) throws Exception {
        try {
            if (mode == 0) throw new java.io.IOException();
            if (mode == 1) throw new IllegalStateException();
        } catch (Exception e) {
            log.append("[caught ").append(e.getClass().getSimpleName()).append(']');
            throw e;
        }
    }

    static String multi(int mode) {
        try {
            switch (mode) {
                case 0: throw new ArithmeticException();
                case 1: throw new ArrayIndexOutOfBoundsException();
                case 2: Object o = "s"; return ((Integer) o).toString();
                default: return "none";
            }
        } catch (ArithmeticException | IndexOutOfBoundsException e) {
            return "multi:" + e.getClass().getSimpleName();
        } catch (RuntimeException e) {
            return "rt:" + e.getClass().getSimpleName();
        }
    }

    static String loopFinally() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 5; i++) {
            try {
                if (i == 1) continue;
                if (i == 3) break;
                sb.append("b").append(i);
            } finally {
                sb.append("f").append(i);
            }
        }
        return sb.toString();
    }

    static String finallyThrows() {
        try {
            try {
                throw new IllegalStateException("first");
            } finally {
                if (log != null) throw new UnsupportedOperationException("second");
            }
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    // Values assigned in try must be visible in catch; types of the same local differ by path.
    static String liveInCatch(int k) {
        Object state = null;
        int step = 0;
        try {
            step = 1;
            state = "started";
            step = 2;
            int z = 10 / k;
            step = 3;
            state = Integer.valueOf(z);
        } catch (ArithmeticException e) {
            return "catch step=" + step + " state=" + state;
        }
        return "ok step=" + step + " state=" + state;
    }

    public static void main(String[] args) {
        System.out.println(finallyReturn() + " " + finallyOverrides() + " " + log);
        for (int m = 0; m <= 3; m++) System.out.print(nested(m) + " ");
        System.out.println();
        for (int m = 0; m <= 2; m++) {
            try {
                rethrow(m);
                System.out.println("rethrow " + m + " none");
            } catch (Exception e) {
                System.out.println("rethrow " + m + " " + e.getClass().getName());
            }
        }
        System.out.println(log);
        for (int m = 0; m <= 3; m++) System.out.print(multi(m) + " ");
        System.out.println();
        System.out.println(loopFinally() + " " + finallyThrows());
        System.out.println(liveInCatch(0) + " | " + liveInCatch(5));
        // Catching Throwable and an exception thrown from a catch block.
        try {
            try {
                Object[] arr = new Object[1];
                arr[2] = null;
            } catch (ArrayIndexOutOfBoundsException e) {
                throw new RuntimeException(e);
            }
        } catch (Throwable t) {
            System.out.println(t.getClass().getName() + " caused by " + t.getCause().getClass().getName());
        }
        // Exception inside a deeply nested call surfaces with the original type.
        try {
            deep(5);
        } catch (IllegalStateException e) {
            System.out.println("deep: " + e.getClass().getName());
        }
    }

    static void deep(int n) {
        if (n == 0) throw new IllegalStateException();
        try {
            deep(n - 1);
        } finally {
            log.setLength(0);
        }
    }
}
