package dalvik.system;

/**
 * Loads classes from dex, jar and APK files, typically ones an app downloaded or unpacked.
 * {@code optimizedDirectory} is ignored, as on Android 8+: translations are cached in the
 * app's code cache directory.
 */
public class DexClassLoader extends BaseDexClassLoader {
    static {
        registerAsParallelCapable(); // per class: see BaseDexClassLoader
    }

    public DexClassLoader(String dexPath, String optimizedDirectory, String librarySearchPath,
            ClassLoader parent) {
        super(dexPath, null, librarySearchPath, parent);
    }
}
