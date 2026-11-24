package droiduin.runtime;

import java.lang.invoke.CallSite;
import java.lang.invoke.ConstantCallSite;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandleInfo;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Bootstrap for accesses ART allows and the JVM does not: an app class with a framework
 * package name using that package's package-private or protected members (the app's class
 * loader makes it another runtime package on the JVM), or a subclass using a protected
 * member on a receiver of another class. The translator (dex2class) turns them into
 * {@code invokedynamic}s that land here; the member is then found through a private lookup
 * in its declaring class, which the framework's module can open.
 *
 * <p>Pure JDK: the translator tests run it without the framework.
 */
public final class MemberAccess {
    private MemberAccess() {}

    /**
     * Call site for member {@code name} of class {@code owner} (internal name), accessed as
     * {@code kind} (a {@link MethodHandleInfo} {@code REF_*} kind): {@code invokeVirtual}
     * dispatches on the receiver, {@code invokeSpecial} runs {@code owner}'s own method.
     */
    public static CallSite bootstrap(
            MethodHandles.Lookup caller, String name, MethodType type, String owner, int kind)
            throws ReflectiveOperationException {
        Class<?> c =
                Class.forName(
                        owner.replace('/', '.'), false, caller.lookupClass().getClassLoader());
        MethodHandles.Lookup l = MethodHandles.privateLookupIn(c, MethodHandles.lookup());
        MethodHandle h =
                switch (kind) {
                    case MethodHandleInfo.REF_getField -> l.findGetter(c, name, type.returnType());
                    case MethodHandleInfo.REF_putField ->
                            l.findSetter(c, name, type.parameterType(1));
                    case MethodHandleInfo.REF_getStatic ->
                            l.findStaticGetter(c, name, type.returnType());
                    case MethodHandleInfo.REF_putStatic ->
                            l.findStaticSetter(c, name, type.parameterType(0));
                    case MethodHandleInfo.REF_invokeStatic -> l.findStatic(c, name, type);
                    case MethodHandleInfo.REF_invokeSpecial ->
                            l.findSpecial(c, name, type.dropParameterTypes(0, 1), c);
                    default -> l.findVirtual(c, name, type.dropParameterTypes(0, 1));
                };
        return new ConstantCallSite(h.asType(type));
    }
}
