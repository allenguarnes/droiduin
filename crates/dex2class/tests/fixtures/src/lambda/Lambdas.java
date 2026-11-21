import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.function.Function;
import java.util.function.Supplier;

public class Lambdas {
    int base = 3;

    static int twice(int x) { return 2 * x; }

    Function<Integer, Integer> adder(int n) { return x -> x + n + base; }

    static Supplier<String> hello() { return () -> "hi"; }

    static Function<Integer, Integer> ref() { return Lambdas::twice; }

    static String concat(String a, int b) { return a + b + 'c'; }

    static int polymorphic() throws Throwable {
        MethodHandle h = MethodHandles.lookup().findStatic(
                Lambdas.class, "twice", MethodType.methodType(int.class, int.class));
        return (int) h.invokeExact(21);
    }
}
