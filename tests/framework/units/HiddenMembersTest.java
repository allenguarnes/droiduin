import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * Hidden AOSP members that apps' native code resolves by name (JNI GetStaticMethodID), so a
 * missing one leaves a pending NoSuchMethodError in native code that doesn't expect it:
 * android.os.Debug.dumpReferenceTables()V (JUCE's JNI helpers, in Spotify's libcomScore).
 * Also hidden members libraries reflect on for a context: android.app.AppGlobals
 * .getInitialApplication() (logback-android, in F-Droid, Markor and Amaze), null before the
 * bootstrap attaches the application.
 */
public class HiddenMembersTest {
    public static void main(String[] args) throws Exception {
        Method m = android.os.Debug.class.getMethod("dumpReferenceTables");
        if (!Modifier.isStatic(m.getModifiers()) || m.getReturnType() != void.class) {
            throw new AssertionError("dumpReferenceTables: " + m);
        }
        m.invoke(null);
        Method app = Class.forName("android.app.AppGlobals").getDeclaredMethod(
                "getInitialApplication");
        if (app.invoke(null) != null) {
            throw new AssertionError("getInitialApplication before attach: not null");
        }
        System.out.println("ok hidden members");
    }
}
