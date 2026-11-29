import android.content.res.AssetManager;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.util.DisplayMetrics;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;

/**
 * The hidden Resources internals apps reach by reflection under AOSP's names, as Facebook's
 * ResourcesImplSynchronizer does: Resources.getImpl()/setImpl(ResourcesImpl), ResourcesImpl's
 * mAssets/mMetrics/mConfiguration and getters, and
 * ResourcesManager.getInstance().mResourceReferences (a non-null ArrayList of references).
 */
public class ResourcesImplTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    public static void main(String[] args) throws Exception {
        Class<?> impl = Class.forName("android.content.res.ResourcesImpl");
        Method getImpl = Resources.class.getDeclaredMethod("getImpl");
        check(getImpl.getReturnType() == impl, "getImpl: " + getImpl);
        Method setImpl = Resources.class.getDeclaredMethod("setImpl", impl);
        check(setImpl.getReturnType() == void.class, "setImpl: " + setImpl);
        Field implField = Resources.class.getDeclaredField("mResourcesImpl");
        check(implField.getType() == impl, "mResourcesImpl: " + implField);

        check(impl.getDeclaredField("mAssets").getType() == AssetManager.class, "mAssets");
        check(impl.getDeclaredField("mMetrics").getType() == DisplayMetrics.class, "mMetrics");
        check(impl.getDeclaredField("mConfiguration").getType() == Configuration.class,
                "mConfiguration");
        check(impl.getMethod("getAssets").getReturnType() == AssetManager.class, "getAssets");
        check(impl.getMethod("getDisplayMetrics").getReturnType() == DisplayMetrics.class,
                "getDisplayMetrics");
        check(impl.getMethod("getConfiguration").getReturnType() == Configuration.class,
                "getConfiguration");

        Class<?> manager = Class.forName("android.app.ResourcesManager");
        Method getInstance = manager.getDeclaredMethod("getInstance");
        getInstance.setAccessible(true);
        Object instance = getInstance.invoke(null);
        check(instance != null, "ResourcesManager.getInstance(): null");
        Field refs = manager.getDeclaredField("mResourceReferences");
        refs.setAccessible(true);
        Object list = refs.get(instance);
        check(list != null && ArrayList.class.isAssignableFrom(list.getClass()),
                "mResourceReferences: " + list);
        System.out.println("ok resources impl");
    }
}
