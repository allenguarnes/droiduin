// Instance and static fields of every type: default values, iget/iput and
// sget/sput variants (-boolean, -byte, -char, -short, -wide, -object),
// compound assignments, volatile/final, and field access on other objects.
public class Fields {
    static boolean sz; static byte sb; static char sc; static short ss; static int si; static long sl; static float sf; static double sd; static Object so; static int[] sa;
    boolean z; byte b; char c; short s; int i; long l; float f; double d; Object o; String str; long[] la;
    volatile long vl;
    final int fin;
    static final long SFIN;
    static { SFIN = System.nanoTime() > 0 ? 77L : 0L; }

    Fields() { fin = 5; }
    Fields(int k) { this(); i = k; }

    static String statics() {
        return sz + " " + sb + " " + (int) sc + " " + ss + " " + si + " " + sl + " " + sf + " " + sd + " " + so + " " + sa;
    }

    String instance() {
        return z + " " + b + " " + (int) c + " " + s + " " + i + " " + l + " " + f + " " + d + " " + o + " " + str + " " + la + " " + vl + " " + fin;
    }

    public static void main(String[] args) {
        System.out.println(statics());
        Fields x = new Fields();
        System.out.println(x.instance());
        sz = true; sb = -5; sc = 'C'; ss = -300; si = 1 << 30; sl = -(1L << 60); sf = 0.75f; sd = 1e-10; so = "obj"; sa = new int[] {3};
        System.out.println(statics().replace("[I@", "arr@").replaceAll("arr@\\p{XDigit}+", "arr"));
        x.z = true; x.b = 100; x.c = 'ሴ'; x.s = 30000; x.i = -7; x.l = Long.MIN_VALUE; x.f = -0f; x.d = Double.MAX_VALUE; x.o = 'o'; x.str = "s"; x.la = new long[] {1, 2}; x.vl = 9;
        System.out.println(x.instance().replaceAll("\\[J@\\p{XDigit}+", "longs"));
        // Compound assignments on fields of each type.
        x.b += 100; x.c += 1; x.s *= 2; x.i <<= 3; x.l -= 1; x.f += 1.5f; x.d /= 2; x.z &= false; x.vl++; x.la[1] += 40;
        sb *= 3; sc -= 1; ss >>= 2; si++; sl ^= -1L; sf /= 0; sd *= -1; sz ^= true;
        System.out.println(x.b + " " + (int) x.c + " " + x.s + " " + x.i + " " + x.l + " " + x.f + " " + x.d + " " + x.z + " " + x.vl + " " + x.la[1]);
        System.out.println(sb + " " + (int) sc + " " + ss + " " + si + " " + sl + " " + sf + " " + sd + " " + sz);
        // Fields on another instance and through a chain.
        Fields y = new Fields(11);
        y.o = x;
        ((Fields) y.o).i = 123;
        System.out.println(y.i + " " + x.i + " " + y.fin + " " + SFIN);
        Fields[] arr = {x, y, new Fields(3)};
        long total = 0;
        for (Fields e : arr) total += e.i + e.l / 2;
        System.out.println("total " + total);
        // Post/pre increments of fields used as values.
        int before = x.i++;
        int after = ++x.i;
        long lb = sl++;
        System.out.println(before + " " + after + " " + x.i + " " + lb + " " + sl);
        // Same-named field in a subclass (hiding) and static access via instance.
        Sub sub = new Sub();
        System.out.println(sub.i + " " + ((Fields) sub).i + " " + sub.si);
    }

    static class Sub extends Fields {
        String i = "hidden";
    }
}
