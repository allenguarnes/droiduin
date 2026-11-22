package droiduin.app;

import android.content.pm.ApplicationInfo;
import android.content.res.Resources;
import android.content.res.XmlResourceParser;
import android.util.Log;

import org.xmlpull.v1.XmlPullParser;

import java.io.File;

/**
 * Reads the app's compiled {@code AndroidManifest.xml} (through the resources) into what
 * Android's package manager would report: the {@link ApplicationInfo} (SDK levels, application
 * flags, class, theme, label and icon, plus the install paths) and the activities with their
 * intent filters.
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

    /** An {@code <activity>} or {@code <activity-alias>} and its intent filters. */
    static final class ActivityEntry {
        final android.content.pm.ActivityInfo info;
        final android.content.IntentFilter[] filters;

        ActivityEntry(android.content.pm.ActivityInfo info,
                android.content.IntentFilter[] filters) {
            this.info = info;
            this.filters = filters;
        }
    }

    /**
     * The manifest's activities and activity aliases in declaration order. An alias's info is
     * its target's, with the alias's name, label, icon, {@code enabled} and {@code exported}
     * (AOSP ParsedActivityUtils.parseActivityAlias).
     */
    static java.util.List<ActivityEntry> activities(Resources res, ApplicationInfo app) {
        java.util.ArrayList<ActivityEntry> out = new java.util.ArrayList<>();
        java.util.ArrayList<Boolean> aliases = new java.util.ArrayList<>();
        try (XmlResourceParser p = res.getAssets().openXmlResourceParser("AndroidManifest.xml")) {
            android.content.pm.ActivityInfo info = null;
            Boolean exported = null;
            java.util.ArrayList<android.content.IntentFilter> filters = new java.util.ArrayList<>();
            android.content.IntentFilter filter = null;
            int type;
            while ((type = p.next()) != XmlPullParser.END_DOCUMENT) {
                int depth = p.getDepth();
                if (type == XmlPullParser.END_TAG) {
                    if (depth == 3 && info != null) {
                        info.exported = exported != null ? exported : !filters.isEmpty();
                        out.add(new ActivityEntry(info,
                                filters.toArray(new android.content.IntentFilter[0])));
                        info = null;
                    }
                    continue;
                }
                if (type != XmlPullParser.START_TAG) {
                    continue;
                }
                String tag = p.getName();
                if (depth == 3 && (tag.equals("activity") || tag.equals("activity-alias"))) {
                    info = new android.content.pm.ActivityInfo();
                    info.applicationInfo = app;
                    info.packageName = app.packageName;
                    info.processName = app.processName;
                    info.taskAffinity = app.packageName;
                    exported = null;
                    filters.clear();
                    for (int i = 0; i < p.getAttributeCount(); i++) {
                        if (p.getAttributeNameResource(i) == android.R.attr.exported) {
                            exported = p.getAttributeBooleanValue(i, false);
                        } else {
                            activityAttribute(p, i, info);
                        }
                    }
                    aliases.add(tag.equals("activity-alias"));
                } else if (info != null && depth == 4 && tag.equals("intent-filter")) {
                    filter = new android.content.IntentFilter();
                    for (int i = 0; i < p.getAttributeCount(); i++) {
                        if (p.getAttributeNameResource(i) == android.R.attr.priority) {
                            filter.setPriority(p.getAttributeIntValue(i, 0));
                        }
                    }
                    filters.add(filter);
                } else if (info != null && depth == 5 && filter != null) {
                    filterElement(p, tag, filter);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Cannot read the activities of " + app.packageName + ": " + e);
        }
        for (int i = 0; i < out.size(); i++) {
            if (aliases.get(i)) {
                out.set(i, alias(out.get(i), out));
            }
        }
        return out;
    }

    private static void activityAttribute(XmlResourceParser p, int i,
            android.content.pm.ActivityInfo info) {
        String pkg = info.packageName;
        switch (p.getAttributeNameResource(i)) {
            case android.R.attr.name -> info.name = className(pkg, p.getAttributeValue(i));
            case android.R.attr.targetActivity ->
                    info.targetActivity = className(pkg, p.getAttributeValue(i));
            case android.R.attr.theme -> info.theme = p.getAttributeResourceValue(i, 0);
            case android.R.attr.label -> {
                info.labelRes = p.getAttributeResourceValue(i, 0);
                if (info.labelRes == 0) {
                    info.nonLocalizedLabel = p.getAttributeValue(i);
                }
            }
            case android.R.attr.icon -> info.icon = p.getAttributeResourceValue(i, 0);
            case android.R.attr.enabled -> info.enabled = p.getAttributeBooleanValue(i, true);
            case android.R.attr.launchMode -> info.launchMode = p.getAttributeIntValue(i, 0);
            case android.R.attr.screenOrientation ->
                    info.screenOrientation = p.getAttributeIntValue(i, -1);
            case android.R.attr.configChanges -> info.configChanges = p.getAttributeIntValue(i, 0);
            case android.R.attr.windowSoftInputMode ->
                    info.softInputMode = p.getAttributeIntValue(i, 0);
            case android.R.attr.noHistory -> {
                if (p.getAttributeBooleanValue(i, false)) {
                    info.flags |= android.content.pm.ActivityInfo.FLAG_NO_HISTORY;
                }
            }
            case android.R.attr.taskAffinity -> info.taskAffinity = p.getAttributeValue(i);
            case android.R.attr.parentActivityName ->
                    info.parentActivityName = className(pkg, p.getAttributeValue(i));
            default -> { }
        }
    }

    /** An {@code <action>}, {@code <category>} or {@code <data>} of an intent filter. */
    private static void filterElement(XmlResourceParser p, String tag,
            android.content.IntentFilter filter) {
        String host = null;
        String port = null;
        for (int i = 0; i < p.getAttributeCount(); i++) {
            String value = p.getAttributeValue(i);
            if (value == null) {
                continue;
            }
            int attr = p.getAttributeNameResource(i);
            if (attr == android.R.attr.name) {
                if (tag.equals("action")) {
                    filter.addAction(value);
                } else if (tag.equals("category")) {
                    filter.addCategory(value);
                }
                continue;
            }
            if (!tag.equals("data")) {
                continue;
            }
            switch (attr) {
                case android.R.attr.scheme -> filter.addDataScheme(value);
                case android.R.attr.host -> host = value;
                case android.R.attr.port -> port = value;
                case android.R.attr.path ->
                        filter.addDataPath(value, android.os.PatternMatcher.PATTERN_LITERAL);
                case android.R.attr.pathPrefix ->
                        filter.addDataPath(value, android.os.PatternMatcher.PATTERN_PREFIX);
                case android.R.attr.pathPattern ->
                        filter.addDataPath(value, android.os.PatternMatcher.PATTERN_SIMPLE_GLOB);
                case android.R.attr.pathAdvancedPattern ->
                        filter.addDataPath(value, android.os.PatternMatcher.PATTERN_ADVANCED_GLOB);
                case android.R.attr.pathSuffix ->
                        filter.addDataPath(value, android.os.PatternMatcher.PATTERN_SUFFIX);
                case android.R.attr.mimeType -> {
                    try {
                        filter.addDataType(value);
                    } catch (android.content.IntentFilter.MalformedMimeTypeException e) {
                        Log.w(TAG, "Bad mimeType in an intent filter: " + value);
                    }
                }
                default -> { }
            }
        }
        if (host != null) {
            filter.addDataAuthority(host, port);
        }
    }

    /** {@code alias} with its target's info underneath, as AOSP parses an activity alias. */
    private static ActivityEntry alias(ActivityEntry alias, java.util.List<ActivityEntry> all) {
        android.content.pm.ActivityInfo a = alias.info;
        for (ActivityEntry target : all) {
            if (target.info.name != null && target.info.name.equals(a.targetActivity)
                    && target.info.targetActivity == null) {
                android.content.pm.ActivityInfo merged =
                        new android.content.pm.ActivityInfo(target.info);
                merged.name = a.name;
                merged.targetActivity = target.info.name;
                merged.enabled = a.enabled;
                merged.exported = a.exported;
                if (a.labelRes != 0 || a.nonLocalizedLabel != null) {
                    merged.labelRes = a.labelRes;
                    merged.nonLocalizedLabel = a.nonLocalizedLabel;
                }
                if (a.icon != 0) {
                    merged.icon = a.icon;
                }
                if (a.parentActivityName != null) {
                    merged.parentActivityName = a.parentActivityName;
                }
                return new ActivityEntry(merged, alias.filters);
            }
        }
        Log.w(TAG, "Activity alias " + a.name + " names no activity " + a.targetActivity);
        a.enabled = false;
        return alias;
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
