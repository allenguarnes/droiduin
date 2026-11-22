package droiduin.app;

import android.content.pm.ApplicationInfo;
import android.content.res.Resources;
import android.content.res.XmlResourceParser;
import android.util.Log;

import org.xmlpull.v1.XmlPullParser;

import java.io.File;

/**
 * Reads the app's compiled {@code AndroidManifest.xml} (through the resources) into the
 * {@link ApplicationInfo} Android's package manager would report: SDK levels, application
 * flags, class, theme, label and icon, plus the install paths.
 */
final class ManifestInfo {
    private static final String TAG = "ManifestInfo";

    private ManifestInfo() {}

    static ApplicationInfo read(Resources res, String packageName, String apkPath,
            File dataDir) {
        ApplicationInfo info = new ApplicationInfo();
        info.packageName = packageName;
        info.processName = packageName;
        info.sourceDir = info.publicSourceDir = apkPath;
        info.dataDir = info.deviceProtectedDataDir = dataDir.getPath();
        info.nativeLibraryDir = new File(dataDir, "lib").getPath();
        info.enabled = true;
        info.uid = 10000; // ponytail: one app per process, no per-app uids yet
        info.flags = ApplicationInfo.FLAG_HAS_CODE | ApplicationInfo.FLAG_ALLOW_BACKUP
                | ApplicationInfo.FLAG_INSTALLED;
        info.minSdkVersion = 1;
        info.targetSdkVersion = 0; // set from <uses-sdk>; 0 if absent, as Android reads it
        try (XmlResourceParser p = res.getAssets().openXmlResourceParser("AndroidManifest.xml")) {
            int type;
            while ((type = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (type != XmlPullParser.START_TAG || p.getDepth() > 2) {
                    continue;
                }
                switch (p.getName()) {
                    case "uses-sdk" -> usesSdk(p, info);
                    case "application" -> application(p, info);
                    default -> { }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Cannot read the manifest of " + packageName + ": " + e);
        }
        if (info.targetSdkVersion == 0) {
            info.targetSdkVersion = info.minSdkVersion;
        }
        return info;
    }

    private static void usesSdk(XmlResourceParser p, ApplicationInfo info) {
        for (int i = 0; i < p.getAttributeCount(); i++) {
            switch (p.getAttributeNameResource(i)) {
                case android.R.attr.minSdkVersion -> info.minSdkVersion = p.getAttributeIntValue(i, 1);
                case android.R.attr.targetSdkVersion ->
                        info.targetSdkVersion = p.getAttributeIntValue(i, 0);
                default -> { }
            }
        }
    }

    private static void application(XmlResourceParser p, ApplicationInfo info) {
        for (int i = 0; i < p.getAttributeCount(); i++) {
            switch (p.getAttributeNameResource(i)) {
                case android.R.attr.name -> info.className = className(info.packageName,
                        p.getAttributeValue(i));
                case android.R.attr.theme -> info.theme = p.getAttributeResourceValue(i, 0);
                case android.R.attr.label -> {
                    info.labelRes = p.getAttributeResourceValue(i, 0);
                    if (info.labelRes == 0) {
                        info.nonLocalizedLabel = p.getAttributeValue(i);
                    }
                }
                case android.R.attr.icon -> info.icon = p.getAttributeResourceValue(i, 0);
                case android.R.attr.supportsRtl -> flag(info, ApplicationInfo.FLAG_SUPPORTS_RTL,
                        p.getAttributeBooleanValue(i, false));
                case android.R.attr.debuggable -> flag(info, ApplicationInfo.FLAG_DEBUGGABLE,
                        p.getAttributeBooleanValue(i, false));
                case android.R.attr.allowBackup -> flag(info, ApplicationInfo.FLAG_ALLOW_BACKUP,
                        p.getAttributeBooleanValue(i, true));
                case android.R.attr.largeHeap -> flag(info, ApplicationInfo.FLAG_LARGE_HEAP,
                        p.getAttributeBooleanValue(i, false));
                case android.R.attr.hasCode -> flag(info, ApplicationInfo.FLAG_HAS_CODE,
                        p.getAttributeBooleanValue(i, true));
                default -> { }
            }
        }
    }

    /**
     * The {@code android:configChanges} flags ({@code ActivityInfo.CONFIG_*}) of the
     * {@code <activity>} or {@code <activity-alias>} named {@code activityClass}; 0 if none.
     */
    static int configChanges(Resources res, String packageName, String activityClass) {
        try (XmlResourceParser p = res.getAssets().openXmlResourceParser("AndroidManifest.xml")) {
            int type;
            while ((type = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (type != XmlPullParser.START_TAG || p.getDepth() != 3
                        || !p.getName().equals("activity")) {
                    continue;
                }
                int flags = 0;
                String name = null;
                for (int i = 0; i < p.getAttributeCount(); i++) {
                    switch (p.getAttributeNameResource(i)) {
                        case android.R.attr.name -> name = className(packageName,
                                p.getAttributeValue(i));
                        case android.R.attr.configChanges -> flags = p.getAttributeIntValue(i, 0);
                        default -> { }
                    }
                }
                if (activityClass.equals(name)) {
                    return flags;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Cannot read the manifest of " + packageName + ": " + e);
        }
        return 0;
    }

    private static void flag(ApplicationInfo info, int flag, boolean on) {
        info.flags = on ? info.flags | flag : info.flags & ~flag;
    }

    /** A manifest class name: ".Foo" and "Foo" are relative to the package. */
    private static String className(String pkg, String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        if (name.charAt(0) == '.') {
            return pkg + name;
        }
        return name.indexOf('.') < 0 ? pkg + '.' + name : name;
    }
}
