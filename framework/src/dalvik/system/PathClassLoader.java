package dalvik.system;

import java.io.File;

/** Loads classes from dex, jar and APK files: the app's own loader is one. */
public class PathClassLoader extends BaseDexClassLoader {
    static {
        registerAsParallelCapable(); // per class: see BaseDexClassLoader
    }

    public PathClassLoader(String dexPath, ClassLoader parent) {
        super(dexPath, null, null, parent);
    }

    public PathClassLoader(String dexPath, String librarySearchPath, ClassLoader parent) {
        super(dexPath, null, librarySearchPath, parent);
    }

    /**
     * An app's loader, named {@code name}: {@code classes} holds the translated classes of
     * {@code apk}, whose Java resources (not its code, manifest or Android resources) it
     * serves.
     */
    @droiduin.Internal
    protected PathClassLoader(String name, File classes, File apk, String librarySearchPath,
            ClassLoader parent) {
        super(name, new File[] {apk}, null, classes, true, librarySearchPath, parent);
    }
}
