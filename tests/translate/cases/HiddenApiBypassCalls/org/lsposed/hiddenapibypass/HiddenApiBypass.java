package org.lsposed.hiddenapibypass;

import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Fake of LSPosed's HiddenApiBypass with its public API, behaving as the translator's
 * stand-in does (exemptions succeed, reflection is plain). The real library's static
 * initializer fetches sun.misc.Unsafe and ART offsets; this one only writes to stderr.
 */
public final class HiddenApiBypass {
    static {
        System.err.println("fake HiddenApiBypass initialized");
    }

    public static void setHiddenApiExemptions(String... prefixes) {}

    public static boolean addHiddenApiExemptions(String... prefixes) {
        return true;
    }

    public static boolean clearHiddenApiExemptions() {
        return true;
    }

    public static List<Executable> getDeclaredMethods(Class<?> c) {
        List<Executable> out = new ArrayList<>(Arrays.asList(c.getDeclaredMethods()));
        out.addAll(Arrays.asList(c.getDeclaredConstructors()));
        return out;
    }

    public static Method getDeclaredMethod(Class<?> c, String name, Class<?>... types)
            throws NoSuchMethodException {
        Method m = c.getDeclaredMethod(name, types);
        m.setAccessible(true);
        return m;
    }

    public static Constructor<?> getDeclaredConstructor(Class<?> c, Class<?>... types)
            throws NoSuchMethodException {
        Constructor<?> k = c.getDeclaredConstructor(types);
        k.setAccessible(true);
        return k;
    }

    public static List<Field> getInstanceFields(Class<?> c) {
        return fields(c, false);
    }

    public static List<Field> getStaticFields(Class<?> c) {
        return fields(c, true);
    }

    static List<Field> fields(Class<?> c, boolean statics) {
        List<Field> out = new ArrayList<>();
        for (Field f : c.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers()) == statics) {
                out.add(f);
            }
        }
        return out;
    }

    public static Object invoke(Class<?> c, Object thiz, String name, Object... args)
            throws Exception {
        for (Method m : c.getDeclaredMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == args.length) {
                m.setAccessible(true);
                return m.invoke(thiz, args);
            }
        }
        throw new NoSuchMethodException("Cannot find matching method");
    }

    public static Object newInstance(Class<?> c, Object... args) throws Exception {
        for (Constructor<?> k : c.getDeclaredConstructors()) {
            if (k.getParameterCount() == args.length) {
                k.setAccessible(true);
                return k.newInstance(args);
            }
        }
        throw new NoSuchMethodException("Cannot find matching constructor");
    }
}
