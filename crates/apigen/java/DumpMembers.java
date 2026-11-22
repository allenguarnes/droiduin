import java.lang.annotation.Annotation;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.Set;

/**
 * Lists the public and protected surface of compiled classes for {@code apigen check}. Run with the
 * classes on the class path and top-level binary class names as arguments. Prints one record per
 * line, fields separated by tabs; members belong to the preceding {@code c} record:
 *
 * <pre>
 * c  name  flags  superclass,its superclass,...  interface,interface   a class and each public/protected nested class
 * m  flags  key  type                               a declared member
 * i  flags  key  type                               a member inherited from a supertype
 * </pre>
 *
 * A key is {@code name(params)} for a method, {@code <init>(params)} for a constructor and the
 * name for a field; type is the return or field type ({@code -} for a constructor). Types are
 * erased and use {@code .} for nested classes. Flags: P public, R protected, S static, F final,
 * A abstract, X annotated {@code @droiduin.Internal}, and for classes I interface, E enum,
 * N annotation. Synthetic and bridge members are left out.
 */
public final class DumpMembers {
    private static final int VISIBLE = Modifier.PUBLIC | Modifier.PROTECTED;
    private static final StringBuilder out = new StringBuilder(1 << 16);
    private static Class<? extends Annotation> internal;

    public static void main(String[] args) throws ClassNotFoundException {
        ClassLoader loader = DumpMembers.class.getClassLoader();
        try {
            internal = Class.forName("droiduin.Internal", false, loader).asSubclass(Annotation.class);
        } catch (ClassNotFoundException e) {
            internal = null;
        }
        for (String name : args) {
            dumpClass(Class.forName(name, false, loader));
        }
        System.out.print(out);
    }

    private static void dumpClass(Class<?> c) {
        out.append("c\t").append(name(c)).append('\t');
        flags(c.getModifiers(), c);
        if (c.isAnnotation()) {
            out.append('N');
        } else if (c.isInterface()) {
            out.append('I');
        } else if (c.isEnum()) {
            out.append('E');
        }
        out.append('\t');
        for (Class<?> sup = c.getSuperclass(); sup != null; sup = sup.getSuperclass()) {
            out.append(name(sup)).append(sup.getSuperclass() != null ? "," : "");
        }
        out.append('\t');
        Class<?>[] ifaces = c.getInterfaces();
        for (int i = 0; i < ifaces.length; i++) {
            out.append(i == 0 ? "" : ",").append(name(ifaces[i]));
        }
        out.append('\n');

        // An inner class constructor takes the enclosing instance first.
        Class<?> outer = c.isMemberClass() && !Modifier.isStatic(c.getModifiers()) && !c.isInterface()
                ? c.getEnclosingClass() : null;
        for (Constructor<?> k : c.getDeclaredConstructors()) {
            if (!k.isSynthetic() && (k.getModifiers() & VISIBLE) != 0) {
                Class<?>[] ps = k.getParameterTypes();
                int skip = outer != null && ps.length > 0 && ps[0] == outer ? 1 : 0;
                member('m', k.getModifiers(), k, "<init>", ps, skip, null);
            }
        }
        for (Method m : c.getDeclaredMethods()) {
            if (!m.isSynthetic() && !m.isBridge() && (m.getModifiers() & VISIBLE) != 0) {
                member('m', m.getModifiers(), m, m.getName(), m.getParameterTypes(), 0, m.getReturnType());
            }
        }
        for (Field f : c.getDeclaredFields()) {
            if (!f.isSynthetic() && (f.getModifiers() & VISIBLE) != 0) {
                member('m', f.getModifiers(), f, f.getName(), null, 0, f.getType());
            }
        }
        inherited(c, new HashSet<>());
        for (Class<?> n : c.getDeclaredClasses()) {
            if ((n.getModifiers() & VISIBLE) != 0) {
                dumpClass(n);
            }
        }
    }

    /** Members of every supertype of {@code c}, which resolve through {@code c} at link time. */
    private static void inherited(Class<?> c, Set<Class<?>> seen) {
        Class<?> sup = c.getSuperclass();
        if (sup != null && seen.add(sup)) {
            declared(sup);
            inherited(sup, seen);
        }
        for (Class<?> i : c.getInterfaces()) {
            if (seen.add(i)) {
                declared(i);
                inherited(i, seen);
            }
        }
    }

    private static void declared(Class<?> s) {
        for (Method m : s.getDeclaredMethods()) {
            boolean ifaceStatic = s.isInterface() && Modifier.isStatic(m.getModifiers());
            if (!m.isSynthetic() && !m.isBridge() && !ifaceStatic && (m.getModifiers() & VISIBLE) != 0) {
                member('i', m.getModifiers(), m, m.getName(), m.getParameterTypes(), 0, m.getReturnType());
            }
        }
        for (Field f : s.getDeclaredFields()) {
            if (!f.isSynthetic() && (f.getModifiers() & VISIBLE) != 0) {
                member('i', f.getModifiers(), f, f.getName(), null, 0, f.getType());
            }
        }
    }

    /** {@code params == null} for a field. */
    private static void member(char tag, int mods, AnnotatedElement e, String name, Class<?>[] params,
            int skip, Class<?> type) {
        out.append(tag).append('\t');
        flags(mods, e);
        out.append('\t').append(name);
        if (params != null) {
            out.append('(');
            for (int i = skip; i < params.length; i++) {
                out.append(i == skip ? "" : ",").append(name(params[i]));
            }
            out.append(')');
        }
        out.append('\t').append(type == null ? "-" : name(type)).append('\n');
    }

    private static void flags(int mods, AnnotatedElement e) {
        if (Modifier.isPublic(mods)) out.append('P');
        if (Modifier.isProtected(mods)) out.append('R');
        if (Modifier.isStatic(mods)) out.append('S');
        if (Modifier.isFinal(mods)) out.append('F');
        if (Modifier.isAbstract(mods)) out.append('A');
        if (internal != null && e.isAnnotationPresent(internal)) out.append('X');
    }

    private static String name(Class<?> t) {
        return t.getTypeName().replace('$', '.');
    }
}
