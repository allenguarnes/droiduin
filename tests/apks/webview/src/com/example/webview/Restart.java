package com.example.webview;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Process;
import android.util.Log;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.File;

/**
 * {@code webtest.mode=restart}: the main process ends itself and is started again, as apps
 * restart theirs after a hot patch or a first-run setup; its WebView must work again in the
 * new process.
 *
 * <p>The first main process shows a page ({@code restart first finished}), then waits for the
 * file {@code go} in its files dir (written by tests/framework/webview.sh once it has noted the
 * helper's pids), starts {@link Phoenix} in {@code :phoenix} and ends itself with
 * {@code Process.killProcess(Process.myPid())}; Phoenix kills it too and starts the main
 * activity again, in a new main process, which shows the page again
 * ({@code restart second finished}) and finishes once {@code go} is there again (the test has
 * checked what is left of the first process). The file {@code restarted} tells the second
 * process from the first.
 */
final class Restart {
    private static final String TAG = "WebTest";
    private static final String PAGE = "data:text/html,<html><body>restart</body></html>";

    private final Activity activity;

    Restart(Activity activity) {
        this.activity = activity;
    }

    void start() {
        File restarted = new File(activity.getFilesDir(), "restarted");
        final boolean second = restarted.delete();
        WebView web = new WebView(activity);
        activity.setContentView(web);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                Log.d(TAG, "restart " + (second ? "second" : "first") + " finished");
                new Thread(() -> {
                    if (!awaitGo()) {
                        return;
                    }
                    if (second) {
                        activity.runOnUiThread(activity::finish);
                    } else {
                        restart();
                    }
                }).start();
            }
        });
        web.loadUrl(PAGE);
    }

    /** Waits (at most a minute) for the file {@code go}, and takes it. */
    private boolean awaitGo() {
        File go = new File(activity.getFilesDir(), "go");
        for (int i = 0; i < 600 && !go.exists(); i++) {
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                return false;
            }
        }
        return go.delete();
    }

    private void restart() {
        try {
            new File(activity.getFilesDir(), "restarted").createNewFile();
        } catch (java.io.IOException e) {
            Log.d(TAG, "restart: " + e);
            return;
        }
        activity.startActivity(new Intent(activity, Phoenix.class)
                .putExtra("pid", Process.myPid()));
        Process.killProcess(Process.myPid());
    }

    /**
     * In {@code :phoenix}: as ProcessPhoenix, kills the main process (one that records the
     * AOT cache exits slowly when it ends itself) and starts the main activity again, then ends.
     */
    public static final class Phoenix extends Activity {
        @Override
        protected void onCreate(Bundle state) {
            super.onCreate(state);
            Process.killProcess(getIntent().getIntExtra("pid", -1));
            startActivity(new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            finish();
            Runtime.getRuntime().exit(0);
        }
    }
}
