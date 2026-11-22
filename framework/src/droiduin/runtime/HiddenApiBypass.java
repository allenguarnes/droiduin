package droiduin.runtime;

import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Stand-in for hidden-API bypass libraries. The translator (dex2class) turns the apps' calls
 * of {@code org.lsposed.hiddenapibypass.HiddenApiBypass} and {@code LSPass},
 * {@code me.weishu.reflection.Reflection} and
 * {@code org.chickenhook.restrictionbypass.RestrictionBypass} into calls of the same-named
 * methods here, and drops those classes' static initializers.
 *
 * <p>There are no hidden-API restrictions here, so exempting always succeeds without doing
 * anything, and the reflection helpers are plain JDK reflection, made accessible where the
 * JDK allows. The libraries themselves write ART object offsets through
 * {@code sun.misc.Unsafe}, which on HotSpot would corrupt memory; nothing here touches it.
 *
 * <p>Pure JDK: the translator tests run it without the framework.
 */
public final class HiddenApiBypass {
    private HiddenApiBypass() {}

    // ---- exemptions: nothing to lift ----

    public static boolean setHiddenApiExemptions(String... signaturePrefixes) {
        return true;
    }

    public static boolean addHiddenApiExemptions(String... signaturePrefixes) {
        return true;
    }

    public static boolean clearHiddenApiExemptions() {
        return true;
    }

    /** FreeReflection's {@code unseal(Context)}: 0 is success. */
    public static int unseal(Object context) {
        return 0;
    }

    public static boolean exempt(String method) {
        return true;
    }

    public static boolean exempt(String... methods) {
        return true;
    }

    public static boolean exemptAll() {
        return true;
    }

    // ---- LSPosed's reflection helpers ----

    /** Declared methods and constructors of {@code clazz}. */
    public static List<Executable> getDeclaredMethods(Class<?> clazz) {
        List<Executable> out = new ArrayList<>(Arrays.asList(clazz.getDeclaredMethods()));
        out.addAll(Arrays.asList(clazz.getDeclaredConstructors()));
        for (Executable e : out) {
            e.trySetAccessible();
        }
        return out;
    }

    public static Method getDeclaredMethod(Class<?> clazz, String methodName,
            Class<?>... parameterTypes) throws NoSuchMethodException {
        return accessible(clazz.getDeclaredMethod(methodName, parameterTypes));
    }

    public static Constructor<?> getDeclaredConstructor(Class<?> clazz,
            Class<?>... parameterTypes) throws NoSuchMethodException {
        return accessible(clazz.getDeclaredConstructor(parameterTypes));
    }

    public static List<Field> getInstanceFields(Class<?> clazz) {
        return fields(clazz, false);
    }

    public static List<Field> getStaticFields(Class<?> clazz) {
        return fields(clazz, true);
    }

    /** Calls the method of {@code clazz} named {@code methodName} that accepts {@code args}. */
    public static Object invoke(Class<?> clazz, Object thiz, String methodName, Object... args)
            throws NoSuchMethodException, InvocationTargetException, IllegalAccessException {
        if (thiz != null && !clazz.isInstance(thiz)) {
            throw new IllegalArgumentException(thiz + " is not an instance of " + clazz);
        }
        for (Method m : clazz.getDeclaredMethods()) {
            if (m.getName().equals(methodName) && accepts(m.getParameterTypes(), args)) {
                return accessible(m).invoke(thiz, args);
            }
        }
        throw new NoSuchMethodException("Cannot find matching method");
    }

    /** A new instance of {@code clazz} from the constructor that accepts {@code initargs}. */
    public static Object newInstance(Class<?> clazz, Object... initargs)
            throws NoSuchMethodException, InvocationTargetException, IllegalAccessException,
            InstantiationException {
        for (Constructor<?> c : clazz.getDeclaredConstructors()) {
            if (accepts(c.getParameterTypes(), initargs)) {
                return accessible(c).newInstance(initargs);
            }
        }
        throw new NoSuchMethodException("Cannot find matching constructor");
    }

    // ---- ChickenHook's RestrictionBypass ----

    public static Method getDeclaredMethod(Object clazz, String name, Class<?>... args)
            throws NoSuchMethodException {
        return getDeclaredMethod((Class<?>) clazz, name, args);
    }

    public static Method getMethod(Object clazz, String name, Class<?>... args)
            throws NoSuchMethodException {
        return ((Class<?>) clazz).getMethod(name, args);
    }

    public static Field getDeclaredField(Class<?> clazz, String name)
            throws NoSuchFieldException {
        return accessible(clazz.getDeclaredField(name));
    }

    // ---- helpers ----

    private static <T extends java.lang.reflect.AccessibleObject> T accessible(T o) {
        o.trySetAccessible();
        return o;
    }

    private static List<Field> fields(Class<?> clazz, boolean statics) {
        List<Field> out = new ArrayList<>();
        for (Field f : clazz.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers()) == statics) {
                out.add(accessible(f));
            }
        }
        return out;
    }

    /** Whether {@code args} can be passed to parameters {@code types}, as reflection does. */
    private static boolean accepts(Class<?>[] types, Object[] args) {
        int n = args == null ? 0 : args.length;
        if (types.length != n) {
            return false;
        }
        for (int i = 0; i < n; i++) {
            Class<?> t = types[i];
            Object a = args[i];
            boolean ok = t.isPrimitive()
                    ? a != null && box(t) == a.getClass()
                    : a == null || t.isInstance(a);
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    private static Class<?> box(Class<?> primitive) {
        return java.lang.invoke.MethodType.methodType(primitive).wrap().returnType();
    }
}
