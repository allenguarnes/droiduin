package dalvik.system;

import java.io.File;
import java.io.IOException;
import java.lang.ref.Cleaner;
import java.nio.ByteBuffer;

/**
 * A jar of translated classes, mapped whole (natives in
 * crates/droiduin/src/natives/resources/class_jar.rs): each class's bytes are a direct
 * buffer over the mapping, defined without a stream, a {@code byte[]} or a copy.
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
        return nativeFind(mHandle, name.replace('.', '/').concat(".class"));
    }

    /** Created on first use: its thread costs ~2 ms of app start. */
    private static final class Cleaning {
        static final Cleaner CLEANER = Cleaner.create();
    }

    private static native long nativeOpen(String path) throws IOException;

    private static native ByteBuffer nativeFind(long handle, String entry);

    private static native void nativeClose(long handle);
}
