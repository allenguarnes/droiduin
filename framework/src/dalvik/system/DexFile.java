package dalvik.system;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * One dex, jar or APK file, translated when opened. Classes are defined in the loader the
 * caller names. Classes the file does not define are looked up through the thread's
 * context class loader during translation.
 */
public final class DexFile {
    private final String mName;
    private final ZipFile mClasses;

    @Deprecated
    public DexFile(File file) throws IOException {
        this(file.getPath());
    }

    @Deprecated
    public DexFile(String fileName) throws IOException {
        mName = fileName;
        ClassLoader context = Thread.currentThread().getContextClassLoader();
        mClasses = new ZipFile(DexTranslator.translate(new File[] {new File(fileName)}, null,
                context != null ? context : BaseDexClassLoader.BOOT));
    }

    /** {@code outputName} and {@code flags} are ignored: translations are cached by content. */
    @Deprecated
    public static DexFile loadDex(String sourcePathName, String outputPathName, int flags)
            throws IOException {
        return new DexFile(sourcePathName);
    }

    @Deprecated
    public void close() throws IOException {
        mClasses.close();
    }

    /** The binary names ({@code a.b.C}) of the classes in the file. */
    @Deprecated
    public Enumeration<String> entries() {
        ArrayList<String> names = new ArrayList<>();
        Enumeration<? extends ZipEntry> entries = mClasses.entries();
        while (entries.hasMoreElements()) {
            String n = entries.nextElement().getName();
            if (n.endsWith(".class")) {
                names.add(n.substring(0, n.length() - 6).replace('/', '.'));
            }
        }
        return Collections.enumeration(names);
    }

    @Deprecated
    public String getName() {
        return mName;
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
        String path = name.replace('.', '/');
        ZipEntry entry = mClasses.getEntry(path + ".class");
        if (entry == null) {
            return null;
        }
        byte[] bytes;
        try (InputStream in = mClasses.getInputStream(entry)) {
            bytes = in.readAllBytes();
        } catch (IOException e) {
            return null;
        }
        return DexTranslator.defineClass(loader, path.replace('/', '.'), bytes);
    }

    @Override
    public String toString() {
        return mName;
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
