// invoke-super of a superclass's final method on another object than `this`, as R8 leaves
// Google Maps' ajhb.r after inlining (`check-cast Lajhc;` then `invoke-super {v4, v3},
// Lajhc;.c`). ART runs the superclass's method on that object; the translated call must not
// cast it to the current class. javac never emits it: Retarget makes `super.label()` in
// Sub.of take its receiver from local 1 (`o`).
//@retarget SuperOnOther$Sub SuperOnOther$Base label receiver
public class SuperOnOther {
    static class Base {
        final String name;
        int calls;

        Base(String name) {
            this.name = name;
        }

        public final String label() {
            calls++;
            return "label of " + name;
        }
    }

    static class Other extends Base {
        Other(String name) {
            super(name);
        }
    }

    static class Sub extends Base {
        Sub(String name) {
            super(name);
        }

        String of(Object o) {
            if (o instanceof Base) {
                return super.label();
            }
            return "not a Base: " + o;
        }
    }

    public static void main(String[] args) {
        Sub s = new Sub("s");
        Base b = new Base("b");
        Other o = new Other("o");
        System.out.println(s.of(b));
        System.out.println(s.of(o));
        System.out.println(s.of(s));
        System.out.println(s.of("x"));
        System.out.println(s.calls + " " + b.calls + " " + o.calls);
    }
}
