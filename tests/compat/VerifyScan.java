import java.io.File;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Helper for tests/compat/verify.sh, run as a single-file program with verification forced:
 * {@code java -Xverify:all VerifyScan.java <app.jar> <framework.jar or classes dir>}.
 *
 * <p>Loads every class of the app jar in its own loader (parent: a loader for the framework,
 * as at run time) and links it without running {@code <clinit>}. {@code Class.forName(name,
 * false, loader)} only loads; HotSpot verifies at link time. Resolving a virtual method
 * handle on the class links it without initializing it or resolving its field and method
 * types ({@code Class.getDeclaredFields()} would also load every field's type, which linking
 * does not). Linking also links the superclasses, so a superclass's verify error can surface
 * again from a subclass: verify errors are keyed by the location the verifier names and
 * printed once.
 *
 * <p>Output, one TSV line per problem, then a summary line:
 * <pre>
 * verify  &lt;class&gt;  &lt;method@bci: insn&gt;  &lt;reason&gt;
 * load    &lt;class&gt;  -  &lt;error&gt;   (the class cannot load: a superclass or interface is missing)
 * link    &lt;class&gt;  -  &lt;error&gt;   (it loads, but linking fails: the verifier needed a
 *                                   missing class, or a superclass fails to link)
 * N classes, V verify errors, D load errors, L link errors
 * </pre>
 */
public final class VerifyScan {
    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("usage: VerifyScan <app.jar> <framework>");
        }
        List<String> names = new ArrayList<>();
        try (JarFile jar = new JarFile(args[0])) {
            for (Enumeration<JarEntry> e = jar.entries(); e.hasMoreElements(); ) {
                String n = e.nextElement().getName();
                if (n.endsWith(".class") && !n.startsWith("META-INF/")) {
                    names.add(n.substring(0, n.length() - 6).replace('/', '.'));
                }
            }
        }
        URLClassLoader fw = new URLClassLoader(new URL[] {url(args[1])},
                ClassLoader.getPlatformClassLoader());
        URLClassLoader app = new URLClassLoader(new URL[] {url(args[0])}, fw);

        Map<String, String> verify = new LinkedHashMap<>();
        int load = 0, link = 0;
        MethodType hash = MethodType.methodType(int.class);
        for (String name : names) {
            Class<?> c;
            try {
                c = Class.forName(name, false, app);
            } catch (LinkageError | ClassNotFoundException e) {
                load++;
                System.out.println("load\t" + name + "\t-\t" + oneLine(e.toString()));
                continue;
            }
            if (c.getClassLoader() != app) {
                continue; // shadowed by a framework or JDK class, which loads instead
            }
            Throwable e;
            try {
                MethodHandles.privateLookupIn(c, MethodHandles.lookup()).findVirtual(c, "hashCode", hash);
                continue;
            } catch (ReflectiveOperationException | LinkageError x) {
                e = x.getCause() instanceof LinkageError ? x.getCause() : x;
            }
            if (e instanceof VerifyError) {
                String[] w = where(name, e.getMessage());
                verify.putIfAbsent(w[0] + "\t" + w[1], w[2]);
            } else {
                link++;
                System.out.println("link\t" + name + "\t-\t" + oneLine(e.toString()));
            }
        }
        for (Map.Entry<String, String> v : verify.entrySet()) {
            System.out.println("verify\t" + v.getKey() + "\t" + v.getValue());
        }
        System.out.println(names.size() + " classes, " + verify.size() + " verify errors, "
                + load + " load errors, " + link + " link errors");
    }

    static URL url(String path) throws Exception {
        return new File(path).toURI().toURL();
    }

    /**
     * Splits a split-verifier message ("reason\nException Details:\n  Location:\n
     * cls.method(desc)V @12: insn\n  Reason:\n    detail\n ...") into class, method and
     * "reason: detail". Falls back to the loaded class name for other formats.
     */
    static String[] where(String loaded, String msg) {
        if (msg == null) {
            return new String[] {loaded, "-", "VerifyError"};
        }
        String[] lines = msg.split("\n");
        String head = lines[0].trim(), cls = loaded, method = "-", detail = "";
        for (int i = 0; i + 1 < lines.length; i++) {
            String l = lines[i].trim();
            if (l.equals("Location:")) {
                String loc = lines[i + 1].trim();
                int paren = loc.indexOf('(');
                int dot = loc.lastIndexOf('.', paren < 0 ? loc.length() : paren);
                if (dot > 0) {
                    cls = loc.substring(0, dot).replace('/', '.');
                    method = loc.substring(dot + 1);
                }
            } else if (l.equals("Reason:")) {
                detail = lines[i + 1].trim();
            }
        }
        return new String[] {cls, method, detail.isEmpty() ? head : head + ": " + detail};
    }

    static String oneLine(String s) {
        return s.replace('\t', ' ').replace('\n', ' ');
    }
}
