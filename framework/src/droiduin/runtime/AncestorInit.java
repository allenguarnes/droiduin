package droiduin.runtime;

import java.lang.invoke.CallSite;
import java.lang.invoke.ConstantCallSite;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;

/**
 * Bootstrap for a new instance initialized by an ancestor's constructor alone, which R8 emits
 * (`new-instance C`, then `invoke-direct X.<init>`, `X` above `C`) and ART runs: only
 * {@code X}'s constructor, not {@code C}'s nor its field initializers. The translator
 * (dex2class) gives such calls a constructor of its own on {@code C}, but not when {@code C}
 * was translated before (dex loaded at runtime that creates a class of its app's install-time
 * jar). It turns those into {@code invokedynamic}s that land here: the call site creates the
 * {@code C} with {@code X}'s constructor as Java serialization does.
 *
 * <p>Pure JDK: the translator tests run it without the framework.
 */
public final class AncestorInit {
    private AncestorInit() {}

    private static final MethodHandle NEW_INSTANCE;
    private static final MethodHandle RETHROW;

    static {
        try {
            MethodHandles.Lookup l = MethodHandles.lookup();
            NEW_INSTANCE = l.findVirtual(Constructor.class, "newInstance",
                    MethodType.methodType(Object.class, Object[].class));
            RETHROW = l.findStatic(AncestorInit.class, "rethrow",
                    MethodType.methodType(Object.class, InvocationTargetException.class));
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    /**
     * Call site creating a {@code type.returnType()} with constructor {@code type}'s
     * parameters of {@code ancestor} (internal name, resolved in the caller's loader).
     */
    public static CallSite bootstrap(
            MethodHandles.Lookup caller, String name, MethodType type, String ancestor)
            throws ReflectiveOperationException {
        Class<?> x = Class.forName(
                ancestor.replace('/', '.'), false, caller.lookupClass().getClassLoader());
        Constructor<?> ctor = sun.reflect.ReflectionFactory.getReflectionFactory()
                .newConstructorForSerialization(type.returnType(),
                        x.getDeclaredConstructor(type.parameterArray()));
        // The constructor's own exception, not InvocationTargetException, as ART throws it.
        MethodHandle h = MethodHandles.catchException(NEW_INSTANCE.bindTo(ctor),
                InvocationTargetException.class,
                MethodHandles.dropArguments(RETHROW, 1, Object[].class));
        return new ConstantCallSite(
                h.asCollector(Object[].class, type.parameterCount()).asType(type));
    }

    private static Object rethrow(InvocationTargetException e) throws Throwable {
        throw e.getCause();
    }
}
