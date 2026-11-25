//@runtime ClassLoaders
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

// Generic signatures through reflection. In dex these live in
// dalvik.annotation.Signature; the translator must turn them back into JVM
// Signature attributes or getGeneric*() degrades to raw types.
public class ReflectGenerics {
    static class Base<K, V extends Number> { }
    interface Mapper<A, B> { B map(A a); }

    static class Impl extends Base<String, Integer> implements Mapper<List<String>, Map<String, ? extends Number>>, Comparable<Impl> {
        List<String> names;
        Map<String, List<Integer>> index;
        int[] plain;
        List<? super Integer> lower;
        List<?>[] arrayOfWild;

        public Map<String, ? extends Number> map(List<String> a) { return null; }
        public int compareTo(Impl o) { return 0; }
        <T extends Comparable<T>> T best(List<? extends T> xs, Comparator<? super T> c) { return null; }
        <E extends Exception> void risky() throws E { }
    }

    static class Generic<T extends CharSequence & Comparable<T>> {
        T value;
        List<T> list;
    }

    static String show(Type t) {
        return t.getTypeName();
    }

    public static void main(String[] args) throws Exception {
        System.out.println("superclass " + show(Impl.class.getGenericSuperclass()));
        ParameterizedType sup = (ParameterizedType) Impl.class.getGenericSuperclass();
        System.out.println("raw " + show(sup.getRawType()) + " args " + Arrays.toString(Arrays.stream(sup.getActualTypeArguments()).map(ReflectGenerics::show).toArray()));
        for (Type t : Impl.class.getGenericInterfaces()) System.out.println("interface " + show(t));
        Field[] fields = Impl.class.getDeclaredFields();
        Arrays.sort(fields, Comparator.comparing(Field::getName));
        for (Field f : fields) {
            if (f.isSynthetic()) continue;
            System.out.println("field " + f.getName() + ": " + show(f.getGenericType()));
        }
        Method best = Impl.class.getDeclaredMethod("best", List.class, Comparator.class);
        System.out.println("best type params " + Arrays.toString(Arrays.stream(best.getTypeParameters()).map(tv -> tv.getName() + " extends " + show(tv.getBounds()[0])).toArray()));
        System.out.println("best return " + show(best.getGenericReturnType()));
        for (Type t : best.getGenericParameterTypes()) System.out.println("best param " + show(t));
        Method map = Impl.class.getDeclaredMethod("map", List.class);
        System.out.println("map " + show(map.getGenericReturnType()) + " <- " + show(map.getGenericParameterTypes()[0]));
        Method risky = Impl.class.getDeclaredMethod("risky");
        System.out.println("risky throws " + show(risky.getGenericExceptionTypes()[0]) + " raw " + risky.getExceptionTypes()[0].getSimpleName());
        TypeVariable<?>[] tps = Base.class.getTypeParameters();
        for (TypeVariable<?> tv : tps) System.out.println("Base param " + tv.getName() + " bounds " + Arrays.toString(Arrays.stream(tv.getBounds()).map(ReflectGenerics::show).toArray()));
        TypeVariable<?> gt = Generic.class.getTypeParameters()[0];
        System.out.println("Generic param " + gt.getName() + " bounds " + Arrays.toString(Arrays.stream(gt.getBounds()).map(ReflectGenerics::show).toArray()));
        System.out.println("Generic.list " + show(Generic.class.getDeclaredField("list").getGenericType()));
        System.out.println("Generic.value " + show(Generic.class.getDeclaredField("value").getGenericType()));
        // The classic "super type token" trick used by Gson/Guice.
        Type token = new TypeToken<Map<String, List<Integer>>>() { }.type;
        System.out.println("token " + show(token));
        System.out.println("anon generic super " + show(new ArrayList<String>() { }.getClass().getGenericSuperclass()));
    }

    static abstract class TypeToken<T> {
        final Type type;
        TypeToken() { type = ((ParameterizedType) getClass().getGenericSuperclass()).getActualTypeArguments()[0]; }
    }
}
