package android.webkit;

import android.util.Log;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeSet;

/**
 * The Java objects one WebView injects into its pages ({@code addJavascriptInterface}) and
 * the calls pages make on them, which arrive on the "JavaBridge" thread (see
 * {@link WebViewHost#bridgeCall}). Pages see the objects from their next load on.
 *
 * <p>As on Android: only public methods annotated {@link JavascriptInterface} are exposed when
 * the app targets API 17 or later (all public methods before; never {@link Object}'s). A call
 * picks the method with the name and argument count; arguments are coerced to its parameter
 * types (numbers truncate to integers, {@code undefined} becomes the string "undefined" for a
 * String parameter, non-matching values become 0, false or null). Methods return primitives,
 * strings or nothing; a method that throws makes the call throw in JavaScript.
 */
final class JavascriptBridge {
    private static final String TAG = "WebView";

    private final boolean mAnnotationRequired;
    private final Map<String, Object> mObjects = new LinkedHashMap<>();
    /** Resolved methods by class, name and argument count (JavaBridge thread only). */
    private final HashMap<String, Method> mMethods = new HashMap<>();

    JavascriptBridge(int targetSdk) {
        mAnnotationRequired = targetSdk >= 17;
    }

    synchronized void add(Object object, String name) {
        if (object != null && name != null) {
            mObjects.put(name, object);
        }
    }

    synchronized void remove(String name) {
        mObjects.remove(name);
    }

    /** The objects and their exposed method names, one line each, tab separated. */
    synchronized void describe(StringBuilder out) {
        for (Map.Entry<String, Object> e : mObjects.entrySet()) {
            out.append('\n').append(e.getKey());
            TreeSet<String> names = new TreeSet<>();
            for (Method m : e.getValue().getClass().getMethods()) {
                if (exposed(m)) {
                    names.add(m.getName());
                }
            }
            for (String n : names) {
                out.append('\t').append(n);
            }
        }
    }

    private boolean exposed(Method m) {
        return m.getDeclaringClass() != Object.class && !Modifier.isStatic(m.getModifiers())
                && (!mAnnotationRequired || m.isAnnotationPresent(JavascriptInterface.class));
    }

    /** Calls {@code name.method(args)}; see {@link WebViewHost#bridgeCall} for the values. */
    Object call(String name, String method, Object[] args) {
        Object target;
        synchronized (this) {
            target = mObjects.get(name);
        }
        if (target == null) {
            throw new IllegalStateException("Object " + name + " is gone");
        }
        Method chosen = resolve(target.getClass(), method, args.length);
        if (chosen == null) {
            throw new IllegalArgumentException("Method not found");
        }
        Class<?>[] types = chosen.getParameterTypes();
        Object[] values = new Object[args.length];
        for (int i = 0; i < args.length; i++) {
            values[i] = coerce(args[i], types[i]);
        }
        try {
            Object result = chosen.invoke(target, values);
            return chosen.getReturnType() == void.class ? WebViewHost.UNDEFINED : result;
        } catch (InvocationTargetException e) {
            Log.e(TAG, "Exception in " + name + "." + method, e.getCause());
            throw new RuntimeException("Java exception was raised during method invocation");
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e.toString());
        }
    }

    private Method resolve(Class<?> type, String name, int arity) {
        String key = type.getName() + '#' + name + '/' + arity;
        Method m = mMethods.get(key);
        if (m == null && !mMethods.containsKey(key)) {
            for (Method candidate : type.getMethods()) {
                if (candidate.getName().equals(name) && candidate.getParameterCount() == arity
                        && exposed(candidate)) {
                    m = candidate;
                    m.setAccessible(true);
                    break;
                }
            }
            mMethods.put(key, m);
        }
        return m;
    }

    /** A JavaScript value (null, Boolean, Double, String or UNDEFINED) as a {@code type}. */
    static Object coerce(Object v, Class<?> type) {
        double number = v instanceof Double ? (Double) v : 0;
        if (type == String.class) {
            if (v == WebViewHost.UNDEFINED) {
                return "undefined";
            }
            return v instanceof Double ? numberString(number) : v == null ? null : v.toString();
        }
        if (type == boolean.class || type == Boolean.class) {
            return v instanceof Boolean ? v : Boolean.FALSE;
        }
        if (type == double.class || type == Double.class) {
            return number;
        }
        if (type == float.class || type == Float.class) {
            return (float) number;
        }
        if (type == long.class || type == Long.class) {
            return (long) number;
        }
        if (type == int.class || type == Integer.class) {
            return (int) number;
        }
        if (type == short.class || type == Short.class) {
            return (short) number;
        }
        if (type == byte.class || type == Byte.class) {
            return (byte) number;
        }
        if (type == char.class || type == Character.class) {
            return (char) number;
        }
        return type.isInstance(v) && v != WebViewHost.UNDEFINED ? v : null;
    }

    /** A number as JavaScript prints it (integers without a fraction). */
    private static String numberString(double d) {
        if (d == Math.rint(d) && !Double.isInfinite(d) && Math.abs(d) < 1e21) {
            return Long.toString((long) d);
        }
        return Double.toString(d);
    }
}
