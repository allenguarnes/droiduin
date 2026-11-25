//@runtime ClassLoaders
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;

// Runtime annotations with every element kind, plus the class metadata dex
// keeps as system annotations: inner-class flags and names, enclosing
// method/class, member classes, throws clauses, and modifiers.
public class ReflectAnnotations {
    enum Level { LOW, HIGH }

    @Retention(RetentionPolicy.RUNTIME)
    @interface Nested { String value(); }

    @Retention(RetentionPolicy.RUNTIME)
    @Inherited
    @Target({ElementType.TYPE, ElementType.METHOD, ElementType.FIELD, ElementType.PARAMETER, ElementType.CONSTRUCTOR})
    @interface Info {
        int number() default 7;
        long big() default 1L << 40;
        String text() default "dflt";
        Class<?> type() default Object.class;
        Level level() default Level.LOW;
        int[] ints() default {};
        String[] tags() default {"a", "b"};
        Nested nested() default @Nested("inner");
        boolean flag() default false;
        char ch() default 'z';
        double ratio() default 0.5;
        byte by() default 1;
        short sh() default 2;
        float fl() default 1.5f;
    }

    @Retention(RetentionPolicy.CLASS)
    @interface ClassOnly { }

    @Retention(RetentionPolicy.SOURCE)
    @interface SourceOnly { }

    @Info(number = 42, text = "type", type = String[].class, level = Level.HIGH, ints = {1, 2, 3}, tags = {}, nested = @Nested("n"), flag = true, ch = 'q', ratio = -2.25, by = -1, sh = 300, fl = Float.NaN)
    @ClassOnly
    @SourceOnly
    static class Annotated {
        @Info(text = "field") @Deprecated public static final int CONST = 1;
        @Info protected transient volatile long counter;

        @Info(text = "ctor") Annotated(@Info(number = 1) int a, String b) { }

        @Info(text = "method", type = int.class)
        public synchronized String work(@Info(text = "p0") String x, int y, @Info(text = "p2") @Deprecated Object z) throws java.io.IOException, InterruptedException {
            return x;
        }

        private static native void nat();
        abstract static class Abs { abstract void m(); }
    }

    static class Sub extends Annotated {
        Sub() { super(0, ""); }
    }

    static String info(Info i) {
        if (i == null) return "none";
        return "number=" + i.number() + " big=" + i.big() + " text=" + i.text() + " type=" + i.type().getSimpleName() + " level=" + i.level()
                + " ints=" + Arrays.toString(i.ints()) + " tags=" + Arrays.toString(i.tags()) + " nested=" + i.nested().value()
                + " flag=" + i.flag() + " ch=" + i.ch() + " ratio=" + i.ratio() + " by=" + i.by() + " sh=" + i.sh() + " fl=" + i.fl();
    }

    public static void main(String[] args) throws Exception {
        Class<Annotated> c = Annotated.class;
        System.out.println("class " + info(c.getAnnotation(Info.class)));
        System.out.println("class-only visible " + (c.getAnnotation(ClassOnly.class) != null) + ", count " + c.getDeclaredAnnotations().length);
        System.out.println("inherited " + info(Sub.class.getAnnotation(Info.class)) + " declared " + Sub.class.getDeclaredAnnotations().length);
        Field f = c.getDeclaredField("CONST");
        System.out.println("field " + info(f.getAnnotation(Info.class)) + " deprecated " + f.isAnnotationPresent(Deprecated.class) + " mods " + Modifier.toString(f.getModifiers()));
        Field counter = c.getDeclaredField("counter");
        System.out.println("counter " + info(counter.getAnnotation(Info.class)) + " mods " + Modifier.toString(counter.getModifiers()));
        Method m = c.getDeclaredMethod("work", String.class, int.class, Object.class);
        System.out.println("method " + info(m.getAnnotation(Info.class)) + " mods " + Modifier.toString(m.getModifiers()));
        System.out.println("throws " + Arrays.toString(Arrays.stream(m.getExceptionTypes()).map(Class::getName).toArray()));
        java.lang.annotation.Annotation[][] pa = m.getParameterAnnotations();
        for (int i = 0; i < pa.length; i++) {
            StringBuilder sb = new StringBuilder("param " + i + ":");
            for (java.lang.annotation.Annotation a : pa[i]) sb.append(' ').append(a.annotationType().getSimpleName()).append(a instanceof Info ? "(" + ((Info) a).text() + ")" : "");
            System.out.println(sb);
        }
        Constructor<Annotated> ctor = c.getDeclaredConstructor(int.class, String.class);
        System.out.println("ctor " + ctor.getAnnotation(Info.class).text() + " param0 " + ((Info) ctor.getParameterAnnotations()[0][0]).number());
        System.out.println("native mods " + Modifier.toString(c.getDeclaredMethod("nat").getModifiers()));
        // Inner-class metadata (InnerClasses / EnclosingMethod attributes).
        Runnable anon = new Runnable() { public void run() { } };
        class Local { }
        System.out.println("anon: simple='" + anon.getClass().getSimpleName() + "' anonymous " + anon.getClass().isAnonymousClass()
                + " enclosing " + anon.getClass().getEnclosingClass().getSimpleName() + " method " + anon.getClass().getEnclosingMethod().getName()
                + " declaring " + anon.getClass().getDeclaringClass());
        System.out.println("local: simple=" + Local.class.getSimpleName() + " local " + Local.class.isLocalClass() + " member " + Local.class.isMemberClass()
                + " method " + Local.class.getEnclosingMethod().getName());
        System.out.println("member: " + Annotated.Abs.class.getSimpleName() + " member " + Annotated.Abs.class.isMemberClass()
                + " declaring " + Annotated.Abs.class.getDeclaringClass().getSimpleName() + " mods " + Modifier.toString(Annotated.Abs.class.getModifiers()));
        Class<?>[] members = c.getDeclaredClasses();
        Arrays.sort(members, java.util.Comparator.comparing(Class::getName));
        System.out.println("declared classes " + Arrays.toString(Arrays.stream(members).map(Class::getSimpleName).toArray()));
        System.out.println("enum " + Level.class.isEnum() + " " + Modifier.toString(Level.class.getModifiers()) + " annotation " + Info.class.isAnnotation()
                + " " + Modifier.toString(Info.class.getModifiers()));
        System.out.println("Info.text default " + Info.class.getDeclaredMethod("text").getDefaultValue() + ", nested default " + ((Nested) Info.class.getDeclaredMethod("nested").getDefaultValue()).value());
        Info proxy = c.getAnnotation(Info.class);
        System.out.println("annotationType " + proxy.annotationType().getSimpleName() + " equals self " + proxy.equals(c.getAnnotation(Info.class)));
    }
}
