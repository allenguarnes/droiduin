package com.example.interactive;

import android.app.Activity;
import android.app.Dialog;
import android.content.DialogInterface;
import android.util.Log;
import android.view.KeyEvent;
import android.widget.TextView;

/**
 * Key events across windows (system property {@code interactive.keys}): D pressed in the
 * Activity opens a dialog, which takes focus while D is held; Escape cancels that dialog,
 * which opens a second one that closes on X's press. Each window logs the key events it gets
 * (not repeats): {@code <window> <key> down}, and for releases whether they are canceled and
 * carry the down time of the key's press, wherever that went.
 */
final class KeyFocus {
    static final String TAG = "Keys";
    private static final long[] sDownTimes = new long[KeyEvent.getMaxKeyCode() + 1];

    private KeyFocus() {}

    static void log(String window, KeyEvent e) {
        if (e.getRepeatCount() > 0) {
            return;
        }
        final String key = KeyEvent.keyCodeToString(e.getKeyCode());
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            sDownTimes[e.getKeyCode()] = e.getDownTime();
            Log.d(TAG, window + " " + key + " down");
        } else if (e.getAction() == KeyEvent.ACTION_UP) {
            Log.d(TAG, window + " " + key + " up canceled=" + e.isCanceled() + " same="
                    + (e.getDownTime() == sDownTimes[e.getKeyCode()]));
        }
    }

    /** The Activity's key event, before it handles it. */
    static void activityKey(Activity activity, KeyEvent e) {
        log("activity", e);
        if (e.getKeyCode() == KeyEvent.KEYCODE_D && e.getAction() == KeyEvent.ACTION_DOWN
                && e.getRepeatCount() == 0) {
            showFirst(activity);
        }
    }

    private static void showFirst(final Activity activity) {
        final Dialog d = new Dialog(activity) {
            @Override
            public void onWindowFocusChanged(boolean hasFocus) {
                Log.d(TAG, "dialog focus=" + hasFocus);
            }
        };
        d.setContentView(text(activity, "first"));
        d.setOnKeyListener(new DialogInterface.OnKeyListener() {
            @Override
            public boolean onKey(DialogInterface dialog, int keyCode, KeyEvent e) {
                log("dialog", e);
                return false;
            }
        });
        d.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override
            public void onCancel(DialogInterface dialog) {
                Log.d(TAG, "dialog canceled");
                showSecond(activity);
            }
        });
        d.show();
    }

    private static void showSecond(Activity activity) {
        final Dialog d = new Dialog(activity) {
            @Override
            public void onWindowFocusChanged(boolean hasFocus) {
                Log.d(TAG, "dialog2 focus=" + hasFocus);
            }
        };
        d.setContentView(text(activity, "second"));
        d.setOnKeyListener(new DialogInterface.OnKeyListener() {
            @Override
            public boolean onKey(DialogInterface dialog, int keyCode, KeyEvent e) {
                log("dialog2", e);
                if (keyCode == KeyEvent.KEYCODE_X && e.getAction() == KeyEvent.ACTION_DOWN) {
                    dialog.dismiss();
                    return true;
                }
                return false;
            }
        });
        d.show();
    }

    private static TextView text(Activity activity, String s) {
        TextView t = new TextView(activity);
        t.setText(s);
        t.setPadding(40, 40, 40, 40);
        return t;
    }
}
