package droiduin.runtime;

/**
 * Keeps the stand-in classes out of an app's sight. Where an app creates certain JDK classes
 * the translator creates a subclass of this package instead ({@link ArrayList}, {@link File},
 * {@link SimpleDateFormat}, {@link ZipFile}, {@link ZipInputStream}), which behaves as
 * Android's class does. On Android the object's class is the JDK-named one, and apps compare
 * and cast with it: {@code list.getClass() == ArrayList.class}, a type adapter looked up by
 * {@code getClass()}, {@code a.getClass().cast(b)} with {@code b} a list the JDK or the
 * framework made (Facebook casts ranking signals that way).
 *
 * <p>So the translator sends an app's {@code getClass()} calls to {@link #getClass(Object)},
 * which gives the class a stand-in stands in for. An app then never holds a stand-in's
 * {@code Class}: its class literals, {@code instanceof}, casts and reflection name the JDK's
 * class already (only {@code new} and the constructor call name the stand-in), and every
 * stand-in is an instance of the JDK's class.
 *
 * <p>Code the translator does not see still gets the stand-in's class from {@code getClass()}:
 * the JDK ({@code java.text.DateFormat.equals} compares classes, so an app-made
 * {@code SimpleDateFormat} never equals a JDK-made one; exception messages and stack traces
 * name the stand-in), the framework, native code ({@code GetObjectClass}), and reflection
 * ({@code Object.class.getMethod("getClass").invoke(o)}).
 */
public final class StandIns {
    private StandIns() {}

    /**
     * Marks a stand-in: a class the translator creates in place of the class it extends.
     * Every class named in the translator's table of them implements it.
     */
    public interface StandIn {}

    /** {@code o.getClass()} as Android gives it: for a stand-in, the class it stands in for. */
    public static Class<?> getClass(Object o) {
        Class<?> c = o.getClass();
        return o instanceof StandIn ? c.getSuperclass() : c;
    }
}
