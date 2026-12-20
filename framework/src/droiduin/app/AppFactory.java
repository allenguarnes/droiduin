package droiduin.app;

import android.app.Activity;
import android.app.AppComponentFactory;
import android.app.Application;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ContentProvider;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.util.Log;

/**
 * The app's {@code android:appComponentFactory}, which creates its class loader and every
 * manifest component (application, activities, services, receivers, providers), as AOSP's
 * {@code LoadedApk.getAppFactory()}. Apps use it to put their own class loader in place
 * before any of their components load (Meta's apps install their secondary dex this way and
 * create their main activity from it), or to inject dependencies into components (androidx
 * {@code CoreComponentFactory}). Without one, or if it can't be created, components are
 * created by their no-argument constructors ({@link AppComponentFactory}). A component an
 * isolated split declares is created through that split's class loader ({@link SplitLoaders}),
 * as AOSP {@code ActivityThread} passes its split context's.
 *
 * <p>Spec reference: frameworks/base {@code core/java/android/app/LoadedApk.java}
 * ({@code createAppFactory}, {@code createOrUpdateClassLoaderLocked}) @ android-15.0.0_r36.
 */
public final class AppFactory {
    private static final String TAG = "AppFactory";
    private static final AppComponentFactory DEFAULT = new AppComponentFactory();

    private static volatile AppComponentFactory sFactory = DEFAULT;

    private AppFactory() {}

    /**
     * Creates the app's factory from {@code loader} (its own loader) and returns the class
     * loader the factory gives for it, which becomes the app's class loader. Once per
     * process, before the application is created.
     */
    static ClassLoader install(ApplicationInfo info, ClassLoader loader) {
        AppComponentFactory factory = DEFAULT;
        if (info.appComponentFactory != null) {
            try {
                factory = (AppComponentFactory) loader.loadClass(info.appComponentFactory)
                        .getDeclaredConstructor().newInstance();
            } catch (ReflectiveOperationException | ClassCastException e) {
                Log.e(TAG, "Unable to instantiate appComponentFactory", e);
            }
        }
        sFactory = factory;
        return factory.instantiateClassLoader(loader, new ApplicationInfo(info));
    }

    /** {@code className}'s application; {@code null} names {@link Application} itself. */
    static Application application(ClassLoader cl, String className)
            throws ReflectiveOperationException {
        return sFactory.instantiateApplication(cl,
                className != null ? className : Application.class.getName());
    }

    static Activity activity(ClassLoader cl, String className, Intent intent)
            throws ReflectiveOperationException {
        return sFactory.instantiateActivity(SplitLoaders.forComponent(cl, className),
                className, intent);
    }

    /** Public for job services, which {@code android.app.job} creates. */
    @droiduin.Internal
    public static Service service(ClassLoader cl, String className, Intent intent)
            throws ReflectiveOperationException {
        return sFactory.instantiateService(SplitLoaders.forComponent(cl, className),
                className, intent);
    }

    static BroadcastReceiver receiver(ClassLoader cl, String className, Intent intent)
            throws ReflectiveOperationException {
        return sFactory.instantiateReceiver(SplitLoaders.forComponent(cl, className),
                className, intent);
    }

    static ContentProvider provider(ClassLoader cl, String className)
            throws ReflectiveOperationException {
        return sFactory.instantiateProvider(SplitLoaders.forComponent(cl, className), className);
    }
}
