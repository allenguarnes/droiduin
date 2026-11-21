import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// Boxing/unboxing: the Integer/Long/Short/Byte/Character caches seen through
// ==, unboxing null (NPE), compound ops on boxed values, boxing in
// collections, and equals across box types.
public class Autoboxing {
    public static void main(String[] args) {
        // Only cache-range identity is specified (JLS 5.1.7); d8 may merge equal boxes outside it.
        Integer a = 127, b = 127, c = 128, d = 128;
        System.out.println((a == b) + " " + c.equals(d) + " " + (c.intValue() == d));
        Integer e = -128, f = -128, g = -129, h = -129;
        System.out.println((e == f));
        Long la = 127L, lb = 127L, lc = 128L, ld = 128L;
        System.out.println((la == lb) + " " + la.equals(127) + " " + la.equals(127L));
        Character ca = 'a', cb = 'a', cc = '\u0080', cd = '\u0080';
        System.out.println((ca == cb));
        Short sa = 100, sb = 100;
        Byte ba = -1, bb = -1;
        Boolean t1 = true, t2 = Boolean.valueOf("true");
        System.out.println((sa == sb) + " " + (ba == bb) + " " + (t1 == t2) + " " + (Integer.valueOf(1000) == Integer.valueOf(1000)));
        Integer n = null;
        try {
            int x = n;
            System.out.println(x);
        } catch (NullPointerException ex) {
            System.out.println("unbox null: " + ex.getClass().getName());
        }
        try {
            if (n > 0) System.out.println("pos");
        } catch (NullPointerException ex) {
            System.out.println("compare null: " + ex.getClass().getName());
        }
        Integer counter = 0;
        for (int i = 0; i < 5; i++) counter++;
        counter += 10;
        counter = counter * 2;
        System.out.println("counter " + counter);
        Double dd = 1.5;
        dd += 1;
        Float ff = 2f;
        ff *= ff;
        Character ch = 'x';
        ch++;
        Long lsum = 0L;
        for (long i = 0; i < 4; i++) lsum += i;
        System.out.println(dd + " " + ff + " " + ch + " " + lsum);
        List<Integer> list = new ArrayList<>();
        for (int i = 0; i < 5; i++) list.add(i * 100);
        list.remove(Integer.valueOf(200)); // remove(Object)
        list.remove(0);                    // remove(int index)
        System.out.println(list + " " + list.contains(300) + " " + list.indexOf(400));
        Map<Character, Integer> freq = new HashMap<>();
        for (char k : "mississippi".toCharArray()) freq.merge(k, 1, Integer::sum);
        System.out.println(new java.util.TreeMap<>(freq));
        // Ternary mixing boxed and primitive: result unboxes.
        Integer big = 1000;
        boolean flag = args.length == 0;
        Object r1 = flag ? big : 1.5;  // binary numeric promotion: Double
        Object r2 = flag ? (Object) big : 1.5;
        System.out.println(r1 + " " + r1.getClass().getSimpleName() + " " + r2.getClass().getSimpleName());
        // Equals across types.
        System.out.println(Integer.valueOf(1).equals(1L) + " " + Long.valueOf(1).equals(1L) + " " + new Integer(5).equals(5) + " " + (new Integer(5) == Integer.valueOf(5)));
        // Overload selection between boxed and primitive.
        System.out.println(which(1) + " " + which(Integer.valueOf(1)) + " " + which(1L) + " " + which('c'));
        System.out.println(Integer.valueOf(-1).hashCode() + " " + Long.valueOf(-1L).hashCode() + " " + Double.valueOf(1.0).hashCode() + " " + Character.valueOf('A').hashCode() + " " + Boolean.TRUE.hashCode());
    }

    static String which(int x) { return "int"; }
    static String which(Integer x) { return "Integer"; }
    static String which(Object x) { return "Object:" + x.getClass().getSimpleName(); }
}
