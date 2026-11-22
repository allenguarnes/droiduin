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
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * A class loader over dex code: dex, jar and APK files, or dex bytes. Their dex is
 * translated to JVM classes when the loader is created ({@link DexTranslator}, cached by
 * content), and classes are defined from the translated jar. Jar and APK inputs also
 * serve their other entries as resources. Parent first, as on Android; a null parent
 * means the framework (Android's boot class path).
 *
 * <p>Classes are defined with the translated jar as their code source, so they can be
 * stored in and mapped from the app's dynamic CDS archive.
 */
public class BaseDexClassLoader extends ClassLoader {
    static {
        registerAsParallelCapable();
    }

    /** The framework and the JDK: what Android's boot class loader holds. */
    static final ClassLoader BOOT = BaseDexClassLoader.class.getClassLoader();

    /** Android's {@code DexPathList.toString()}, for {@link #toString} and errors. */
    private final String mPathList;
    /** The translated classes; null if there is no dex or translation failed. */
    private final ZipFile mClasses;
    private final ProtectionDomain mDomain;
    /** Why there are no classes, reported with {@link ClassNotFoundException}. */
    private final IOException mError;
    /** The translated jar (its .class entries), then the zip inputs. */
    private final ZipResources[] mResources;
    private final File[] mLibraryDirs;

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
        mLibraryDirs = files(librarySearchPath);
        // Missing files are left out, as on Android.
        ArrayList<File> existing = new ArrayList<>();
        ArrayList<ZipResources> resources = new ArrayList<>();
        StringBuilder path = new StringBuilder("DexPathList[[");
        if (files != null) {
            for (File f : files) {
                if (!f.isFile()) {
                    continue;
                }
                path.append(existing.isEmpty() ? "" : ", ");
                existing.add(f);
                if (isZip(f)) {
                    resources.add(new ZipResources(f, javaOnly));
                    path.append("zip file \"").append(f.getPath()).append('"');
                } else {
                    path.append("dex file \"").append(f.getPath()).append('"');
                }
            }
            files = existing.toArray(new File[0]);
        } else {
            for (int i = 0; i < buffers.length; i++) {
                path.append(i > 0 ? ", " : "").append("dex file \"InMemoryDexFile[")
                        .append(i).append("]\"");
            }
        }
        path.append("],nativeLibraryDirectories=[");
        for (int i = 0; i < mLibraryDirs.length; i++) {
            path.append(i > 0 ? ", " : "").append(mLibraryDirs[i].getPath());
        }
        mPathList = path.append("]]").toString();

        IOException error = null;
        if (classes == null && (files != null ? files.length : buffers.length) > 0) {
            try {
                classes = DexTranslator.translate(files, buffers, getParent());
            } catch (IOException e) {
                error = e;
                android.util.Log.w("BaseDexClassLoader", "Cannot load dex " + mPathList + ": "
                        + e.getMessage());
            }
        }
        ZipFile zip = null;
        ProtectionDomain domain = null;
        if (classes != null) {
            try {
                zip = new ZipFile(classes);
                domain = new ProtectionDomain(
                        new CodeSource(classes.toURI().toURL(), (Certificate[]) null), null);
            } catch (IOException e) {
                error = e;
            }
        }
        mClasses = zip;
        mDomain = domain;
        mError = error;
        if (zip != null) {
            resources.add(0, new ZipResources(classes, false));
        }
        mResources = resources.toArray(new ZipResources[0]);
    }

    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
        if (mClasses != null) {
            ZipEntry entry = mClasses.getEntry(name.replace('.', '/').concat(".class"));
            if (entry != null) {
                byte[] bytes;
                try (InputStream in = mClasses.getInputStream(entry)) {
                    bytes = in.readAllBytes();
                } catch (IOException e) {
                    throw new ClassNotFoundException(name, e);
                }
                return defineClass(name, bytes, 0, bytes.length, mDomain);
            }
        }
        ClassNotFoundException e = new ClassNotFoundException(
                "Didn't find class \"" + name + "\" on path: " + mPathList);
        if (mError != null) {
            e.addSuppressed(mError);
        }
        throw e;
    }

    @Override
    protected URL findResource(String name) {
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
     * path, or null.
     */
    public String findLibrary(String name) {
        String file = System.mapLibraryName(name);
        for (File dir : mLibraryDirs) {
            File lib = new File(dir, file);
            if (lib.isFile()) {
                return lib.getPath();
            }
        }
        return null;
    }

    @Override
    public String toString() {
        return getClass().getName() + "[" + mPathList + "]";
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

    private static byte[][] bytes(ByteBuffer[] buffers) {
        byte[][] bytes = new byte[buffers.length][];
        for (int i = 0; i < buffers.length; i++) {
            ByteBuffer b = buffers[i].duplicate();
            bytes[i] = new byte[b.remaining()];
            b.get(bytes[i]);
        }
        return bytes;
    }

    /** Whether {@code f} is a zip (jar, APK), not a bare dex. */
    private static boolean isZip(File f) {
        try (InputStream in = new java.io.FileInputStream(f)) {
            byte[] magic = in.readNBytes(4);
            return magic.length == 4 && magic[0] == 'P' && magic[1] == 'K';
        } catch (IOException e) {
            return false;
        }
    }
}
