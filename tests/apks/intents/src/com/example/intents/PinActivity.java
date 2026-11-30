package com.example.intents;

import android.app.Activity;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;

import java.util.Collections;
import java.util.List;

/**
 * Pinned shortcuts (singleTop), by the extra {@code step}: {@code pin} asks to pin pin1 (an
 * icon resource) with a result intent; its result ({@code result}) logs the pinned ids, sends
 * the legacy INSTALL_SHORTCUT broadcast (ignored at this target API) and asks to pin pin2 (no
 * icon); {@code legacy} (build/legacy.apk, target API 25) sends the broadcast (a bitmap icon),
 * waits until it is pinned, then asks to pin pin1; {@code update} renames pin1 and gives it a bitmap icon,
 * {@code disable} disables it. Logs its own lifecycle under {@link #LIFE}.
 */
public class PinActivity extends Activity {
    private static final String TAG = MainActivity.TAG;
    private static final String LIFE = "PinLife";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        handle(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        Log.d(LIFE, "new intent");
        handle(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        Log.d(LIFE, "resume");
    }

    @Override
    protected void onPause() {
        super.onPause();
        Log.d(LIFE, "pause");
    }

    @Override
    protected void onStop() {
        super.onStop();
        Log.d(LIFE, "stop");
    }

    private void handle(Intent intent) {
        final ShortcutManager sm = getSystemService(ShortcutManager.class);
        String step = String.valueOf(intent.getStringExtra("step"));
        switch (step) {
            case "pin": {
                Log.d(TAG, "pin supported " + sm.isRequestPinShortcutSupported() + " widget "
                        + AppWidgetManager.getInstance(this).isRequestPinAppWidgetSupported());
                Intent result = new Intent(this, PinActivity.class).putExtra("step", "result");
                PendingIntent pi = PendingIntent.getActivity(this, 1, result,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
                ShortcutInfo pin1 = shortcut("pin1", "Pinned one")
                        .setIcon(Icon.createWithResource(this, R.drawable.ic_compose)).build();
                Log.d(TAG, "pin requested " + sm.requestPinShortcut(pin1, pi.getIntentSender()));
                break;
            }
            case "result": {
                Log.d(TAG, "pin result pinned " + ids(sm.getPinnedShortcuts()));
                // Ignored: this app targets API 35.
                sendBroadcast(legacy());
                ShortcutInfo pin2 = shortcut("pin2", "Pinned two").build();
                Log.d(TAG, "pin2 requested " + sm.requestPinShortcut(pin2, null));
                break;
            }
            case "legacy": {
                sendBroadcast(legacy());
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        for (int i = 0; i < 600; i++) {
                            String pinned = ids(sm.getPinnedShortcuts());
                            if (pinned.contains("legacy-")) {
                                Log.d(TAG, "legacy pinned " + pinned);
                                ShortcutInfo pin1 = shortcut("pin1", "Pinned one").build();
                                Log.d(TAG, "pin1 requested " + sm.requestPinShortcut(pin1, null));
                                return;
                            }
                            try {
                                Thread.sleep(100);
                            } catch (InterruptedException e) {
                                return;
                            }
                        }
                        Log.d(TAG, "legacy never pinned");
                    }
                }).start();
                break;
            }
            case "update": {
                sm.updateShortcuts(Collections.singletonList(new ShortcutInfo.Builder(this,
                        "pin1").setShortLabel("Pinned renamed")
                        .setIcon(Icon.createWithBitmap(bitmap(0xff1e88e5))).build()));
                Log.d(TAG, "updated " + ids(sm.getPinnedShortcuts()));
                break;
            }
            case "disable": {
                sm.disableShortcuts(Collections.singletonList("pin1"));
                Log.d(TAG, "disabled " + ids(sm.getPinnedShortcuts()));
                break;
            }
            default:
                Log.d(TAG, "pin step " + step);
        }
    }

    /** The legacy INSTALL_SHORTCUT broadcast, with a bitmap icon. */
    private Intent legacy() {
        return new Intent("com.android.launcher.action.INSTALL_SHORTCUT")
                .putExtra(Intent.EXTRA_SHORTCUT_INTENT, new Intent(this, ViewActivity.class)
                        .setData(Uri.parse("myscheme://legacy")))
                .putExtra(Intent.EXTRA_SHORTCUT_NAME, "Legacy one")
                .putExtra(Intent.EXTRA_SHORTCUT_ICON, bitmap(0xff43a047));
    }

    private ShortcutInfo.Builder shortcut(String id, String label) {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("myscheme://" + id))
                .setClass(this, ViewActivity.class);
        return new ShortcutInfo.Builder(this, id).setShortLabel(label).setIntent(intent);
    }

    private static Bitmap bitmap(int color) {
        Bitmap b = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888);
        b.eraseColor(color);
        return b;
    }

    /** Each shortcut as {@code <id>:<label>[:disabled]}, by id. */
    private static String ids(List<ShortcutInfo> shortcuts) {
        java.util.TreeSet<String> out = new java.util.TreeSet<>();
        for (ShortcutInfo s : shortcuts) {
            out.add(s.getId() + ":" + s.getShortLabel() + (s.isEnabled() ? "" : ":disabled")
                    + (s.isPinned() ? "" : ":unpinned"));
        }
        return out.toString();
    }
}
