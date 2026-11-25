package dalvik.system;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * Dex loaded at runtime, translated to a jar of JVM classes by the install-time translator
 * (natives in crates/droiduin/src/natives/dex_loader.rs). The jars are cached by content
 * in the app's code cache directory, so loading the same code again only reads the jar.
 */
final class DexTranslator {
    private DexTranslator() {}

    /**
     * The jar of the classes in {@code files} (dex, jar or APK files) or else
     * {@code buffers} (dex bytes); {@code parent} answers for classes they do not define.
     */
    static File translate(File[] files, byte[][] buffers, ClassLoader parent)
            throws IOException {
        String[] paths = null;
        if (files != null) {
            paths = new String[files.length];
            for (int i = 0; i < files.length; i++) {
                paths[i] = files[i].getPath();
            }
        }
        return new File(nativeTranslate(paths, buffers, parent, cacheDir().getPath()));
    }

    /**
     * Defines {@code name} (binary name) from {@code bytes} (a direct buffer) in any
     * {@code loader}, unless that loader already has it.
     */
    static Class<?> defineClass(ClassLoader loader, String name, ByteBuffer bytes) {
        return nativeDefineClass(loader, name, bytes);
    }

    /** {@code Context.getCodeCacheDir()}{@code /dex2class}. */
    private static File cacheDir() {
        return new File(android.os.Environment.getDataDirectory(),
                "data/" + android.os.Process.myProcessName() + "/code_cache/dex2class");
    }

    private static native String nativeTranslate(String[] paths, byte[][] buffers,
            ClassLoader parent, String cacheDir) throws IOException;

    private static native Class<?> nativeDefineClass(ClassLoader loader, String name,
            ByteBuffer bytes);
}
