package droiduin.runtime;

import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Field;
import java.lang.reflect.Member;
import java.lang.reflect.Modifier;

/**
 * ART's member access check for {@code Method.invoke} and {@code Field.get}/{@code set}: a
 * public member is usable whatever the visibility of its class. HotSpot also requires the
 * class to be public and its package exported, so the translator calls this on the member
 * before such a call, which stays in the app's class and checks non-public members as
 * before. {@code Constructor.newInstance} checks the class on ART too.
 *
 * <p>The JDK's {@code jdk.internal} packages stay closed: Android hides their counterparts.
 *
 * <p>Pure JDK without the framework: the translator tests run it.
 */
public final class ReflectiveAccess {
    private ReflectiveAccess() {}

    /**
     * Before {@code Method.invoke} and {@code Field.get}; null and others are left alone. A
     * final field read this way stays open, so a later {@code set} through the same object
     * writes it, where ART would refuse.
     */
    public static void open(Object member) {
        if (member instanceof AccessibleObject a
                && a instanceof Member m
                && Modifier.isPublic(m.getModifiers())
                && !a.trySetAccessible()) {
            openPackage(a, m.getDeclaringClass());
        }
    }

    /** Before {@code Field.set}: a final field stays closed, so writing it still fails. */
    public static void openForWrite(Object member) {
        if (member instanceof Field f && !Modifier.isFinal(f.getModifiers())) {
            open(f);
        }
    }

    /** A JDK package closed to the framework (such as {@code sun.security.ssl}): open it. */
    private static void openPackage(AccessibleObject member, Class<?> declaring) {
        if (declaring.getPackageName().startsWith("jdk.internal")) {
            return;
        }
        try {
            nOpenPackage(declaring);
        } catch (UnsatisfiedLinkError e) {
            return; // the translator tests' plain JDK
        }
        member.trySetAccessible();
    }

    private static native void nOpenPackage(Class<?> declaring);
}
