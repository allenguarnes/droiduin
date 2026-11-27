package com.example.oauth;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;
import android.util.Log;

import java.util.Iterator;
import java.util.List;

/**
 * Looks for a browser as AppAuth's BrowserSelector does (the default one, every full browser
 * of VIEW http: with its resolved filter, its signatures and Custom Tabs service), tries to
 * bind that service as androidx.browser does, opens a link at the browser's activity by name,
 * then starts the sign-in ({@link AuthActivity}) at the {@code auth} extra's URL and
 * finishes: the app ends when the sign-in does.
 */
public class MainActivity extends Activity {
    static final String TAG = "OAuth";
    static final String CUSTOM_TABS = "android.support.customtabs.action.CustomTabsService";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        PackageManager pm = getPackageManager();
        Intent browserIntent = new Intent(Intent.ACTION_VIEW, Uri.fromParts("http", "", null))
                .addCategory(Intent.CATEGORY_BROWSABLE);
        ResolveInfo def = pm.resolveActivity(browserIntent, 0);
        Log.d(TAG, "default=" + (def == null ? null : def.activityInfo.packageName));
        String browser = null;
        ComponentName activity = null;
        List<ResolveInfo> all = pm.queryIntentActivities(browserIntent,
                PackageManager.GET_RESOLVED_FILTER | PackageManager.MATCH_ALL);
        for (ResolveInfo ri : all) {
            boolean full = isFullBrowser(ri);
            Log.d(TAG, "browser=" + ri.activityInfo.packageName + "/" + ri.activityInfo.name
                    + " full=" + full + " label=" + ri.loadLabel(pm));
            if (!full) {
                continue;
            }
            try {
                PackageInfo info = pm.getPackageInfo(ri.activityInfo.packageName,
                        PackageManager.GET_SIGNATURES);
                Log.d(TAG, "signatures=" + info.signatures.length
                        + " version=" + info.versionName);
            } catch (PackageManager.NameNotFoundException e) {
                Log.d(TAG, "no package " + e.getMessage());
                continue;
            }
            Intent service = new Intent(CUSTOM_TABS).setPackage(ri.activityInfo.packageName);
            Log.d(TAG, "customtabs=" + (pm.resolveService(service, 0) != null));
            if (browser == null) {
                browser = ri.activityInfo.packageName;
                activity = new ComponentName(browser, ri.activityInfo.name);
            }
        }
        List<ResolveInfo> https = pm.queryIntentActivities(
                new Intent(Intent.ACTION_VIEW, Uri.parse("https://example.org/")), 0);
        Log.d(TAG, "https=" + https.size() + " first="
                + (https.isEmpty() ? null : https.get(0).activityInfo.packageName));
        if (browser == null) {
            Log.d(TAG, "no browser");
            finish();
            return;
        }
        boolean bound = bindService(new Intent(CUSTOM_TABS).setPackage(browser),
                new ServiceConnection() {
                    @Override
                    public void onServiceConnected(ComponentName name, IBinder binder) {
                        Log.d(TAG, "customtabs connected");
                    }

                    @Override
                    public void onServiceDisconnected(ComponentName name) {}
                }, BIND_AUTO_CREATE | BIND_WAIVE_PRIORITY);
        Log.d(TAG, "bind=" + bound);
        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://example.org/by-name"))
                .setComponent(activity));
        String auth = getIntent().getStringExtra("auth");
        if (auth != null) {
            startActivity(new Intent(this, AuthActivity.class)
                    .putExtra("auth", auth).putExtra("browser", browser));
        }
        // The app ends with the sign-in.
        finish();
    }

    /** AppAuth's test: VIEW, BROWSABLE, both web schemes and no authority. */
    private static boolean isFullBrowser(ResolveInfo ri) {
        if (ri.filter == null || !ri.filter.hasAction(Intent.ACTION_VIEW)
                || !ri.filter.hasCategory(Intent.CATEGORY_BROWSABLE)
                || ri.filter.schemesIterator() == null
                || ri.filter.authoritiesIterator() != null) {
            return false;
        }
        boolean http = false;
        boolean https = false;
        for (Iterator<String> it = ri.filter.schemesIterator(); it.hasNext(); ) {
            String s = it.next();
            http |= "http".equals(s);
            https |= "https".equals(s);
        }
        return http && https;
    }
}
