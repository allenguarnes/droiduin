package droiduin.app;

import java.io.File;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;

/**
 * Loads one app's translated classes from its {@code classes.jar}, delegating to the framework
 * first (as Android's PathClassLoader delegates to the boot class path). Named after the
 * package, so stack traces and {@code -Xlog:class+load} show which app a class belongs to.
 *
 * <p>A {@link URLClassLoader} on purpose: classes it defines from a jar file can be stored in
 * and mapped from the app's dynamic CDS archive.
 */
public final class AppClassLoader extends URLClassLoader {
    static {
        registerAsParallelCapable();
    }

    public AppClassLoader(String packageName, File jar, ClassLoader parent)
            throws MalformedURLException {
        super(packageName, new URL[] {jar.toURI().toURL()}, parent);
    }
}
