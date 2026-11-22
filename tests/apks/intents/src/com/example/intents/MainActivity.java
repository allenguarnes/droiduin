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
 * the static compose shortcut.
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

    private ShortcutInfo shortcut(String id, String label, int n) {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("myscheme://" + id))
                .setClass(this, ViewActivity.class).putExtra("n", n).putExtra("s", label);
        return new ShortcutInfo.Builder(this, id).setShortLabel(label).setIntent(intent)
                .build();
    }
}
