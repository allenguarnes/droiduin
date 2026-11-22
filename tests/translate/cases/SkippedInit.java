// Constructor calls that skip levels, as R8 emits them: an ancestor's constructor on a new
// instance, or on `this` past the direct superclass. ART runs only the called constructor:
// no body or field initializer of the classes skipped.
//@retarget SkippedInit$Make SkippedInit$Wh java/lang/Object
//@retarget SkippedInit$Make SkippedInit$Leaf SkippedInit$Base
//@retarget SkippedInit$SkipMid SkippedInit$Mid SkippedInit$Base
//@retarget SkippedInit$SkipTwo SkippedInit$Leaf SkippedInit$Base
public class SkippedInit {
    static class Wh {
        Object o = "initializer ran";

        Wh() {
            System.out.println("Wh()");
        }
    }

    static class Base {
        int b = 1;

        Base() {
            System.out.println("Base()");
        }

        Base(int x) {
            b = x;
            System.out.println("Base(int) " + x);
        }
    }

    static class Mid extends Base {
        int m = 2;

        Mid() {
            System.out.println("Mid()");
        }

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

    /** After patching: new Wh initialized by Object.<init>; new Leaf by Base.<init>(int). */
    static class Make {
        static Wh wh() {
            return new Wh();
        }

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

    /** After patching: calls Base.<init>(int), skipping Leaf and Mid. */
    static class SkipTwo extends Leaf {
        SkipTwo(int x) {
            super(x);
            System.out.println("SkipTwo " + this);
        }
    }

    public static void main(String[] args) {
        System.out.println("plain: " + new Leaf(4) + " " + new Wh().o);
        Wh wh = Make.wh();
        System.out.println("skipped Wh: o=" + wh.o);
        System.out.println("skipped Leaf: " + Make.leaf(5));
        new SkipMid(6);
        new SkipTwo(7);
    }
}
