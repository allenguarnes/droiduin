package dalvik.system;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.ByteBuffer;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.security.cert.Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;

/**
 * A class loader over dex code: dex, jar and APK files, or dex bytes. Their dex is
 * translated to JVM classes when the loader is created ({@link DexTranslator}, cached by
 * content), and classes are defined from the translated jar. Jar and APK inputs also
 * serve their other entries as resources. Parent first, as on Android; a null parent
 * means the framework (Android's boot class path).
 *
 * <p>Classes are looked up through {@link #pathList}, and the parent is {@link #parent}, as
 * Android's fields of those names, which app code reflects on to add dex at runtime or to
 * put a loader of its own between this one and its parent (Meta's dextricks;
 * {@code ClassLoader.parent} reaches this field through
 * {@code droiduin.runtime.ClassLoaders}).
 *
 * <p>Classes are defined with the translated jar as their code source, so they can be
 * stored in and mapped from the app's AOT cache. Their bytes come from the mapped
 * jar ({@link ClassJar}); the VM still needs them for an archived class (the CDS checksum).
 */
public class BaseDexClassLoader extends ClassLoader {
    /**
     * Per-class locks, not the loader's: Android's loaders take no loader lock. Each subclass
     * registers too (the JDK's registration is per class); otherwise an isolated split's
     * loader and its parent, loading on two threads, deadlock (Chromium preloads its
     * {@code chrome} split on a thread of its own).
     */
    static {
        registerAsParallelCapable();
    }

    /** The framework and the JDK: what Android's boot class loader holds. */
    static final ClassLoader BOOT = BaseDexClassLoader.class.getClassLoader();

    /**
     * Android's {@code ClassLoader.parent}: asked first by {@link #loadClass}. Starts as the
     * JDK parent ({@code getParent()}); app code may replace it.
     */
    private volatile ClassLoader parent;
    private final DexPathList pathList;
    /** The translated jar (its .class entries), then the zip inputs. */
    private final ZipResources[] mResources;

    public BaseDexClassLoader(String dexPath, File optimizedDirectory, String librarySearchPath,
            ClassLoader parent) {
        this(null, files(dexPath), null, null, false, librarySearchPath, parent);
    }

    BaseDexClassLoader(ByteBuffer[] dexFiles, String librarySearchPath, ClassLoader parent) {
        this(null, null, bytes(dexFiles), null, false, librarySearchPath, parent);
    }

    /**
     * @param files dex, jar or APK files, or null for {@code buffers}
     * @param classes the already translated classes of {@code files}, or null to translate
     * @param javaOnly whether zip inputs leave out an APK's code, manifest and resources
     */
    BaseDexClassLoader(String name, File[] files, byte[][] buffers, File classes,
            boolean javaOnly, String librarySearchPath, ClassLoader parent) {
        super(name, parent != null ? parent : BOOT);
        this.parent = getParent();
        // Missing files are left out, as on Android.
        ArrayList<File> existing = new ArrayList<>();
        ArrayList<ZipResources> resources = new ArrayList<>();
        if (files != null) {
            for (File f : files) {
                if (f.isFile()) {
                    existing.add(f);
                    if (isZip(f)) {
                        resources.add(new ZipResources(f, javaOnly));
                    }
                }
            }
            files = existing.toArray(new File[0]);
        }
        int inputs = files != null ? files.length : buffers.length;

        IOException error = null;
        if (classes == null && inputs > 0) {
            try {
                classes = DexTranslator.translate(files, buffers, this.parent);
            } catch (IOException e) {
                error = e;
            }
        }
        ClassJar jar = null;
        if (classes != null) {
            try {
                // The app's own loader (javaOnly) is never collected.
                jar = new ClassJar(classes, javaOnly);
            } catch (IOException e) {
                error = e;
            }
        }
        // One element per input, all views of the one translated jar.
        DexPathList.Element[] elements = new DexPathList.Element[jar != null ? inputs : 0];
        ProtectionDomain domain = jar != null ? domain(classes) : null;
        for (int i = 0; i < elements.length; i++) {
            if (files != null) {
                DexFile dex = new DexFile(files[i].getPath(), 0, jar, classes, domain);
                elements[i] = isZip(files[i]) ? new DexPathList.Element(dex, files[i])
                        : new DexPathList.Element(dex);
            } else {
                elements[i] = new DexPathList.Element(new DexFile(null, i, jar, classes, domain));
            }
        }
        pathList = new DexPathList(this, elements, files(librarySearchPath),
                error != null ? new IOException[] {error} : null);
        if (error != null) {
            android.util.Log.w("BaseDexClassLoader", "Cannot load dex " + pathList + ": "
                    + error.getMessage());
        }
        if (jar != null) {
            resources.add(0, new ZipResources(classes, jar));
        }
        mResources = resources.toArray(new ZipResources[0]);
    }

    /**
     * Android's {@code ClassLoader.loadClass}: loaded, else {@link #parent}, else own. An array
     * name ({@code [B}, {@code [Ljava.lang.String;}) is the array class of an element type this
     * loader finds, as ART's lookup by descriptor gives it (Chromium's JNI code asks for
     * {@code [B} this way); the JDK's {@code loadClass} takes no array names. A JNI-style name
     * ({@code com/example/Foo}) is that of the binary name ({@link #binaryName}).
     */
    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        name = binaryName(name);
        if (name.startsWith("[")) {
            return Class.forName(name, false, this);
        }
        synchronized (getClassLoadingLock(name)) {
            Class<?> c = findLoadedClass(name);
            if (c != null) {
                return c;
            }
            // The framework's loader is asked only for classes it may have: its lookup of
            // one it lacks is slow (ClassJar.frameworkMayHave), and most are the app's.
            final ClassLoader p = parent;
            if (p != BOOT || ClassJar.frameworkMayHave(name)) {
                try {
                    return p.loadClass(name);
                } catch (ClassNotFoundException e) {
                    // Not the parent's: our own.
                }
            }
            return findClass(name);
        }
    }

    /**
     * {@code name} with dots for slashes. ART's lookup by descriptor turns dots into slashes
     * and leaves slashes alone, so its {@code loadClass} also takes JNI-style names, which
     * native code passes (the Android Games SDK's {@code loadClass} helper asks the activity's
     * loader for {@code dalvik/system/PathClassLoader}). The JDK's loaders take only binary
     * names: the framework's then fails with {@code NoClassDefFoundError} ("IllegalName"),
     * not {@code ClassNotFoundException}.
     */
    static String binaryName(String name) {
        return name.indexOf('/') >= 0 ? name.replace('/', '.') : name;
    }

    /** {@link #parent}, for {@code DelegateLastClassLoader}. */
    final ClassLoader parent() {
        return parent;
    }

    /**
     * Class {@code name} (binary) from {@code bytes}, a class of translated jar
     * {@code domain}, unless this loader already has it ({@link DexFile}).
     */
    final Class<?> define(String name, ByteBuffer bytes, ProtectionDomain domain) {
        synchronized (getClassLoadingLock(name)) {
            Class<?> c = findLoadedClass(name);
            return c != null ? c : defineClass(name, bytes, domain);
        }
    }

    /** Also takes JNI-style names, as ART does ({@link #binaryName}). */
    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
        if (name.indexOf('/') >= 0) {
            return loadClass(name);
        }
        ArrayList<Throwable> suppressed = new ArrayList<>();
        Class<?> c = pathList.findClass(name, suppressed);
        if (c != null) {
            return c;
        }
        ClassNotFoundException e = new ClassNotFoundException(
                "Didn't find class \"" + name + "\" on path: " + pathList);
        for (Throwable t : suppressed) {
            e.addSuppressed(t);
        }
        throw e;
    }

    /**
     * Whether resource {@code name} is served. Service entries for the JDK's
     * {@code java.net.spi} interfaces are not: Android has no such package, and the JDK looks
     * them up through the context class loader, an app's on its threads. Signal's APK lists a
     * dnsjava {@code InetAddressResolverProvider} whose class R8 removed, so the JDK's first
     * host name lookup, which picks the resolver, failed with
     * {@code ServiceConfigurationError}.
     */
    private static boolean served(String name) {
        return !name.startsWith("META-INF/services/java.net.spi.");
    }

    @Override
    protected URL findResource(String name) {
        if (!served(name)) {
            return null;
        }
        for (ZipResources r : mResources) {
            URL url = r.find(name);
            if (url != null) {
                return url;
            }
        }
        return null;
    }

    @Override
    protected Enumeration<URL> findResources(String name) {
        ArrayList<URL> urls = new ArrayList<>();
        if (!served(name)) {
            return Collections.enumeration(urls);
        }
        for (ZipResources r : mResources) {
            URL url = r.find(name);
            if (url != null) {
                urls.add(url);
            }
        }
        return Collections.enumeration(urls);
    }

    /**
     * The path of native library {@code name} ({@code lib<name>.so}) in the library search
     * path ({@link DexPathList#findLibrary}), or null.
     */
    public String findLibrary(String name) {
        return pathList.findLibrary(name);
    }

    /**
     * Android's hidden {@code addDexPath}: appends the dex, jar or APK files of
     * {@code dexPath} to the path classes are looked up in. Resources of the added files
     * are not served.
     */
    @droiduin.Internal
    public void addDexPath(String dexPath) {
        addDexPath(dexPath, false);
    }

    /** Android's hidden {@code addDexPath}; {@code isTrusted} is ignored. */
    @droiduin.Internal
    public void addDexPath(String dexPath, boolean isTrusted) {
        pathList.addDexPath(dexPath, null, isTrusted);
    }

    /** Android's hidden {@code addNativePath}: directories or {@code apk!/dir} paths. */
    @droiduin.Internal
    public void addNativePath(java.util.Collection<String> libPaths) {
        pathList.addNativePath(libPaths);
    }

    @Override
    public String toString() {
        return getClass().getName() + "[" + pathList + "]";
    }

    /** The files of a path list ({@code a.dex:b.jar}). */
    private static File[] files(String path) {
        ArrayList<File> files = new ArrayList<>();
        if (path != null) {
            for (String p : path.split(File.pathSeparator)) {
                if (!p.isEmpty()) {
                    files.add(new File(p));
                }
            }
        }
        return files.toArray(new File[0]);
    }

    static byte[][] bytes(ByteBuffer[] buffers) {
        byte[][] bytes = new byte[buffers.length][];
        for (int i = 0; i < buffers.length; i++) {
            ByteBuffer b = buffers[i].duplicate();
            bytes[i] = new byte[b.remaining()];
            b.get(bytes[i]);
        }
        return bytes;
    }

    /** The protection domain of classes from translated jar {@code jar}. */
    static ProtectionDomain domain(File jar) {
        try {
            return new ProtectionDomain(new CodeSource(jar.toURI().toURL(),
                    (Certificate[]) null), null);
        } catch (java.net.MalformedURLException e) {
            throw new IllegalArgumentException(e);
        }
    }

    /** Whether {@code f} is a zip (jar, APK), not a bare dex. */
    static boolean isZip(File f) {
        try (InputStream in = new java.io.FileInputStream(f)) {
            byte[] magic = in.readNBytes(4);
            return magic.length == 4 && magic[0] == 'P' && magic[1] == 'K';
        } catch (IOException e) {
            return false;
        }
    }
}
