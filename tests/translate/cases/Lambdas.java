import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.IntBinaryOperator;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

// Lambdas and method references of every kind: non-capturing, capturing
// locals and `this`, static/bound/unbound/constructor/array-constructor
// references, primitive functional interfaces, and streams. d8 desugars
// these at min-api < 26; with --min-api 26 they stay invoke-custom.
public class Lambdas {
    private final String tag = "T";

    static int twice(int x) { return 2 * x; }
    String tagged(String s) { return tag + s; }

    interface TriFn<A, B, C, R> { R apply(A a, B b, C c); }
    interface Calc { long calc(long a, double b, int c); }

    Supplier<String> capturesThis() { return () -> tag + tag; }
    Function<String, String> boundThis() { return this::tagged; }

    public static void main(String[] args) {
        Runnable r = () -> System.out.println("run");
        r.run();
        int base = 10;
        long wide = 1L << 40;
        double dbl = 0.5;
        Function<Integer, Integer> add = x -> x + base;
        IntBinaryOperator mul = (a, b) -> a * b;
        ToIntFunction<String> len = String::length;
        Function<Integer, Integer> tw = Lambdas::twice;
        Supplier<List<String>> ctor = ArrayList::new;
        IntFunction<int[]> arrCtor = int[]::new;
        Function<String, Integer> parse = Integer::parseInt;
        BiFunction<String, String, Boolean> eq = String::equalsIgnoreCase;
        String prefix = "pre-";
        Function<String, String> bound = prefix::concat;
        UnaryOperator<String> upper = String::toUpperCase;
        Calc calc = (a, b, c) -> a + (long) (b * c) + wide + (long) dbl;
        TriFn<Integer, Long, Character, String> tri = (a, b, c) -> a + ":" + b + ":" + c;
        System.out.println(add.apply(5) + " " + mul.applyAsInt(6, 7) + " " + len.applyAsInt("hello") + " " + tw.apply(21));
        List<String> made = ctor.get();
        made.add("x");
        System.out.println(made + " " + arrCtor.apply(3).length + " " + parse.apply("-12") + " " + eq.apply("Ab", "aB"));
        System.out.println(bound.apply("fix") + " " + upper.apply("up") + " " + calc.calc(1, 2.5, 4) + " " + tri.apply(1, 2L, 'c'));
        Lambdas self = new Lambdas();
        System.out.println(self.capturesThis().get() + " " + self.boundThis().apply("!"));
        // Composition and default methods on functional interfaces.
        Function<Integer, Integer> comp = add.andThen(tw).compose(x -> x - 1);
        System.out.println(comp.apply(3) + " " + Function.<String>identity().apply("id"));
        // Comparators built from method references.
        List<String> words = new ArrayList<>(Arrays.asList("pear", "fig", "banana", "kiwi", "apple"));
        words.sort(Comparator.comparing(String::length).thenComparing(Comparator.reverseOrder()));
        System.out.println(words);
        // Streams with boxed and primitive stages.
        System.out.println(IntStream.rangeClosed(1, 10).filter(i -> i % 2 == 1).map(i -> i * i).sum());
        System.out.println(words.stream().map(String::toUpperCase).filter(w -> w.length() > 3).collect(Collectors.joining(",", "[", "]")));
        java.util.Map<Integer, Long> groups = words.stream().collect(Collectors.groupingBy(String::length, java.util.TreeMap::new, Collectors.counting()));
        System.out.println(groups);
        // Lambdas capturing loop variables, stored and invoked later.
        List<Supplier<Integer>> sups = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            final int j = i;
            sups.add(() -> j * j + base);
        }
        StringBuilder sb = new StringBuilder();
        for (Supplier<Integer> s : sups) sb.append(s.get()).append(' ');
        System.out.println(sb.toString().trim());
        // Recursive lambda via a holder, and a lambda returning a lambda.
        @SuppressWarnings("unchecked") Function<Integer, Integer>[] fact = new Function[1];
        fact[0] = n -> n <= 1 ? 1 : n * fact[0].apply(n - 1);
        Function<Integer, Function<Integer, Integer>> curried = a -> b -> a * 100 + b;
        System.out.println(fact[0].apply(10) + " " + curried.apply(3).apply(4));
        // Method reference on a null receiver throws at creation time.
        String nothing = args.length > 100 ? "x" : null;
        try {
            Supplier<Integer> bad = nothing::length;
            System.out.println("created " + (bad != null));
        } catch (NullPointerException e) {
            System.out.println("null bound ref: " + e.getClass().getName());
        }
        // Functional interfaces are interfaces; lambda objects are not the target class.
        System.out.println((r instanceof Runnable) + " " + Runnable.class.isInstance(add));
    }
}
