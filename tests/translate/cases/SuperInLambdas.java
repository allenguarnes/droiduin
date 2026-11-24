import java.util.function.Supplier;

// Super calls and private calls reached from lambdas, method references and nested
// classes: javac puts them in synthetic methods of the outer class, which desugaring calls
// through accessors (static ones take the outer instance as a parameter).
public class SuperInLambdas {
    interface Named {
        default String name() { return "Named"; }
    }

    static class Base {
        String who() { return "Base"; }
    }

    static class Sub extends Base implements Named {
        @Override String who() { return "Sub"; }
        @Override public String name() { return "Sub.name"; }
        private String secret() { return "secret:" + who(); }

        Supplier<String> superWho() { return super::who; }
        Supplier<String> superWhoLambda() { return () -> "L>" + super.who(); }
        Supplier<String> superName() { return Named.super::name; }
        Supplier<String> superNameLambda() { return () -> "L>" + Named.super.name(); }
        Supplier<String> secretRef() { return this::secret; }

        class Inner {
            String peek() { return secret() + "/" + Sub.super.who(); }
        }

        Supplier<String> nested() {
            return () -> {
                Supplier<String> s = () -> super.who() + "+" + Named.super.name();
                return s.get();
            };
        }
    }

    static String secretOf(Sub s) { return s.secret(); }

    public static void main(String[] args) {
        Sub s = new Sub();
        System.out.println(s.superWho().get());
        System.out.println(s.superWhoLambda().get());
        System.out.println(s.superName().get());
        System.out.println(s.superNameLambda().get());
        System.out.println(s.secretRef().get());
        System.out.println(s.new Inner().peek());
        System.out.println(s.nested().get());
        System.out.println(secretOf(s));
    }
}
