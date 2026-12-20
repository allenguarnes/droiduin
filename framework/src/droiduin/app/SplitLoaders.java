package droiduin.app;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.XmlResourceParser;
import android.util.Log;

import java.io.File;
import java.util.Arrays;
import java.util.HashMap;

import org.xmlpull.v1.XmlPullParser;

/**
 * The class loaders of the running app's isolated splits ({@code <manifest
 * android:isolatedSplits="true">}), as AOSP {@code LoadedApk.SplitDependencyLoaderImpl} makes
 * them: each feature split loads through a {@link dalvik.system.PathClassLoader} of its own over
 * its APK, whose parent is the loader of the split it names in {@code <uses-split>}, else the
 * app's (base) loader; made on first use and kept for the process. Chromium (Chrome, Brave)
 * puts its activities in its {@code chrome} split and checks that the split context's loader
 * is a child of the base's ({@code BundleUtils}).
 *
 * <p>The install translated each split's code into a jar of its own beside the app's
 * {@code classes.jar} ({@code crates/droiduin/src/translate.rs}, {@code split_<name>.jar}); a
 * split without code gets an empty loader. Config splits ({@code configForSplit}) have no
 * loader: their resources are the app's, as are every split's ({@link ContextImpl}'s split
 * contexts share the app's Resources, a superset of AOSP's per-split ones). Unlike AOSP's,
 * whose library path is empty (b/171269960), a split's loader finds the app's native
 * libraries.
 *
 * <p>Manifest components declared in a split are created through its loader
 * ({@link AppFactory}), as AOSP {@code ActivityThread} creates them through their split's
 * context ({@code ComponentInfo.splitName}).
 *
 * <p>Spec reference: frameworks/base {@code core/java/android/app/LoadedApk.java},
 * {@code core/java/android/content/pm/split/SplitDependencyLoader.java},
 * {@code core/java/android/app/ContextImpl.java} ({@code createContextForSplit}) @
 * android-15.0.0_r36.
 */
final class SplitLoaders {
    private static final String TAG = "SplitLoaders";

    /** The running app's, if its splits are isolated. */
    private static volatile SplitLoaders sApp;

    private final String mPackageName;
    private final ClassLoader mBase;
    private final File mJarDir;
    /** {@code ApplicationInfo.splitNames} (sorted) and their APKs. */
    private final String[] mNames;
    private final String[] mPaths;
    /** Per split: its parent's index plus one (0: the base), or -1 for a config split. */
    private final int[] mParents;
    private final ClassLoader[] mLoaders;
    /** The split (index) of each manifest component a split declares, by class name. */
    private final HashMap<String, Integer> mComponents = new HashMap<>();

    private SplitLoaders(String packageName, ClassLoader base, File jarDir, String[] names,
            String[] paths) {
        mPackageName = packageName;
        mBase = base;
        mJarDir = jarDir;
        mNames = names;
        mPaths = paths;
        mParents = new int[names.length];
        mLoaders = new ClassLoader[names.length];
    }

    /**
     * Sets up the running app's split loaders when its splits are isolated: {@code base} is
     * its class loader (its component factory's, as AOSP's base split loader), {@code jarDir}
     * the directory of its translated jars. Once per process, before any component is created.
     */
    static void init(ApplicationInfo info, android.content.res.Resources res, ClassLoader base,
            File jarDir) {
        if ((info.privateFlags & ApplicationInfo.PRIVATE_FLAG_ISOLATED_SPLIT_LOADING) == 0
                || info.splitNames == null || info.splitNames.length == 0) {
            return;
        }
        SplitLoaders loaders = new SplitLoaders(info.packageName, base, jarDir,
                info.splitNames.clone(), info.splitSourceDirs.clone());
        android.content.res.AssetManager assets = res.getAssets();
        for (ManifestInfo.Source source : ManifestInfo.sources(assets)) {
            int i = source.split() != null ? Arrays.binarySearch(loaders.mNames, source.split())
                    : -1;
            if (i >= 0) {
                loaders.read(assets, source, i);
            }
        }
        sApp = loaders;
    }

    /** Reads split {@code i}'s dependency and components from its manifest. */
    private void read(android.content.res.AssetManager assets, ManifestInfo.Source source,
            int i) {
        String usesSplit = null;
        boolean config = true;
        try (XmlResourceParser p = source.open(assets)) {
            boolean inApplication = false;
            int type;
            while ((type = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (type != XmlPullParser.START_TAG) {
                    continue;
                }
                String tag = p.getName();
                if (p.getDepth() == 1) {
                    // AOSP SplitDependencyLoader: a split that is not a feature split is a
                    // config split.
                    config = true;
                    for (int a = 0; a < p.getAttributeCount(); a++) {
                        if (p.getAttributeNameResource(a) == android.R.attr.isFeatureSplit) {
                            config = !p.getAttributeBooleanValue(a, false);
                        }
                    }
                } else if (p.getDepth() == 2) {
                    inApplication = tag.equals("application");
                    // AOSP takes the first: an isolated split depends on one split at most.
                    if (tag.equals("uses-split") && usesSplit == null) {
                        usesSplit = attribute(p, android.R.attr.name);
                    }
                } else if (p.getDepth() == 3 && inApplication && (tag.equals("activity")
                        || tag.equals("service") || tag.equals("receiver")
                        || tag.equals("provider"))) {
                    String name = ManifestInfo.className(mPackageName,
                            attribute(p, android.R.attr.name));
                    if (name != null) {
                        mComponents.put(name, i);
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Cannot read the manifest of split " + mNames[i] + ": " + e);
        }
        int parent = usesSplit != null ? Arrays.binarySearch(mNames, usesSplit) : -1;
        mParents[i] = config ? -1 : parent >= 0 && parent != i ? parent + 1 : 0;
    }

    private static String attribute(XmlResourceParser p, int attr) {
        for (int i = 0; i < p.getAttributeCount(); i++) {
            if (p.getAttributeNameResource(i) == attr) {
                return p.getAttributeValue(i);
            }
        }
        return null;
    }

    /** Whether {@code packageName} is the running app and its splits are isolated. */
    static boolean isolated(String packageName) {
        SplitLoaders loaders = sApp;
        return loaders != null && loaders.mPackageName.equals(packageName);
    }

    /**
     * The class loader of the running app's split {@code split}: the base's for {@code null}
     * (AOSP {@code LoadedApk.getSplitClassLoader}). Requires {@link #isolated}.
     */
    static ClassLoader loader(String split) throws PackageManager.NameNotFoundException {
        SplitLoaders loaders = sApp;
        if (split == null) {
            return loaders.mBase;
        }
        int i = Arrays.binarySearch(loaders.mNames, split);
        if (i < 0) {
            throw new PackageManager.NameNotFoundException(
                    "Split name '" + split + "' is not installed");
        }
        return loaders.get(i, 0);
    }

    /**
     * The loader manifest component {@code className} is created through: its split's when a
     * split of the running app declares it and the app's splits are isolated, else {@code cl}.
     */
    static ClassLoader forComponent(ClassLoader cl, String className) {
        SplitLoaders loaders = sApp;
        Integer split = loaders != null ? loaders.mComponents.get(className) : null;
        return split != null ? loaders.get(split, 0) : cl;
    }

    /** Split {@code i}'s loader, made (with its parents') on first use. */
    private synchronized ClassLoader get(int i, int depth) {
        if (mLoaders[i] != null) {
            return mLoaders[i];
        }
        // A config split loads through the base's; a cycle (malformed) ends at the base.
        int parentIndex = mParents[i];
        if (parentIndex < 0) {
            return mBase;
        }
        ClassLoader parent = parentIndex == 0 || depth > mNames.length ? mBase
                : get(parentIndex - 1, depth + 1);
        File apk = new File(mPaths[i]);
        String stem = apk.getName().substring(0, apk.getName().length() - ".apk".length());
        File jar = new File(mJarDir, stem + ".jar");
        // AOSP's PathClassLoader over the split APK; without code, one over nothing.
        mLoaders[i] = jar.isFile()
                ? new AppClassLoader(mPackageName + ":" + mNames[i], jar, apk,
                        System.getProperty("droiduin.native_lib_dir"), parent)
                : new dalvik.system.PathClassLoader("", parent);
        return mLoaders[i];
    }
}
