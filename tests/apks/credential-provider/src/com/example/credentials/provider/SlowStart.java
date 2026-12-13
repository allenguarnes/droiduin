package com.example.credentials.provider;

import android.app.Application;
import android.os.SystemClock;
import android.util.Log;
import java.io.File;

/**
 * A large provider app's cold start (Bitwarden's dependency injection and vault setup, here
 * also a whole JVM start): its Application takes longer than AOSP's 3 s per provider call
 * before the provider's binder can be handed out. While the file {@code quick-start} is in
 * its files directory (the test puts it there for the runs that don't check the slow start)
 * it starts at once.
 */
public class SlowStart extends Application {
    static final long START_MS = 4_000;

    @Override
    public void onCreate() {
        super.onCreate();
        if (getPackageName().equals(getProcessName())) {
            if (new File(getFilesDir(), "quick-start").exists()) {
                Log.d(KeysService.TAG, "started");
            } else {
                SystemClock.sleep(START_MS);
                Log.d(KeysService.TAG, "started slowly");
            }
        }
    }
}
