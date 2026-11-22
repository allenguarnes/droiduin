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

    /** Created on first use: its thread costs ~2 ms of app start. */
    private static final class Cleaning {
        static final Cleaner CLEANER = Cleaner.create();
    }

    private static native long nativeOpen(String path) throws IOException;

    private static native ByteBuffer nativeFind(long handle, String entry);

    private static native boolean nativeHas(long handle, String entry);

    private static native void nativeClose(long handle);
}
