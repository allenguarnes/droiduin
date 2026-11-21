import java.io.Closeable;
import java.io.IOException;

// Custom checked/unchecked exception hierarchies, causes, suppressed
// exceptions from try-with-resources, and exceptions carrying fields.
public class CustomExceptions {
    static class AppException extends Exception {
        final int code;
        AppException(int code) { this.code = code; }
        AppException(int code, Throwable cause) { super(cause); this.code = code; }
    }

    static class NotFound extends AppException { NotFound() { super(404); } }
    static class Fatal extends RuntimeException { Fatal(Throwable cause) { super(cause); } }

    static class Res implements Closeable {
        final String name;
        final boolean failClose;
        Res(String name, boolean failClose) {
            this.name = name;
            this.failClose = failClose;
            System.out.println("open " + name);
        }
        @Override public void close() throws IOException {
            System.out.println("close " + name);
            if (failClose) throw new IOException();
        }
    }

    static void lookup(int k) throws AppException {
        if (k == 0) throw new NotFound();
        if (k == 1) throw new AppException(500, new IllegalStateException());
        if (k == 2) throw new Fatal(new NotFound());
    }

    static void twr(boolean failBody, boolean failClose) throws IOException {
        try (Res a = new Res("a", false); Res b = new Res("b", failClose)) {
            System.out.println("body " + a.name + b.name);
            if (failBody) throw new IllegalStateException();
        }
    }

    public static void main(String[] args) {
        for (int k = 0; k <= 3; k++) {
            try {
                lookup(k);
                System.out.println(k + ": ok");
            } catch (NotFound e) {
                System.out.println(k + ": NotFound " + e.code + " " + (e instanceof AppException));
            } catch (AppException e) {
                System.out.println(k + ": AppException " + e.code + " cause " + e.getCause().getClass().getSimpleName());
            } catch (Fatal e) {
                System.out.println(k + ": Fatal cause " + e.getCause().getClass().getSimpleName());
            }
        }
        boolean[][] modes = {{false, false}, {true, false}, {false, true}, {true, true}};
        for (boolean[] m : modes) {
            try {
                twr(m[0], m[1]);
                System.out.println("twr ok");
            } catch (Exception e) {
                StringBuilder sb = new StringBuilder("twr threw " + e.getClass().getSimpleName());
                for (Throwable s : e.getSuppressed()) sb.append(" suppressed ").append(s.getClass().getSimpleName());
                System.out.println(sb);
            }
        }
        // Exception with overridden methods and getClass().getName() of nested class.
        Exception custom = new Exception() {
            @Override public String getMessage() { return "anon"; }
        };
        System.out.println(custom.getMessage() + " " + custom.getClass().getSuperclass().getName()
                + " " + new NotFound().getClass().getName());
        // Throwing and catching an Error subclass and a Throwable directly.
        try {
            throw new AssertionError();
        } catch (AssertionError e) {
            System.out.println("assertion: " + e.getClass().getName());
        }
        try {
            throw new Throwable();
        } catch (Throwable t) {
            System.out.println("throwable: " + t.getClass().getName());
        }
        // initCause and getCause chain.
        RuntimeException top = new RuntimeException();
        top.initCause(new IllegalArgumentException(new ArithmeticException()));
        for (Throwable t = top; t != null; t = t.getCause()) System.out.print(t.getClass().getSimpleName() + " ");
        System.out.println();
    }
}
