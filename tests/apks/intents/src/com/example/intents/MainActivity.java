package com.example.intents;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;

import java.util.Arrays;
import java.util.Collections;

/**
 * Launcher activity (singleTop). Logs its intents; the extra {@code dyn} drives the dynamic
 * shortcuts: {@code set} publishes dyn1 and dyn2, {@code remove} removes dyn2 and disables
 * the static compose shortcut. The extra {@code open} starts a VIEW intent of that URI, logging
 * what the package manager resolves it to and lists for it (as BROWSABLE) first; when no
 * activity is found, the extra {@code fallback} is opened instead (as apps fall back from
 * {@code market:} to the web). The extras {@code browse} and {@code choose} open that link in a
 * browser as NewPipe does: with a bare {@code http://} selector, or with a chooser. The extra
 * {@code type} logs what a VIEW intent of that MIME type resolves to. With the extra
 * {@code explicit}, {@code open} starts the component it resolved to by name, as Business
 * Calendar does; so does the extra {@code settings}, for Calendar Storage's app details. The
 * extra {@code pick} starts {@code com.example.intents.PICK}, which ViewActivity and
 * ChoiceActivity both take, so Android's resolver asks which.
 */
public class MainActivity extends Activity {
    static final String TAG = "Intents";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Log.d(TAG, "Main.onCreate pid=" + android.os.Process.myPid() + " action="
                + getIntent().getAction());
        handle(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        Log.d(TAG, "Main.onNewIntent action=" + intent.getAction());
        handle(intent);
    }

    private void handle(Intent intent) {
        String open = intent.getStringExtra("open");
        if (open != null) {
            Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse(open));
            android.content.pm.ResolveInfo ri = getPackageManager().resolveActivity(view, 0);
            Log.d(TAG, "open " + open + " resolves to "
                    + (ri == null ? null : ri.activityInfo.packageName + "/" + ri.activityInfo.name));
            // What a BROWSABLE query lists, as the Facebook SDK's redirect check asks.
            StringBuilder all = new StringBuilder();
            for (android.content.pm.ResolveInfo r : getPackageManager().queryIntentActivities(
                    new Intent(view).addCategory(Intent.CATEGORY_DEFAULT)
                            .addCategory(Intent.CATEGORY_BROWSABLE), 0)) {
                all.append(' ').append(r.activityInfo.packageName).append('/')
                        .append(r.activityInfo.name);
            }
            Log.d(TAG, "open " + open + " queries" + all);
            if (intent.hasExtra("explicit")) {
                view.setComponent(view.resolveActivity(getPackageManager()));
            }
            try {
                startActivity(view);
                Log.d(TAG, "open " + open + " started");
            } catch (android.content.ActivityNotFoundException e) {
                Log.d(TAG, "open " + open + " not found");
                String fallback = intent.getStringExtra("fallback");
                if (fallback != null) {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(fallback)));
                    Log.d(TAG, "open " + fallback + " started as the fallback");
                }
            }
        }
        String type = intent.getStringExtra("type");
        if (type != null) {
            android.content.pm.ResolveInfo ri = getPackageManager().resolveActivity(
                    new Intent(Intent.ACTION_VIEW).setType(type),
                    android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
            Log.d(TAG, "type " + type + " resolves to "
                    + (ri == null ? null : ri.activityInfo.packageName + "/" + ri.activityInfo.name));
        }
                String browse = intent.getStringExtra("browse");
        if (browse != null) {
            // As NewPipe 0.29's "Open in browser": the link with a bare http:// selector, so
            // that only a browser takes it.
            Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse(browse));
            view.setSelector(new Intent(Intent.ACTION_VIEW, Uri.parse("http://")));
            android.content.pm.ResolveInfo ri = getPackageManager().resolveActivity(view,
                    android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
            Log.d(TAG, "browse " + browse + " resolves to "
                    + (ri == null ? null : ri.activityInfo.packageName));
            startActivity(view);
            Log.d(TAG, "browse " + browse + " started");
        }
        String choose = intent.getStringExtra("choose");
        if (choose != null) {
            // As NewPipe's older "Open in browser" (and its fallback): a chooser for the link.
            startActivity(Intent.createChooser(
                    new Intent(Intent.ACTION_VIEW, Uri.parse(choose)), "Open with"));
            Log.d(TAG, "choose " + choose + " started");
        }
        if (intent.hasExtra("settings")) {
            // As Business Calendar's goToSettings.
            Intent details = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", "com.android.providers.calendar", null));
            android.content.ComponentName to = details.resolveActivity(getPackageManager());
            Log.d(TAG, "settings resolves to " + (to == null ? null : to.flattenToString()));
            startActivity(details.setComponent(to));
            Log.d(TAG, "settings started");
        }
        if (intent.hasExtra("pick")) {
            Intent pick = new Intent("com.example.intents.PICK");
            android.content.pm.ResolveInfo ri = getPackageManager().resolveActivity(pick,
                    android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
            Log.d(TAG, "pick resolves to "
                    + (ri == null ? null : ri.activityInfo.packageName + "/" + ri.activityInfo.name));
            // No action, type or data: matches no filter (AOSP IntentResolver), though every
            // filter's own match() accepts a null action.
            Log.d(TAG, "empty intent resolves to " + getPackageManager().resolveActivity(
                    new Intent(), android.content.pm.PackageManager.MATCH_DEFAULT_ONLY));
            startActivityForResult(pick, 7);
            Log.d(TAG, "pick started");
        }
        String dyn = intent.getStringExtra("dyn");
        ShortcutManager sm = getSystemService(ShortcutManager.class);
        if ("set".equals(dyn)) {
            sm.setDynamicShortcuts(Arrays.asList(shortcut("dyn1", "Dynamic one", 1),
                    shortcut("dyn2", "Dynamic two", 2)));
            Log.d(TAG, "dynamic set " + sm.getDynamicShortcuts().size());
        } else if ("remove".equals(dyn)) {
            sm.removeDynamicShortcuts(Collections.singletonList("dyn2"));
            sm.disableShortcuts(Collections.singletonList("compose"));
            Log.d(TAG, "dynamic removed " + sm.getDynamicShortcuts().size());
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        Log.d(TAG, "result " + requestCode + " " + resultCode);
    }

    private ShortcutInfo shortcut(String id, String label, int n) {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("myscheme://" + id))
                .setClass(this, ViewActivity.class).putExtra("n", n).putExtra("s", label);
        return new ShortcutInfo.Builder(this, id).setShortLabel(label).setIntent(intent)
                .build();
    }
}
