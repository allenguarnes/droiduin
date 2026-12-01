package dalvik.system;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.Reference;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.ByteBuffer;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * The Java resources of one zip (jar or APK) on a class loader's path, as
 * {@code jar:<zip>!/<entry>} URLs. Entries are read straight from the zip; nothing is
 * extracted, and signed zips are not verified (the JDK's jar: handler would). The translated
 * jar is served from its {@link ClassJar} mapping and name index (no second open); other zips
 * through a {@link ZipFile} and a name index built on the first lookup.
 */
final class ZipResources {
    private final File mFile;
    private final String mUri;
    /** Leaves out an APK's code and Android resources. */
    private final boolean mJavaOnly;
    private final URLStreamHandler mHandler = new Handler();
    /** The mapped jar serving every lookup, or null to go through {@link #mZip}. */
    private final ClassJar mJar;
    /** Opened with {@link #mIndex} on the first lookup. */
    private ZipFile mZip;
    /** Served entry names, plus their parent directories ({@code "migrations/"}). */
    private HashSet<String> mIndex;

    ZipResources(File file, boolean javaOnly) {
        this(file, javaOnly, null);
    }

    /** The resources of a translated jar, from its mapping; every entry is served. */
    ZipResources(File file, ClassJar jar) {
        this(file, false, jar);
    }

    private ZipResources(File file, boolean javaOnly, ClassJar jar) {
        mFile = file;
        mUri = file.getAbsoluteFile().toURI().toString();
        mJavaOnly = javaOnly;
        mJar = jar;
    }

    File file() {
        return mFile;
    }

    /** {@code name}'s URL in the zip, or null. */
    URL find(String name) {
        if (mJar != null ? !mJar.has(name) : !index().contains(name)) {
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

    /**
     * The manifest is served as on Android, whose class loader serves every APK entry: code
     * finds its own APK as {@code getResource("/AndroidManifest.xml")}'s {@code jar:} URL
     * (Play's PairIP runtime opens it so).
     */
    private boolean served(String name) {
        return !mJavaOnly || !name.startsWith("res/") && !name.equals("resources.arsc")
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
            if (mJar != null) {
                return new JarEntryConnection(url, name);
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

    /** An entry of the mapped jar, read from its buffer (a directory has none). */
    private final class JarEntryConnection extends URLConnection {
        private final String mName;
        private ByteBuffer mBytes;

        JarEntryConnection(URL url, String name) {
            super(url);
            mName = name;
        }

        @Override
        public void connect() throws IOException {
            if (mBytes == null) {
                mBytes = mJar.entry(mName);
                if (mBytes == null) {
                    throw new FileNotFoundException(url.toString());
                }
            }
        }

        @Override
        public InputStream getInputStream() throws IOException {
            connect();
            return new BufferStream(mJar, mBytes.duplicate());
        }

        @Override
        public long getContentLengthLong() {
            try {
                connect();
                return mBytes.remaining();
            } catch (IOException e) {
                return -1;
            }
        }
    }

    /** Reads a buffer over the jar's mapping, keeping the jar (and so the mapping) alive. */
    private static final class BufferStream extends InputStream {
        private final ClassJar mJar;
        private final ByteBuffer mBuffer;

        BufferStream(ClassJar jar, ByteBuffer buffer) {
            mJar = jar;
            mBuffer = buffer;
        }

        @Override
        public int read() {
            try {
                return mBuffer.hasRemaining() ? mBuffer.get() & 0xff : -1;
            } finally {
                Reference.reachabilityFence(mJar);
            }
        }

        @Override
        public int read(byte[] b, int off, int len) {
            java.util.Objects.checkFromIndexSize(off, len, b.length);
            try {
                if (len == 0) {
                    return 0;
                }
                if (!mBuffer.hasRemaining()) {
                    return -1;
                }
                int n = Math.min(len, mBuffer.remaining());
                mBuffer.get(b, off, n);
                return n;
            } finally {
                Reference.reachabilityFence(mJar);
            }
        }

        @Override
        public long skip(long n) {
            int skipped = (int) Math.max(0, Math.min(n, mBuffer.remaining()));
            mBuffer.position(mBuffer.position() + skipped);
            return skipped;
        }

        @Override
        public int available() {
            return mBuffer.remaining();
        }
    }
}
