package com.example.ipc.c;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.view.View;

/**
 * Fills its window with #c03060 and stays (tests/framework/ipc.sh's late display: started in a
 * process that runs headless, from a caller in a cage, it shows in the cage); with a
 * {@code finish_ms} extra, it finishes that long after its first frame (the window closing
 * as the activity's own finish).
 */
public class ColorActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        View v = new View(this);
        v.setBackgroundColor(0xffc03060);
        setContentView(v);
        Log.d(EchoService.TAG, "color created");
        long finishMs = getIntent().getLongExtra("finish_ms", -1);
        if (finishMs >= 0) {
            v.postDelayed(new Runnable() {
                @Override
                public void run() {
                    Log.d(EchoService.TAG, "color finishing");
                    finish();
                }
            }, finishMs);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        Log.d(EchoService.TAG, "color destroyed");
    }
}
