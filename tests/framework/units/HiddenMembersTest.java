import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * Hidden AOSP members that apps' native code resolves by name (JNI GetStaticMethodID), so a
 * missing one leaves a pending NoSuchMethodError in native code that doesn't expect it:
 * android.os.Debug.dumpReferenceTables()V (JUCE's JNI helpers, in Spotify's libcomScore).
 */
public class HiddenMembersTest {
    public static void main(String[] args) throws Exception {
        Method m = android.os.Debug.class.getMethod("dumpReferenceTables");
        if (!Modifier.isStatic(m.getModifiers()) || m.getReturnType() != void.class) {
            throw new AssertionError("dumpReferenceTables: " + m);
        }
        m.invoke(null);
        System.out.println("ok hidden members");
    }
}
