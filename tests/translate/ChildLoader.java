import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;

/**
 * Runs {@code main} of class {@code args[1]} from jar {@code args[0]} in a class loader of
 * its own whose parent is the system class loader, as Droiduin runs an app over the
 * framework: classes of the same package name in the two loaders are in different runtime
 * packages. Remaining arguments go to that main.
 */
public class ChildLoader {
    public static void main(String[] args) throws Exception {
        URL jar = new File(args[0]).toURI().toURL();
        ClassLoader app = new URLClassLoader(new URL[] {jar}, ClassLoader.getSystemClassLoader());
        Class<?> main = Class.forName(args[1], true, app);
        String[] rest = java.util.Arrays.copyOfRange(args, 2, args.length);
        main.getMethod("main", String[].class).invoke(null, (Object) rest);
    }
}
