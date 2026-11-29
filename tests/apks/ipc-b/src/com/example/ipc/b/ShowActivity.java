package com.example.ipc.b;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.View;

/**
 * Starts ipc-c's ColorActivity for a result (tests/framework/ipc.sh, from inside the test's
 * cage while ipc-c runs headless for ipc-a's binding; with {@code ipc.color_finish_ms}, the
 * activity finishes that long after it shows; its own window is #3060c0), then finishes after
 * {@code ipc.display_wait_ms}.
 */
public class ShowActivity extends Activity {
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        Log.d("IpcB", "color result " + requestCode + " " + resultCode);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        View v = new View(this);
        v.setBackgroundColor(0xff3060c0);
        setContentView(v);
        Intent color = new Intent().setComponent(
                new ComponentName("com.example.ipc.c", "com.example.ipc.c.ColorActivity"));
        long finishMs = Long.getLong("ipc.color_finish_ms", -1);
        if (finishMs >= 0) {
            color.putExtra("finish_ms", finishMs);
        }
        startActivityForResult(color, 7);
        Log.d("IpcB", "show started");
        getWindow().getDecorView().postDelayed(new Runnable() {
            @Override
            public void run() {
                finish();
            }
        }, Long.getLong("ipc.display_wait_ms", 20000));
    }
}
