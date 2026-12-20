package dalvik.system;

import java.io.IOException;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;

/**
 * A {@link PathClassLoader} that looks in its own path before its parent: the framework
 * and the JDK first (so they cannot be overridden), then its path, then the parent.
 * Resources follow the same order unless {@code delegateResourceLoading} is false, which
 * leaves the parent out.
 */
public final class DelegateLastClassLoader extends PathClassLoader {
    static {
        registerAsParallelCapable(); // per class: see BaseDexClassLoader
    }

    private final boolean mDelegateResourceLoading;

    public DelegateLastClassLoader(String dexPath, ClassLoader parent) {
        this(dexPath, null, parent, true);
    }

    public DelegateLastClassLoader(String dexPath, String librarySearchPath,
            ClassLoader parent) {
        this(dexPath, librarySearchPath, parent, true);
    }

    public DelegateLastClassLoader(String dexPath, String librarySearchPath, ClassLoader parent,
            boolean delegateResourceLoading) {
        super(dexPath, librarySearchPath, parent);
        mDelegateResourceLoading = delegateResourceLoading;
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        name = binaryName(name);
        synchronized (getClassLoadingLock(name)) {
            Class<?> c = findLoadedClass(name);
            if (c != null) {
                return c;
            }
            try {
                return BOOT.loadClass(name);
            } catch (ClassNotFoundException ignored) {
                // Not a framework or JDK class.
            }
            ClassNotFoundException own;
            try {
                return findClass(name);
            } catch (ClassNotFoundException e) {
                own = e;
            }
            try {
                return parent().loadClass(name);
            } catch (ClassNotFoundException e) {
                own.addSuppressed(e);
                throw own;
            }
        }
    }

    @Override
    public URL getResource(String name) {
        URL url = BOOT.getResource(name);
        if (url == null) {
            url = findResource(name);
        }
        if (url == null && mDelegateResourceLoading) {
            url = parent().getResource(name);
        }
        return url;
    }

    @Override
    public Enumeration<URL> getResources(String name) throws IOException {
        ArrayList<URL> urls = Collections.list(BOOT.getResources(name));
        urls.addAll(Collections.list(findResources(name)));
        if (mDelegateResourceLoading) {
            urls.addAll(Collections.list(parent().getResources(name)));
        }
        return Collections.enumeration(urls);
    }
}
