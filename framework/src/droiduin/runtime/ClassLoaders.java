package droiduin.runtime;

import java.lang.reflect.Field;

/**
 * Stand-ins for reflection on Android's {@code ClassLoader.parent}, which the translator
 * redirects app calls to. Android keeps a class loader's parent in that private field and
 * apps rewrite it to put a loader of their own between their loader and its parent (Meta's
 * dextricks: {@code MultiDexClassLoader}, whose classes are then defined in the app's
 * loader). HotSpot hides {@code ClassLoader}'s fields from reflection and its parent cannot
 * change, so the field is {@code dalvik.system.BaseDexClassLoader}'s own {@code parent},
 * which that loader delegates to: {@code ClassLoader.class.getDeclaredField("parent")} gives
 * it, and {@code getParent()} reads it.
 */
public final class ClassLoaders {
    private ClassLoaders() {}

    /** {@code BaseDexClassLoader.parent}, readable. */
    private static final Field PARENT;

    static {
        try {
            PARENT = dalvik.system.BaseDexClassLoader.class.getDeclaredField("parent");
            PARENT.setAccessible(true);
        } catch (NoSuchFieldException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    /** {@code c.getDeclaredField(name)}, with {@code ClassLoader.parent} as above. */
    public static Field getDeclaredField(Class<?> c, String name) throws NoSuchFieldException {
        if (c == ClassLoader.class && name.equals("parent")) {
            return dalvik.system.BaseDexClassLoader.class.getDeclaredField(name);
        }
        return c.getDeclaredField(name);
    }

    /** {@code loader.getParent()}: the {@code parent} field of a dex class loader. */
    public static ClassLoader getParent(ClassLoader loader) {
        if (loader instanceof dalvik.system.BaseDexClassLoader) {
            try {
                return (ClassLoader) PARENT.get(loader);
            } catch (IllegalAccessException e) {
                throw new AssertionError(e);
            }
        }
        return loader.getParent();
    }
}
