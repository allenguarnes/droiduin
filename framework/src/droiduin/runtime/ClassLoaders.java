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

    /**
     * {@code BaseDexClassLoader.parent}, readable; null without the framework (the
     * translator's tests run this class on the plain JDK).
     */
    private static final Field PARENT = parentField();

    private static Field parentField() {
        try {
            Field f = Class.forName("dalvik.system.BaseDexClassLoader")
                    .getDeclaredField("parent");
            f.setAccessible(true);
            return f;
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    /** {@code c.getDeclaredField(name)}, with {@code ClassLoader.parent} as above. */
    public static Field getDeclaredField(Class<?> c, String name) throws NoSuchFieldException {
        if (c == ClassLoader.class && PARENT != null && name.equals("parent")) {
            return PARENT.getDeclaringClass().getDeclaredField(name);
        }
        return c.getDeclaredField(name);
    }

    /** {@code loader.getParent()}: the {@code parent} field of a dex class loader. */
    public static ClassLoader getParent(ClassLoader loader) {
        if (PARENT != null && PARENT.getDeclaringClass().isInstance(loader)) {
            try {
                return (ClassLoader) PARENT.get(loader);
            } catch (IllegalAccessException e) {
                throw new AssertionError(e);
            }
        }
        return loader.getParent();
    }
}
