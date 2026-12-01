package dalvik.system;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * One dex, jar or APK file, translated when opened, or a loader's own translated code
 * ({@code BaseDexClassLoader.pathList}'s elements). Classes are defined in the loader the
 * caller names; one that loader already has is returned, as ART does. Classes the file does
 * not define are looked up through the given loader, else the thread's context class
 * loader, during translation.
 */
public final class DexFile {
    /** The file's path; null for dex in memory. */
    private final String mFileName;
    /** The translated classes, mapped. */
    private final ClassJar mClasses;
    /** The translated jar: the classes' code source, and the source of {@link #entries}. */
    private final File mJar;
    private final ProtectionDomain mDomain;
    /** Which of its loader's buffers dex in memory came from, for {@link #toString}. */
    private final int mBuffer;

    @Deprecated
    public DexFile(File file) throws IOException {
        this(file.getPath());
    }

    @Deprecated
    public DexFile(String fileName) throws IOException {
        this(fileName, null);
    }

    /** {@code fileName} translated with {@code loader} (else the context loader) as parent. */
    DexFile(String fileName, ClassLoader loader) throws IOException {
        if (loader == null) {
            loader = Thread.currentThread().getContextClassLoader();
        }
        mFileName = fileName;
        mJar = DexTranslator.translate(new File[] {new File(fileName)}, null,
                loader != null ? loader : BaseDexClassLoader.BOOT);
        mClasses = new ClassJar(mJar, false);
        mDomain = BaseDexClassLoader.domain(mJar);
        mBuffer = 0;
    }

    /**
     * Dex bytes {@code buf} (its position unchanged) translated with {@code loader} (else the
     * context loader) as parent: {@code DexPathList.makeInMemoryDexElements}.
     */
    DexFile(ByteBuffer buf, ClassLoader loader) throws IOException {
        if (loader == null) {
            loader = Thread.currentThread().getContextClassLoader();
        }
        mFileName = null;
        mJar = DexTranslator.translate(null, BaseDexClassLoader.bytes(new ByteBuffer[] {buf}),
                loader != null ? loader : BaseDexClassLoader.BOOT);
        mClasses = new ClassJar(mJar, false);
        mDomain = BaseDexClassLoader.domain(mJar);
        mBuffer = 0;
    }

    /**
     * A view of already translated classes: of file {@code fileName}, or (null) of dex in
     * memory, from its loader's buffer {@code buffer}.
     */
    DexFile(String fileName, int buffer, ClassJar classes, File jar, ProtectionDomain domain) {
        mFileName = fileName;
        mBuffer = buffer;
        mClasses = classes;
        mJar = jar;
        mDomain = domain;
    }

    /** {@code outputName} and {@code flags} are ignored: translations are cached by content. */
    @Deprecated
    public static DexFile loadDex(String sourcePathName, String outputPathName, int flags)
            throws IOException {
        return new DexFile(sourcePathName);
    }

    /** Nothing to release early: the mapping goes when the file is collected. */
    @Deprecated
    public void close() throws IOException {
    }

    /** The binary names ({@code a.b.C}) of the classes in the file. */
    @Deprecated
    public Enumeration<String> entries() {
        ArrayList<String> names = new ArrayList<>();
        try (ZipFile zip = new ZipFile(mJar)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                String n = entries.nextElement().getName();
                if (n.endsWith(".class")) {
                    names.add(n.substring(0, n.length() - 6).replace('/', '.'));
                }
            }
        } catch (IOException e) {
            // As ART, which lists nothing for a file it cannot read.
        }
        return Collections.enumeration(names);
    }

    @Deprecated
    public String getName() {
        return mFileName;
    }

    /** Always false: there is no ahead-of-time compilation to redo. */
    @Deprecated
    public static boolean isDexOptNeeded(String fileName) throws IOException {
        if (!new File(fileName).isFile()) {
            throw new java.io.FileNotFoundException(fileName);
        }
        return false;
    }

    /**
     * Defines class {@code name} ({@code a/b/C} or {@code a.b.C}) from this file in
     * {@code loader}; null if the file does not have it.
     */
    @Deprecated
    public Class loadClass(String name, ClassLoader loader) {
        return loadClassBinaryName(name, loader, null);
    }

    /**
     * Android's hidden variant of {@link #loadClass}: a class that fails to define for want
     * of another class goes to {@code suppressed} (if not null) and gives null.
     */
    @droiduin.Internal
    public Class loadClassBinaryName(String name, ClassLoader loader, List<Throwable> suppressed) {
        ByteBuffer bytes = mClasses.find(name);
        if (bytes == null) {
            return null;
        }
        String binary = name.replace('/', '.');
        try {
            if (loader instanceof BaseDexClassLoader b) {
                return b.define(binary, bytes, mDomain);
            }
            return DexTranslator.defineClass(loader, binary, bytes);
        } catch (NoClassDefFoundError e) {
            if (suppressed != null) {
                suppressed.add(e);
            }
            return null;
        }
    }

    @Override
    public String toString() {
        return mFileName != null ? mFileName : "InMemoryDexFile[" + mBuffer + "]";
    }

    public static final class OptimizationInfo {
        OptimizationInfo() {
        }

        public boolean isFullyCompiled() {
            throw new droiduin.NotImplemented(
                    "dalvik.system.DexFile.OptimizationInfo#isFullyCompiled()");
        }

        public boolean isOptimized() {
            throw new droiduin.NotImplemented(
                    "dalvik.system.DexFile.OptimizationInfo#isOptimized()");
        }

        public boolean isVerified() {
            throw new droiduin.NotImplemented(
                    "dalvik.system.DexFile.OptimizationInfo#isVerified()");
        }
    }
}
