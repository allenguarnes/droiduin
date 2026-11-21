// instanceof and check-cast on classes, interfaces, arrays and null;
// ClassCastException from failed casts, including array covariance.
public class Casts {
    interface Named { String name(); }
    static class A implements Named { public String name() { return "A"; } }
    static class B extends A { public String name() { return "B"; } }
    static class C { }

    static String classify(Object o) {
        StringBuilder sb = new StringBuilder();
        sb.append(o instanceof A ? "A" : "-");
        sb.append(o instanceof B ? "B" : "-");
        sb.append(o instanceof Named ? "N" : "-");
        sb.append(o instanceof Object[] ? "O[]" : "-");
        sb.append(o instanceof A[] ? "A[]" : "-");
        sb.append(o instanceof int[] ? "i[]" : "-");
        sb.append(o instanceof Cloneable ? "Cl" : "-");
        sb.append(o instanceof java.io.Serializable ? "Se" : "-");
        return sb.toString();
    }

    static String tryCast(Object o) {
        StringBuilder sb = new StringBuilder();
        try { A a = (A) o; sb.append("A:").append(a == null ? "null" : a.name()); } catch (ClassCastException e) { sb.append("cce-A"); }
        sb.append(' ');
        try { Named n = (Named) o; sb.append("N:").append(n == null ? "null" : n.name()); } catch (ClassCastException e) { sb.append("cce-N"); }
        sb.append(' ');
        try { B[] bs = (B[]) o; sb.append("B[]:").append(bs == null ? "null" : String.valueOf(bs.length)); } catch (ClassCastException e) { sb.append("cce-B[]"); }
        sb.append(' ');
        try { long[] ls = (long[]) o; sb.append("l[]:").append(ls == null ? "null" : String.valueOf(ls.length)); } catch (ClassCastException e) { sb.append("cce-l[]"); }
        return sb.toString();
    }

    public static void main(String[] args) {
        Object[] samples = {null, new A(), new B(), new C(), new A[1], new B[2], new Object[0], new int[1], new long[3], "s"};
        for (Object o : samples) {
            String n = o == null ? "null" : o.getClass().getSimpleName();
            System.out.println(n + ": " + classify(o) + " | " + tryCast(o));
        }
        // Casting a String through Object to Integer.
        Object s = "text";
        try {
            Integer i = (Integer) s;
            System.out.println(i);
        } catch (ClassCastException e) {
            System.out.println("cce: " + e.getClass().getName());
        }
        // Cast that only matters for overload selection and for a field type.
        Object o = new B();
        System.out.println(pick(o) + " " + pick((A) o) + " " + pick((Named) o) + " " + pick((B) o));
        // Class.cast and isInstance.
        System.out.println(Named.class.isInstance(o) + " " + A.class.cast(o).name() + " " + Named.class.isAssignableFrom(B.class));
        try {
            C.class.cast(o);
        } catch (ClassCastException e) {
            System.out.println("Class.cast: " + e.getClass().getName());
        }
        // Generic erasure hides a bad cast until use.
        java.util.List<Object> raw = new java.util.ArrayList<>();
        raw.add(1);
        @SuppressWarnings("unchecked") java.util.List<String> strs = (java.util.List<String>) (java.util.List<?>) raw;
        try {
            String first = strs.get(0);
            System.out.println(first);
        } catch (ClassCastException e) {
            System.out.println("erased: " + e.getClass().getName());
        }
        // Numeric casts through boxed types.
        Object num = 42;
        System.out.println(((Number) num).doubleValue() + " " + ((Comparable<Integer>) num).compareTo(41));
    }

    static String pick(Object o) { return "obj"; }
    static String pick(A a) { return "A"; }
    static String pick(Named n) { return "named"; }
    static String pick(B b) { return "B"; }
}
