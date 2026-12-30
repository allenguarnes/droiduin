package droiduin.app;

import android.content.ComponentName;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.ResolveInfo;

/**
 * The desktop's web browser as the app's package manager reports it: an installed system
 * package ({@link #PACKAGE}) with one activity whose filter takes {@code http} and
 * {@code https} links ({@code VIEW}, {@code DEFAULT}, {@code BROWSABLE}), the default
 * browser. Android apps look for a browser this way before they open a sign-in page:
 * AppAuth's {@code BrowserSelector} keeps only results of
 * {@code queryIntentActivities(VIEW http:, GET_RESOLVED_FILTER | MATCH_ALL)} whose filter
 * takes both schemes and no authority, reads the package's signatures, and throws
 * {@code ActivityNotFoundException} when it finds none (Tasks.org's sign-in did). An intent
 * for this browser, implicit or addressed to its package or activity, opens the link on the
 * desktop ({@link HostIntents#start}).
 * <p>
 * It has no Custom Tabs service ({@code android.support.customtabs.action.CustomTabsService}
 * resolves to nothing and binding it fails), as a device whose browser doesn't support Custom
 * Tabs: AppAuth and androidx.browser then open the page with a plain {@code VIEW} intent,
 * Custom Tabs extras and all, which comes here too. The redirect back to the app reaches it
 * through its desktop entry, which claims its own link schemes ({@code droiduin run --view}).
 */
final class HostBrowser {
    /** The browser's package name. */
    static final String PACKAGE = "droiduin.browser";
    /** Its one activity. */
    static final String ACTIVITY = PACKAGE + ".BrowserActivity";
    static final String LABEL = "Browser";
    /**
     * What it requests, as a browser on Android does (AOSP Browser2's network permissions): it
     * hands links to the desktop, so nothing more.
     */
    static final String[] PERMISSIONS = {
        "android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE",
    };

    private HostBrowser() {}

    /** A new copy of the browser activity's filter (apps may change what they get). */
    static IntentFilter filter() {
        IntentFilter f = new IntentFilter(Intent.ACTION_VIEW);
        f.addCategory(Intent.CATEGORY_DEFAULT);
        f.addCategory(Intent.CATEGORY_BROWSABLE);
        f.addDataScheme("http");
        f.addDataScheme("https");
        return f;
    }

    /** Whether {@code component} is the browser's activity. */
    static boolean isActivity(ComponentName component) {
        return component != null && PACKAGE.equals(component.getPackageName())
                && ACTIVITY.equals(component.getClassName());
    }

    /**
     * The browser's ResolveInfo for {@code intent}, or null when the browser doesn't take it:
     * its filter must match (action, categories, scheme, no type), and the intent must be
     * implicit, for the browser's package, or for its activity.
     */
    static ResolveInfo resolve(Intent intent) {
        ComponentName component = intent.getComponent();
        if (component != null ? !isActivity(component)
                : intent.getPackage() != null && !PACKAGE.equals(intent.getPackage())) {
            return null;
        }
        IntentFilter f = filter();
        int match = f.match(intent.getAction(), intent.getType(), intent.getScheme(),
                intent.getData(), intent.getCategories(), "PackageManager");
        if (match < 0) {
            return null;
        }
        ResolveInfo ri = new ResolveInfo();
        ri.activityInfo = activityInfo();
        ri.filter = f;
        ri.match = match;
        ri.isDefault = true;
        ri.nonLocalizedLabel = LABEL;
        return ri;
    }

    /** The browser's ApplicationInfo: a system package of the system uid. */
    static ApplicationInfo applicationInfo() {
        ApplicationInfo app = new ApplicationInfo();
        app.packageName = app.processName = PACKAGE;
        app.nonLocalizedLabel = LABEL;
        app.uid = android.os.Process.SYSTEM_UID;
        app.enabled = true;
        app.minSdkVersion = app.targetSdkVersion = android.os.Build.VERSION.SDK_INT;
        app.primaryCpuAbi = System.getProperty("droiduin.host_abi", "x86_64");
        app.flags = ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_INSTALLED;
        return app;
    }

    private static ActivityInfo activityInfo() {
        ActivityInfo info = new ActivityInfo();
        info.applicationInfo = applicationInfo();
        info.packageName = PACKAGE;
        info.name = ACTIVITY;
        info.nonLocalizedLabel = LABEL;
        info.exported = true;
        info.enabled = true;
        info.launchMode = ActivityInfo.LAUNCH_MULTIPLE;
        return info;
    }
}
