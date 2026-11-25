package com.example.starting;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.view.View;

/** Takes a second in onCreate (a big app's startup), then shows a green content view. */
public class SlowActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Log.d("Starting", "onCreate sleeping");
        try {
            Thread.sleep(Long.getLong("starting.sleep_ms", 1000));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        View content = new View(this);
        content.setBackgroundColor(0xff00aa55);
        setContentView(content);
        Log.d("Starting", "onCreate done");
    }
}
