package droiduin.app;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Loads one app's translated classes from its {@code classes.jar}, delegating to the framework
 * first (as Android's PathClassLoader delegates to the boot class path). Named after the
 * package, so stack traces and {@code -Xlog:class+load} show which app a class belongs to.
 *
 * <p>A {@link URLClassLoader} on purpose: classes it defines from a jar file can be stored in
 * and mapped from the app's dynamic CDS archive.
 *
 * <p>Non-class resources come from the APK itself, as on Android, where the class loader's
 * path is the APK: {@code getResource("migrations/09.sql")},
 * {@code META-INF/services/*} for {@link java.util.ServiceLoader},
 * {@code kotlin/*.kotlin_builtins}. The dex files, {@code resources.arsc}, the manifest and
 * {@code res/} are left out. Entries are read straight from the APK through a name index
 * built on the first lookup; nothing is extracted.
 */
public final class AppClassLoader extends URLClassLoader {
    static {
        registerAsParallelCapable();
    }

    private final File mApk;
    private final String mApkUri;
    private final URLStreamHandler mHandler = new ApkHandler();
    /** Opened with {@link #mIndex} on the first resource lookup. */
    private ZipFile mZip;
    /** Served entry names, plus their parent directories ({@code "migrations/"}). */
    private HashSet<String> mIndex;

    public AppClassLoader(String packageName, File jar, File apk, ClassLoader parent)
            throws MalformedURLException {
        super(packageName, new URL[] {jar.toURI().toURL()}, parent);
        mApk = apk;
        mApkUri = apk.getAbsoluteFile().toURI().toString();
    }

    @Override
    public URL findResource(String name) {
        URL url = super.findResource(name);
        return url != null ? url : findApkResource(name);
    }

    @Override
    public Enumeration<URL> findResources(String name) throws IOException {
        URL apk = findApkResource(name);
        Enumeration<URL> jar = super.findResources(name);
        if (apk == null) {
            return jar;
        }
        ArrayList<URL> all = Collections.list(jar);
        all.add(apk);
        return Collections.enumeration(all);
    }

    @Override
    public void close() throws IOException {
        try {
            super.close();
        } finally {
            synchronized (this) {
                if (mZip != null) {
                    mZip.close();
                }
            }
        }
    }

    /** {@code name}'s URL in the APK ({@code jar:file:...apk!/name}), or null. */
    private URL findApkResource(String name) {
        if (!index().contains(name)) {
            return null;
        }
        try {
            return URL.of(new URI("jar:" + mApkUri + "!" + new URI(null, null, "/" + name,
                    null).getRawPath()), mHandler);
        } catch (URISyntaxException | MalformedURLException e) {
            return null;
        }
    }

    private synchronized HashSet<String> index() {
        if (mIndex == null) {
            mIndex = new HashSet<>();
            try {
                mZip = new ZipFile(mApk);
                Enumeration<? extends ZipEntry> entries = mZip.entries();
                while (entries.hasMoreElements()) {
                    String name = entries.nextElement().getName();
                    if (!served(name) || !mIndex.add(name)) {
                        continue;
                    }
                    for (int slash = name.lastIndexOf('/', name.length() - 2); slash > 0;
                            slash = name.lastIndexOf('/', slash - 1)) {
                        if (!mIndex.add(name.substring(0, slash + 1))) {
                            break;
                        }
                    }
                }
            } catch (IOException e) {
                android.util.Log.w("AppClassLoader", "Cannot index " + mApk + ": " + e);
            }
        }
        return mIndex;
    }

    /** Whether an APK entry is a Java resource: not code, the manifest or Android resources. */
    private static boolean served(String name) {
        return !name.startsWith("res/") && !name.equals("resources.arsc")
                && !name.equals("AndroidManifest.xml")
                && !(name.endsWith(".dex") && name.indexOf('/') < 0);
    }

    /** Opens {@code jar:<apk>!/<entry>} URLs from the indexed APK. */
    private final class ApkHandler extends URLStreamHandler {
        @Override
        protected URLConnection openConnection(URL url) throws IOException {
            String spec = url.getPath();
            final String name;
            try {
                // The path is "<apk uri>!/<entry>", the entry percent-encoded.
                name = new URI(spec.substring(mApkUri.length() + 1)).getPath().substring(1);
            } catch (URISyntaxException e) {
                throw new IOException(url.toString(), e);
            }
            return new URLConnection(url) {
                private ZipEntry mEntry;

                @Override
                public void connect() throws IOException {
                    if (mEntry == null) {
                        index();
                        mEntry = mZip != null ? mZip.getEntry(name) : null;
                        if (mEntry == null) {
                            throw new java.io.FileNotFoundException(url.toString());
                        }
                    }
                }

                @Override
                public InputStream getInputStream() throws IOException {
                    connect();
                    return mZip.getInputStream(mEntry);
                }

                @Override
                public long getContentLengthLong() {
                    try {
                        connect();
                        return mEntry.getSize();
                    } catch (IOException e) {
                        return -1;
                    }
                }
            };
        }
    }
}
