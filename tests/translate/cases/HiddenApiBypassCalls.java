// Calls of a hidden-API bypass library (LSPosed's HiddenApiBypass; a fake with the same API
// beside this file) go to droiduin.runtime.HiddenApiBypass, whose reflection helpers are
// plain JDK reflection and whose exemptions always succeed; the fake does the same, so both
// halves print the same. The fake's setHiddenApiExemptions is void, as R8 leaves it when
// every result is unused: the stand-in's boolean is popped. The library's static
// initializer (which the real library uses to fetch sun.misc.Unsafe) is dropped by the
// translator; the fake's only writes to stderr.
//@runtime HiddenApiBypass
import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.lsposed.hiddenapibypass.HiddenApiBypass;

public class HiddenApiBypassCalls {
    private static String tag = "static";
    private int secret = 7;

    private HiddenApiBypassCalls() {}

    private HiddenApiBypassCalls(Integer s) {
        secret = s;
    }

    private String greet(String who, int n) {
        return "hi " + who + " " + n + " secret " + secret;
    }

    static List<String> names(List<? extends Executable> list, String only) {
        List<String> out = new ArrayList<>();
        for (Executable e : list) {
            if (e.getName().equals(only)) {
                out.add(e.getName() + "/" + e.getParameterCount());
            }
        }
        Collections.sort(out);
        return out;
    }

    static List<String> fieldNames(List<Field> list) {
        List<String> out = new ArrayList<>();
        for (Field f : list) {
            if (!f.isSynthetic()) {
                out.add(f.getName());
            }
        }
        Collections.sort(out);
        return out;
    }

    public static void main(String[] args) throws Exception {
        HiddenApiBypass.setHiddenApiExemptions("L");
        System.out.println("add " + HiddenApiBypass.addHiddenApiExemptions("Landroid/", "Ljava/"));
        System.out.println("clear " + HiddenApiBypass.clearHiddenApiExemptions());
        Class<?> c = HiddenApiBypassCalls.class;
        Object o = HiddenApiBypass.newInstance(c, 9);
        System.out.println("invoke " + HiddenApiBypass.invoke(c, o, "greet", "x", 3));
        Method m = HiddenApiBypass.getDeclaredMethod(c, "greet", String.class, int.class);
        System.out.println("method " + m.invoke(o, "y", 4));
        System.out.println("ctor " + HiddenApiBypass.getDeclaredConstructor(c).newInstance());
        System.out.println("methods " + names(HiddenApiBypass.getDeclaredMethods(c), "greet")
                + " " + names(HiddenApiBypass.getDeclaredMethods(c), c.getName()));
        System.out.println("fields " + fieldNames(HiddenApiBypass.getInstanceFields(c)) + " "
                + fieldNames(HiddenApiBypass.getStaticFields(c)));
        try {
            HiddenApiBypass.invoke(c, o, "greet", "wrong arity");
        } catch (NoSuchMethodException e) {
            System.out.println("no match: " + e.getMessage());
        }
    }

    public String toString() {
        return "secret " + secret + " " + tag;
    }
}
