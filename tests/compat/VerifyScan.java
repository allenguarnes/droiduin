import java.io.File;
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
 * false, loader)} only loads; HotSpot verifies at link time, and the cheapest public call that
 * links but does not initialize is {@code Class.getDeclaredFields()} ({@code
 * JVM_GetClassDeclaredFields} links the class first). It also links the superclasses, so a
 * superclass's error can surface again from a subclass: errors are keyed by the location the
 * verifier names and printed once.
 *
 * <p>Output, one TSV line per problem, then a summary line:
 * <pre>
 * verify  &lt;class&gt;  &lt;method@bci: insn&gt;  &lt;reason&gt;
 * link    &lt;class&gt;  -  &lt;error&gt;           (missing class or other linkage failure)
 * N classes, V verify errors, L link errors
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
        int link = 0;
        for (String name : names) {
            try {
                Class.forName(name, false, app).getDeclaredFields();
            } catch (VerifyError e) {
                String[] w = where(name, e.getMessage());
                verify.putIfAbsent(w[0] + "\t" + w[1], w[2]);
            } catch (LinkageError | ClassNotFoundException e) {
                link++;
                System.out.println("link\t" + name + "\t-\t" + oneLine(e.toString()));
            }
        }
        for (Map.Entry<String, String> v : verify.entrySet()) {
            System.out.println("verify\t" + v.getKey() + "\t" + v.getValue());
        }
        System.out.println(names.size() + " classes, " + verify.size() + " verify errors, "
                + link + " link errors");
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
