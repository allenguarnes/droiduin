package dalvik.system;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * The Java resources of one zip (jar or APK) on a class loader's path, as
 * {@code jar:<zip>!/<entry>} URLs. Entries are read straight from the zip through a name
 * index built on the first lookup; nothing is extracted, and signed zips are not verified
 * (the JDK's jar: handler would).
 */
final class ZipResources {
    private final File mFile;
    private final String mUri;
    /** Leaves out an APK's code, manifest and Android resources. */
    private final boolean mJavaOnly;
    private final URLStreamHandler mHandler = new Handler();
    /** Opened with {@link #mIndex} on the first lookup. */
    private ZipFile mZip;
    /** Served entry names, plus their parent directories ({@code "migrations/"}). */
    private HashSet<String> mIndex;

    ZipResources(File file, boolean javaOnly) {
        mFile = file;
        mUri = file.getAbsoluteFile().toURI().toString();
        mJavaOnly = javaOnly;
    }

    File file() {
        return mFile;
    }

    /** {@code name}'s URL in the zip, or null. */
    URL find(String name) {
        if (!index().contains(name)) {
            return null;
        }
        try {
            return URL.of(new URI("jar:" + mUri + "!" + new URI(null, null, "/" + name,
                    null).getRawPath()), mHandler);
        } catch (URISyntaxException | MalformedURLException e) {
            return null;
        }
    }

    synchronized void close() throws IOException {
        if (mZip != null) {
            mZip.close();
        }
    }

    private synchronized HashSet<String> index() {
        if (mIndex == null) {
            mIndex = new HashSet<>();
            try {
                mZip = new ZipFile(mFile);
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
                android.util.Log.w("ZipResources", "Cannot index " + mFile + ": " + e);
            }
        }
        return mIndex;
    }

    private boolean served(String name) {
        return !mJavaOnly || !name.startsWith("res/") && !name.equals("resources.arsc")
                && !name.equals("AndroidManifest.xml")
                && !(name.endsWith(".dex") && name.indexOf('/') < 0);
    }

    /** Opens {@code jar:<zip>!/<entry>} URLs from the indexed zip. */
    private final class Handler extends URLStreamHandler {
        @Override
        protected URLConnection openConnection(URL url) throws IOException {
            String spec = url.getPath();
            final String name;
            try {
                // The path is "<zip uri>!/<entry>", the entry percent-encoded.
                name = new URI(spec.substring(mUri.length() + 1)).getPath().substring(1);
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
                            throw new FileNotFoundException(url.toString());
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
