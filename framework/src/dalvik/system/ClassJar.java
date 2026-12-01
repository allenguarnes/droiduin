package dalvik.system;

import java.io.File;
import java.io.IOException;
import java.lang.ref.Cleaner;
import java.nio.ByteBuffer;

/**
 * A jar of translated classes, mapped whole (natives in
 * crates/droiduin/src/natives/class_jar.rs): each class's bytes are a direct buffer over the
 * mapping, defined without a stream, a {@code byte[]} or a copy. Its name index also serves
 * the jar's entries as resources ({@link ZipResources}).
 */
final class ClassJar {
    private final long mHandle;

    /**
     * @param permanent whether the jar's class loader lives as long as the process (the
     *     app's own); otherwise the jar is unmapped when the loader is collected
     */
    ClassJar(File jar, boolean permanent) throws IOException {
        long handle = nativeOpen(jar.getPath());
        mHandle = handle;
        if (!permanent) {
            Cleaning.CLEANER.register(this, () -> nativeClose(handle));
        }
    }

    /** The bytes of class {@code name} (binary name), or null if the jar has none. */
    ByteBuffer find(String name) {
        return entry(name.replace('.', '/').concat(".class"));
    }

    /**
     * The bytes of entry {@code name}, or null. The buffer stays valid while this jar is
     * reachable: holders keep a reference to it.
     */
    ByteBuffer entry(String name) {
        return nativeFind(mHandle, name);
    }

    /** Whether there is entry {@code name}, or a directory {@code name} ending in '/'. */
    boolean has(String name) {
        return nativeHas(mHandle, name);
    }

    /**
     * Whether the framework's class loader ({@link BaseDexClassLoader#BOOT}) may have class
     * {@code name} (binary): its package is one of the JDK's modules, or a jar of the VM's
     * class path may hold it. False only when that loader has no such class, so asking it
     * would only throw {@code ClassNotFoundException}, after searching each class-path jar
     * in interpreted code (12-15 us a class; 2,200-2,800 app classes before AntennaPod's and
     * Feeder's first frames: 25-43 ms). This check takes ~1 us.
     */
    static boolean frameworkMayHave(String name) {
        return nativeFrameworkMayHave(name);
    }

    /** The packages of the JDK's modules (the boot layer's), for the native index. */
    private static String[] modulePackages() {
        java.util.ArrayList<String> all = new java.util.ArrayList<>(2048);
        for (Module m : ModuleLayer.boot().modules()) {
            all.addAll(m.getPackages());
        }
        return all.toArray(new String[0]);
    }

    /** Created on first use: its thread costs ~2 ms of app start. */
    private static final class Cleaning {
        static final Cleaner CLEANER = android.system.SystemCleaner.cleaner();
    }

    private static native long nativeOpen(String path) throws IOException;

    private static native ByteBuffer nativeFind(long handle, String entry);

    private static native boolean nativeHas(long handle, String entry);

    private static native void nativeClose(long handle);

    private static native boolean nativeFrameworkMayHave(String name);
}
