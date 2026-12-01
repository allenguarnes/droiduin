package dalvik.system;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.List;

/**
 * A class loader's code path, with Android's field and method names: app code that adds dex
 * at runtime reflects on them (Meta's dextricks and MultiDex-style loaders read
 * {@code BaseDexClassLoader.pathList}, {@code dexElements} and {@code Element.dexFile}, call
 * {@link #makeDexElements} or {@link #makeInMemoryDexElements} and replace
 * {@code dexElements}). Classes are looked up through
 * {@link #dexElements} on every call, so elements added that way are searched like the
 * loader's own.
 *
 * <p>Spec reference: libcore {@code dalvik/src/main/java/dalvik/system/DexPathList.java}
 * @ android-15.0.0_r36 (field names and lookup order).
 */
final class DexPathList {
    /** The loader classes are defined in. */
    private final ClassLoader definingContext;
    /** Searched in order; replaced (never changed in place) by reflecting app code. */
    private volatile Element[] dexElements;
    private final List<File> nativeLibraryDirectories;
    /** Why inputs left out of {@link #dexElements} failed to load, or null. */
    private IOException[] dexElementsSuppressedExceptions;

    DexPathList(ClassLoader definingContext, Element[] dexElements, File[] libraryDirs,
            IOException[] suppressed) {
        this.definingContext = definingContext;
        this.dexElements = dexElements;
        this.nativeLibraryDirectories = List.of(libraryDirs);
        this.dexElementsSuppressedExceptions = suppressed;
    }

    /**
     * Elements for {@code files} (dex, jar or APK), each translated on its own, for
     * {@code loader}; files that fail go to {@code suppressedExceptions}.
     * {@code optimizedDirectory} is ignored.
     */
    private static Element[] makeDexElements(List<File> files, File optimizedDirectory,
            List<IOException> suppressedExceptions, ClassLoader loader) {
        ArrayList<Element> elements = new ArrayList<>(files.size());
        for (File file : files) {
            try {
                DexFile dex = new DexFile(file.getPath(), loader);
                elements.add(BaseDexClassLoader.isZip(file) ? new Element(dex, file)
                        : new Element(dex));
            } catch (IOException e) {
                suppressedExceptions.add(e);
            }
        }
        return elements.toArray(new Element[0]);
    }

    /**
     * Elements for dex bytes {@code dexFiles}, one each, translated together (classes of one
     * may extend another's) with the context loader as parent. If translation fails, there
     * are none and the error goes to {@code suppressedExceptions}. App protectors call it
     * (through JNI) to add dex they decrypt to the app's loader.
     */
    private static Element[] makeInMemoryDexElements(ByteBuffer[] dexFiles,
            List<IOException> suppressedExceptions) {
        ClassLoader parent = Thread.currentThread().getContextClassLoader();
        File jar;
        ClassJar classes;
        try {
            jar = DexTranslator.translate(null, BaseDexClassLoader.bytes(dexFiles),
                    parent != null ? parent : BaseDexClassLoader.BOOT);
            classes = new ClassJar(jar, false);
        } catch (IOException e) {
            suppressedExceptions.add(e);
            return new Element[0];
        }
        ProtectionDomain domain = BaseDexClassLoader.domain(jar);
        Element[] elements = new Element[dexFiles.length];
        for (int i = 0; i < elements.length; i++) {
            elements[i] = new Element(new DexFile(null, i, classes, jar, domain));
        }
        return elements;
    }

    /** Class {@code name} (binary) from the first element that has it, or null. */
    Class<?> findClass(String name, List<Throwable> suppressed) {
        for (Element element : dexElements) {
            Class<?> c = element.findClass(name, definingContext, suppressed);
            if (c != null) {
                return c;
            }
        }
        IOException[] failed = dexElementsSuppressedExceptions;
        if (failed != null) {
            suppressed.addAll(List.of(failed));
        }
        return null;
    }

    List<File> nativeLibraryDirectories() {
        return nativeLibraryDirectories;
    }

    @Override
    public String toString() {
        StringBuilder s = new StringBuilder("DexPathList[[");
        Element[] elements = dexElements;
        for (int i = 0; i < elements.length; i++) {
            s.append(i > 0 ? ", " : "").append(elements[i]);
        }
        s.append("],nativeLibraryDirectories=[");
        for (int i = 0; i < nativeLibraryDirectories.size(); i++) {
            s.append(i > 0 ? ", " : "").append(nativeLibraryDirectories.get(i).getPath());
        }
        return s.append("]]").toString();
    }

    /** One dex input: a bare dex ({@code path} null) or a zip (jar, APK) at {@code path}. */
    static final class Element {
        private final File path;
        private final DexFile dexFile;

        Element(DexFile dexFile, File path) {
            this.dexFile = dexFile;
            this.path = path;
        }

        Element(DexFile dexFile) {
            this(dexFile, null);
        }

        Class<?> findClass(String name, ClassLoader definingContext,
                List<Throwable> suppressed) {
            return dexFile != null
                    ? dexFile.loadClassBinaryName(name, definingContext, suppressed) : null;
        }

        @Override
        public String toString() {
            return path != null ? "zip file \"" + path + "\"" : "dex file \"" + dexFile + "\"";
        }
    }
}
