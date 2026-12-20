package dalvik.system;

import java.nio.ByteBuffer;

/** Loads classes from dex bytes in buffers; their positions are left unchanged. */
public final class InMemoryDexClassLoader extends BaseDexClassLoader {
    static {
        registerAsParallelCapable(); // per class: see BaseDexClassLoader
    }

    public InMemoryDexClassLoader(ByteBuffer[] dexBuffers, String librarySearchPath,
            ClassLoader parent) {
        super(dexBuffers, librarySearchPath, parent);
    }

    public InMemoryDexClassLoader(ByteBuffer[] dexBuffers, ClassLoader parent) {
        this(dexBuffers, null, parent);
    }

    public InMemoryDexClassLoader(ByteBuffer dexBuffer, ClassLoader parent) {
        this(new ByteBuffer[] {dexBuffer}, null, parent);
    }
}
