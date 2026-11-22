// Skip-level constructor calls (see SkippedInit) from classes2.dex on classes of classes.dex:
// the bypass constructors go on the classes in classes.dex.
//@retarget SkippedInitMultidex$Make SkippedInitMultidex$Leaf SkippedInitMultidex$Base
//@retarget SkippedInitMultidex$SkipMid SkippedInitMultidex$Mid SkippedInitMultidex$Base
//@classes2 SkippedInitMultidex$Make SkippedInitMultidex$SkipMid
public class SkippedInitMultidex {
    static class Base {
        int b = 1;

        Base(int x) {
            b = x;
            System.out.println("Base(int) " + x);
        }
    }

    static class Mid extends Base {
        int m = 2;

        Mid(int x) {
            super(x);
            m = x;
            System.out.println("Mid(int)");
        }
    }

    static class Leaf extends Mid {
        int l = 3;

        Leaf(int x) {
            super(x);
            l = x;
            System.out.println("Leaf(int)");
        }

        public String toString() {
            return "b=" + b + " m=" + m + " l=" + l;
        }
    }

    /** After patching: new Leaf initialized by Base.<init>(int). */
    static class Make {
        static Leaf leaf(int x) {
            return new Leaf(x);
        }
    }

    /** After patching: calls Base.<init>(int), skipping Mid. */
    static class SkipMid extends Mid {
        SkipMid(int x) {
            super(x);
            System.out.println("SkipMid b=" + b + " m=" + m);
        }
    }

    public static void main(String[] args) {
        System.out.println("plain: " + new Leaf(4));
        System.out.println("skipped Leaf: " + Make.leaf(5));
        new SkipMid(6);
    }
}
