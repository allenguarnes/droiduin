package droiduin.app;

import java.io.File;

/**
 * Loads one app's translated classes from its {@code classes.jar}, delegating to the framework
 * first (as Android's PathClassLoader delegates to the boot class path). A
 * {@link dalvik.system.PathClassLoader}, as on Android, so apps can cast it to
 * {@link dalvik.system.BaseDexClassLoader} ({@code findLibrary}). Named after the package, so
 * stack traces and {@code -Xlog:class+load} show which app a class belongs to.
 *
 * <p>Non-class resources come from the APK itself, as on Android, where the class loader's
 * path is the APK: {@code getResource("migrations/09.sql")},
 * {@code META-INF/services/*} for {@link java.util.ServiceLoader} (not the entries for the
 * JDK's {@code java.net.spi} interfaces, which Android lacks),
 * {@code kotlin/*.kotlin_builtins}, {@code AndroidManifest.xml} (whose URL names the APK).
 * The dex files, {@code resources.arsc} and {@code res/} are left out. Native libraries are found in the app's
 * {@code nativeLibraryDir} ({@code /data/app/<pkg>/lib/x86_64}), which the launcher names in
 * the {@code droiduin.native_lib_dir} system property.
 */
public final class AppClassLoader extends dalvik.system.PathClassLoader {
    static {
        registerAsParallelCapable(); // per class: see BaseDexClassLoader
    }

    public AppClassLoader(String packageName, File jar, File apk, ClassLoader parent) {
        this(packageName, jar, apk, System.getProperty("droiduin.native_lib_dir"), parent);
    }

    /** Another package's loader, its native libraries in {@code libraryDir}. */
    AppClassLoader(String packageName, File jar, File apk, String libraryDir,
            ClassLoader parent) {
        super(packageName, jar, apk, libraryDir, parent);
    }
}
