// Static fields with constant initializers. d8 moves these into the class's
// static values and drops the <clinit> stores: always for the final ones, and
// with --d8-release for the non-final ones too. The translator turns them into
// ConstantValue attributes, which the JVM applies to any static field.
public class StaticValues {
    static boolean z = true;
    static byte b = -7;
    static char c = 'q';
    static short s = 300;
    static int i = 123456;
    static long j = 1L << 40;
    static float f = 1.5f;
    static double d = -2.25;
    static String str = "non-final";
    static Object nothing = null;
    static int zero = 0;
    static final String CONST = "final";
    static final int NEG = -1;
    static String unicode = "é\u0000😀";

    public static void main(String[] args) {
        System.out.println(z + " " + b + " " + c + " " + s + " " + i + " " + j + " " + f + " " + d);
        System.out.println(str + " " + nothing + " " + zero + " " + CONST + " " + NEG + " " + unicode.length());
        i++;
        str = "changed";
        System.out.println(i + " " + str);
    }
}
