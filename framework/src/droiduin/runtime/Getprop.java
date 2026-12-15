package droiduin.runtime;

import java.lang.reflect.Method;
import java.util.List;

/**
 * Android's {@code getprop NAME [DEFAULT]} as an app runs it ({@link ProcessLauncher}): a
 * process in the app's VM that prints the property's value (from
 * {@code android.os.SystemProperties}, what {@code __system_property_get} answers too), or
 * DEFAULT when it is unset or empty, and exits 0 (Instagram's {@code ro.build.version.oneui}
 * probe, CPU Info, FairEmail's and K-9's debug info). Plain {@code getprop} lists every
 * property as Android's does, sorted by name, one {@code [name]: [value]} line each
 * ({@code android.os.SystemProperties.list}).
 *
 * <p>Shells and native code run the sandbox's {@code /system/bin/getprop} instead, a script
 * with the same output made before the VM starts, so without the VM's own properties (time
 * zone, locale). Here those are answered too, and apps run without the sandbox, where the
 * host has no {@code getprop}, get an answer.
 *
 * <p>Pure JDK. Without the framework (the translator tests) every property is unset, and
 * plain {@code getprop} lists none.
 */
final class Getprop {
    private Getprop() {}

    /** {@code getprop} run with {@code args} (the words after the program). */
    static Process start(List<String> args) {
        String out;
        if (args.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            String[] all = list();
            for (int i = 0; i + 1 < all.length; i += 2) {
                sb.append('[').append(all[i]).append("]: [").append(all[i + 1]).append("]\n");
            }
            out = sb.toString();
        } else {
            String value = property(args.get(0));
            if (value.isEmpty() && args.size() > 1) {
                value = args.get(1);
            }
            out = value + "\n";
        }
        return new FinishedProcess(out, "", 0);
    }

    /** The value of property {@code key}, or "" when unset (or there is no framework). */
    private static String property(String key) {
        try {
            Method get = Class.forName("android.os.SystemProperties").getMethod("get",
                    String.class);
            Object v = get.invoke(null, key);
            return v != null ? (String) v : "";
        } catch (ReflectiveOperationException | LinkageError e) {
            return "";
        }
    }

    /** Every property as name, value, ... sorted by name; none without the framework. */
    private static String[] list() {
        try {
            Object v = Class.forName("android.os.SystemProperties").getMethod("list")
                    .invoke(null);
            return v != null ? (String[]) v : new String[0];
        } catch (ReflectiveOperationException | LinkageError e) {
            return new String[0];
        }
    }
}
