// Skip-level constructor calls (see SkippedInit) into classes translated before: loaded/
// stands in for an app's install-time jar (//@installed), the rest for dex the app loads at
// runtime (Facebook's secondary dex). Those classes can't get constructors any more:
// - a new instance of one, initialized by an ancestor's constructor, is created through
//   droiduin.runtime.AncestorInit (Facebook: `new X.004V` with its superclass's
//   constructor(int));
// - a subclass of one without constructors (R8 removed them) calls past it; the installed
//   jar gave such classes bypasses to their nearest ancestor's constructors (Facebook:
//   8,000 subclasses of the constructor-less DataClassSuper call Object's).
//@installed loaded/Base loaded/Mid loaded/Leaf loaded/Bare loaded/BareMid
//@noinit loaded/Bare loaded/BareMid
//@runtime AncestorInit droiduin/Internal
//@retarget SkippedInitLoaded$Make loaded/Leaf loaded/Base
//@retarget SkippedInitLoaded$Plain loaded/Mid java/lang/Object
//@retarget SkippedInitLoaded$Named loaded/Bare java/lang/Object
//@retarget SkippedInitLoaded$Deep loaded/BareMid loaded/Base
import loaded.Bare;
import loaded.BareMid;
import loaded.Leaf;
import loaded.Mid;

public class SkippedInitLoaded {
    /** After patching: new Mid initialized by Object.<init>(), nothing of Base or Mid. */
    static class Plain {
        static Mid mid() {
            return new Mid();
        }
    }

    /** After patching: new Leaf initialized by Base.<init>(int) only. */
    static class Make {
        static Leaf leaf(int x) {
            return new Leaf(x);
        }
    }

    /** After patching: calls Object.<init>() past Bare, which has no constructor. */
    static class Named extends Bare {
        int n = 5;

        Named() {
            super();
            System.out.println("Named() n=" + n);
        }

        @Override
        public String name() {
            return "named";
        }
    }

    /** After patching: calls Base.<init>(int) past BareMid, which has no constructor. */
    static class Deep extends BareMid {
        Deep(int x) {
            super();
            System.out.println("Deep(int) b=" + b);
        }
    }

    public static void main(String[] args) {
        System.out.println("plain: " + new Leaf(4));
        System.out.println("skipped Leaf: " + Make.leaf(5));
        System.out.println("skipped Mid: " + Plain.mid());
        try {
            Make.leaf(-1);
        } catch (IllegalArgumentException e) {
            System.out.println("Base threw " + e.getMessage());
        }
        System.out.println("past Bare: " + new Named());
        System.out.println("past BareMid: " + new Deep(3));
    }
}
