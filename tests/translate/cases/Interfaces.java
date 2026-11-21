// Interfaces with default and static methods (d8 desugars these at
// min-api < 24 into companion classes), diamond defaults resolved with
// X.super.m(), interface constants, and invoke-interface dispatch.
public class Interfaces {
    interface Greeter {
        String PREFIX = "Hello, ";
        String name();
        default String greet() { return PREFIX + name() + suffix(); }
        default String suffix() { return "!"; }
        static Greeter of(final String n) {
            return new Greeter() { public String name() { return n; } };
        }
    }

    interface Loud extends Greeter {
        @Override default String suffix() { return "!!!"; }
        default String shout() { return greet().toUpperCase(); }
    }

    interface Left { default String who() { return "left"; } }
    interface Right { default String who() { return "right"; } }

    static class Both implements Left, Right {
        public String who() { return Left.super.who() + "+" + Right.super.who(); }
    }

    static class Person implements Loud {
        public String name() { return "Ann"; }
    }

    static class Quiet extends Person {
        @Override public String suffix() { return "."; }
        @Override public String greet() { return "(" + name().length() + ")" + super.greet(); }
    }

    interface Counter {
        int next();
        static int sum(Counter c, int n) {
            int s = 0;
            for (int i = 0; i < n; i++) s += c.next();
            return s;
        }
    }

    interface Shape extends Comparable<Shape> {
        double area();
        default int compareTo(Shape o) { return Double.compare(area(), o.area()); }
    }

    public static void main(String[] args) {
        Greeter g = Greeter.of("Bob");
        System.out.println(g.greet() + " " + g.suffix());
        Person p = new Person();
        System.out.println(p.greet() + " " + p.shout());
        Greeter q = new Quiet();
        System.out.println(q.greet().replaceAll("\\(\\d+\\)", "(n)"));
        System.out.println(new Both().who() + " " + Greeter.PREFIX.length());
        int[] state = {0};
        Counter c = new Counter() { public int next() { return ++state[0]; } };
        System.out.println(Counter.sum(c, 10) + " " + state[0]);
        Shape s1 = new Shape() { public double area() { return 2.0; } };
        Shape s2 = new Shape() { public double area() { return 1.0; } };
        java.util.List<Shape> shapes = new java.util.ArrayList<>(java.util.Arrays.asList(s1, s2));
        java.util.Collections.sort(shapes);
        System.out.println(shapes.get(0).area() + " " + s1.compareTo(s2));
        // Interface types in instanceof and as array elements.
        Object[] things = {p, q, g, new Both(), "str"};
        for (Object o : things) {
            System.out.println((o instanceof Greeter) + " " + (o instanceof Loud) + " " + (o instanceof Left) + " " + (o instanceof CharSequence));
        }
        System.out.println(Loud.class.isInterface() + " " + Person.class.getInterfaces()[0].getSimpleName());
        // Default methods from JDK interfaces.
        java.util.List<String> list = new java.util.ArrayList<>(java.util.Arrays.asList("b", "a", "c"));
        list.sort(null);
        System.out.println(list + " " + java.util.Comparator.<String>naturalOrder().reversed().compare("a", "b"));
    }
}
