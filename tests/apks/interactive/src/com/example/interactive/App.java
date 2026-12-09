package com.example.interactive;

import android.app.Application;
import android.content.Intent;

/** With {@code interactive.overlay=background}, starts {@link OverlayService} with the process. */
public class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        if ("background".equals(System.getProperty("interactive.overlay"))) {
            startService(new Intent(this, OverlayService.class));
        }
    }
}
