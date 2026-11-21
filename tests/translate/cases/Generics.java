import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

// Generics after erasure: bridge methods (Comparable.compareTo, covariant
// returns, generic interface implementations), checkcasts inserted by
// javac, bounded type variables, and raw-type calls that go through bridges.
public class Generics {
    static class Box<T> {
        T value;
        Box(T value) { this.value = value; }
        T get() { return value; }
        void set(T v) { value = v; }
    }

    static class IntBox extends Box<Integer> {
        IntBox(int v) { super(v); }
        @Override Integer get() { return super.get() + 1000; } // bridge: Object get()
        @Override void set(Integer v) { super.set(v * 2); }    // bridge: set(Object)
    }

    static class Version implements Comparable<Version> {
        final int major, minor;
        Version(int major, int minor) { this.major = major; this.minor = minor; }
        public int compareTo(Version o) { return major != o.major ? Integer.compare(major, o.major) : Integer.compare(minor, o.minor); }
        public String toString() { return major + "." + minor; }
    }

    interface Source<T> { T next(); }
    static class Ints implements Source<Integer> {
        int n;
        public Integer next() { return n++; }
    }

    static abstract class Node implements Cloneable {
        abstract Node copy();
    }
    static class Leaf extends Node {
        final String label;
        Leaf(String label) { this.label = label; }
        @Override Leaf copy() { return new Leaf(label + "'"); } // covariant return bridge
    }

    static <T extends Comparable<? super T>> T max(List<? extends T> xs) {
        T best = null;
        for (T x : xs) if (best == null || x.compareTo(best) > 0) best = x;
        return best;
    }

    static <K, V extends Number> double sum(java.util.Map<K, V> m) {
        double s = 0;
        for (V v : m.values()) s += v.doubleValue();
        return s;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    public static void main(String[] args) {
        IntBox ib = new IntBox(1);
        Box<Integer> asBox = ib;
        Box raw = ib;
        asBox.set(5);
        System.out.println(ib.get() + " " + asBox.get() + " " + raw.get());
        try {
            raw.set("string"); // bridge set(Object) casts to Integer
        } catch (ClassCastException e) {
            System.out.println("bridge cast: " + e.getClass().getName());
        }
        List<Version> vs = new ArrayList<>();
        vs.add(new Version(1, 10));
        vs.add(new Version(2, 0));
        vs.add(new Version(1, 2));
        System.out.println(max(vs) + " " + java.util.Collections.min(vs));
        Comparable rawCmp = new Version(1, 0);
        try {
            rawCmp.compareTo("not a version");
        } catch (ClassCastException e) {
            System.out.println("compareTo bridge: " + e.getClass().getName());
        }
        vs.sort(Comparator.naturalOrder());
        System.out.println(vs);
        Source<Integer> src = new Ints();
        Source rawSrc = src;
        int a = src.next();
        Object b = rawSrc.next();
        System.out.println(a + " " + b + " " + b.getClass().getSimpleName());
        Node n = new Leaf("x");
        System.out.println(((Leaf) n.copy()).label + " " + new Leaf("y").copy().label);
        long bridges = 0;
        for (java.lang.reflect.Method m : IntBox.class.getDeclaredMethods()) if (m.isBridge()) bridges++;
        System.out.println("IntBox bridges " + bridges);
        java.util.Map<String, Number> m = new java.util.TreeMap<>();
        m.put("a", 1);
        m.put("b", 2.5);
        m.put("c", 3L);
        System.out.println(sum(m));
        // Generic arrays and wildcard captures.
        List<? extends Number> nums = java.util.Arrays.asList(1, 2.0, 3L);
        Number first = nums.get(0);
        System.out.println(first + " " + nums.size());
        Box<List<String>> nested = new Box<>(new ArrayList<>());
        nested.get().add("deep");
        String deep = nested.get().get(0);
        System.out.println(deep.length() + deep);
        Box<int[]> arrBox = new Box<>(new int[] {4, 5});
        System.out.println(arrBox.get()[1]);
    }
}
