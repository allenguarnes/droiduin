package droiduin.runtime;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Android's {@code getprop NAME [DEFAULT]} as an app runs it ({@link ProcessLauncher}): a
 * process in the app's VM that prints the property's value (from
 * {@code android.os.SystemProperties}, what {@code __system_property_get} answers too), or
 * DEFAULT when it is unset or empty, and exits 0. The host has no {@code getprop}, so the
 * start failed where Android's prints a line (Instagram's {@code ro.build.version.oneui}
 * probe, CPU Info, FairEmail's and K-9's debug info). Plain {@code getprop}, which lists every
 * property on Android, prints nothing: the runtime does not enumerate them.
 *
 * <p>Pure JDK. Without the framework (the translator tests) every property is unset.
 */
final class Getprop extends Process {
    private final InputStream mOut;

    /**
     * Whether {@code command} runs Android's {@code getprop} (by name or system path) with
     * at most NAME and DEFAULT.
     */
    static boolean handles(List<String> command) {
        if (command.isEmpty() || command.size() > 3) {
            return false;
        }
        String program = command.get(0);
        return "getprop".equals(program) || "/system/bin/getprop".equals(program);
    }

    /** {@code getprop} run with {@code args} (the words after the program). */
    static Process start(List<String> args) {
        String out = "";
        if (!args.isEmpty()) {
            String value = property(args.get(0));
            if (value.isEmpty() && args.size() > 1) {
                value = args.get(1);
            }
            out = value + "\n";
        }
        return new Getprop(out.getBytes(StandardCharsets.UTF_8));
    }

    private Getprop(byte[] out) {
        mOut = new ByteArrayInputStream(out);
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

    @Override
    public OutputStream getOutputStream() {
        return OutputStream.nullOutputStream();
    }

    @Override
    public InputStream getInputStream() {
        return mOut;
    }

    @Override
    public InputStream getErrorStream() {
        return InputStream.nullInputStream();
    }

    @Override
    public int waitFor() {
        return 0;
    }

    @Override
    public int exitValue() {
        return 0;
    }

    @Override
    public void destroy() {}
}
