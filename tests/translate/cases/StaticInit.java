// Class initialization order: <clinit> runs lazily on first active use,
// compile-time constants do not trigger it, superclass first, interface
// fields, instance initializer blocks and field initializers in source
// order, and an exception in <clinit> (ExceptionInInitializerError, then
// NoClassDefFoundError).
public class StaticInit {
    static StringBuilder log = new StringBuilder();
    static void log(String s) { log.append(s).append(' '); }

    static class Parent {
        static int P = init("Parent.P");
        static { log("Parent.clinit"); }
        int pf = initI("Parent.pf");
        { log("Parent.init-block"); }
        Parent() { log("Parent()"); hook(); }
        void hook() { log("Parent.hook"); }
    }

    static class Child extends Parent {
        static final int CONST = 42; // compile-time constant: no init
        static final Integer BOXED = init("Child.BOXED");
        static int C = init("Child.C");
        static { log("Child.clinit"); }
        int cf = initI("Child.cf");
        String s = "set";
        { log("Child.init-block"); }
        Child() { super(); log("Child() s=" + s); }
        @Override void hook() { log("Child.hook s=" + s + " cf=" + cf); }
    }

    static class Lazy {
        static { log("Lazy.clinit"); }
        static void touch() { log("Lazy.touch"); }
    }

    static class Broken {
        static int value = compute();
        static int compute() {
            log("Broken.compute");
            if (log != null) throw new IllegalStateException();
            return 1;
        }
    }

    static class Holder {
        static final Holder INSTANCE = new Holder();
        static int counter = 5; // assigned after INSTANCE's constructor ran
        final int seen;
        Holder() { seen = counter; counter++; }
    }

    static int init(String s) { log(s); return s.length(); }
    static int initI(String s) { log(s); return s.length(); }

    public static void main(String[] args) {
        log("main");
        System.out.println(Child.CONST + " -> " + log);
        log.setLength(0);
        Lazy[] arr = new Lazy[2]; // array creation does not initialize
        System.out.println("array " + arr.length + " -> " + log);
        log.setLength(0);
        Class<?> k = Lazy.class; // class literal does not initialize
        System.out.println(k.getSimpleName() + " -> " + log);
        log.setLength(0);
        Lazy.touch();
        Lazy.touch();
        System.out.println(log);
        log.setLength(0);
        System.out.println("C=" + Child.C);
        System.out.println(log);
        log.setLength(0);
        new Child();
        System.out.println(log);
        log.setLength(0);
        new Child();
        System.out.println(log);
        log.setLength(0);
        try {
            System.out.println(Broken.value);
        } catch (ExceptionInInitializerError e) {
            System.out.println("first: " + e.getClass().getName() + " cause " + e.getCause().getClass().getName());
        }
        try {
            System.out.println(Broken.value);
        } catch (NoClassDefFoundError e) {
            System.out.println("second: " + e.getClass().getName());
        }
        System.out.println(log);
        System.out.println("holder seen " + Holder.INSTANCE.seen + " counter " + Holder.counter);
    }
}
