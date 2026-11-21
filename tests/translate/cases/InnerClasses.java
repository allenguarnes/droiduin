// Inner (this$0), static nested, anonymous and local classes capturing
// locals and parameters, inner-of-inner, private access across nest
// members (javac 8 target: synthetic access$NNN methods), and qualified new.
public class InnerClasses {
    private int secret = 7;
    private static String sSecret = "s";

    private int bump() { return ++secret; }

    class Inner {
        int v = secret * 2;
        class Deeper {
            String show() { return "deeper " + v + " " + secret + " " + InnerClasses.this.secret; }
        }
        int touch() { secret += 100; return bump(); }
    }

    static class Nested {
        private int hidden = 3;
        String read() { return sSecret + hidden; }
    }

    interface Fn { int apply(int x); }

    Fn adder(final int k) {
        final int base = secret;
        return new Fn() {
            int calls;
            public int apply(int x) { calls++; return x + k + base + calls; }
        };
    }

    static Fn localClass(final int factor, final String tag) {
        final long offset = tag.length();
        class Mul implements Fn {
            private final int extra;
            Mul(int extra) { this.extra = extra; }
            public int apply(int x) { return (int) (x * factor + extra + offset); }
            public String toString() { return tag + ":" + factor; }
        }
        Mul m = new Mul(1);
        System.out.println("local " + m + " " + m.apply(2) + " " + new Mul(5).apply(2));
        return m;
    }

    public static void main(String[] args) {
        InnerClasses outer = new InnerClasses();
        InnerClasses.Inner in = outer.new Inner();
        InnerClasses.Inner.Deeper dp = in.new Deeper();
        System.out.println(dp.show());
        System.out.println(in.touch() + " " + outer.secret + " " + dp.show());
        Nested n = new Nested();
        n.hidden++;
        System.out.println(n.read() + " " + n.hidden);
        Fn f = outer.adder(10);
        System.out.println(f.apply(1) + " " + f.apply(1));
        Fn g = localClass(3, "abc");
        System.out.println(g.apply(10));
        // Anonymous classes capturing loop variables (effectively final copies).
        Fn[] fs = new Fn[3];
        for (int i = 0; i < fs.length; i++) {
            final int j = i;
            fs[i] = new Fn() { public int apply(int x) { return x * 10 + j; } };
        }
        StringBuilder sb = new StringBuilder();
        for (Fn fn : fs) sb.append(fn.apply(1)).append(' ');
        System.out.println(sb.toString().trim());
        // Anonymous subclass of a class with a constructor argument and an initializer.
        Object o = new java.util.ArrayList<String>(4) {
            { add("init"); add("block"); }
            @Override public String toString() { return "anon" + super.toString(); }
        };
        System.out.println(o);
        // Captured mutable state via a one-element array.
        final int[] counter = {0};
        Runnable r = new Runnable() { public void run() { counter[0] += 5; } };
        r.run();
        r.run();
        System.out.println("counter " + counter[0]);
        // Class naming of nested classes.
        System.out.println(Inner.class.getName() + " " + Inner.Deeper.class.getName() + " " + Nested.class.getSimpleName()
                + " " + fs[0].getClass().getName() + " " + g.getClass().getName());
    }
}
