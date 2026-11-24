import java.lang.classfile.ClassElement;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.security.ProtectionDomain;

/**
 * A Java agent for tests/compat/reddit.sh: Reddit's force-login gate (a server experiment,
 * android_force_login, which sends a logged-out launch to the sign-in screen) answers "not
 * forced", so a logged-out session reaches the home feed without an account.
 * {@code com.reddit.auth.login.forcelogin.b.a()Z} is that gate in the APK reddit.sh was
 * written against; another release may rename it (the browse checks then fail at the feed).
 */
public final class RedditLoggedOut {
    private static final String GATE = "com/reddit/auth/login/forcelogin/b";

    private RedditLoggedOut() {
    }

    public static void premain(String args, Instrumentation inst) {
        inst.addTransformer(new ClassFileTransformer() {
            @Override
            public byte[] transform(ClassLoader loader, String name, Class<?> redefined,
                    ProtectionDomain domain, byte[] bytes) {
                return GATE.equals(name) ? notForced(bytes) : null;
            }
        });
    }

    private static byte[] notForced(byte[] bytes) {
        ClassFile cf = ClassFile.of();
        ClassModel cm = cf.parse(bytes);
        return cf.build(cm.thisClass().asSymbol(), cb -> {
            for (ClassElement e : cm) {
                if (e instanceof MethodModel m && m.methodName().equalsString("a")
                        && m.methodType().equalsString("()Z")) {
                    cb.withMethodBody(m.methodName(), m.methodType(), m.flags().flagsMask(),
                            code -> code.iconst_0().ireturn());
                } else {
                    cb.with(e);
                }
            }
        });
    }
}
