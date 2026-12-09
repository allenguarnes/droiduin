package com.example.credentials.provider;

import android.app.Application;
import android.os.SystemClock;
import android.util.Log;

/**
 * A large provider app's cold start (Bitwarden's dependency injection and vault setup, here
 * also a whole JVM start): its Application takes longer than AOSP's 3 s per provider call
 * before the provider's binder can be handed out.
 */
public class SlowStart extends Application {
    static final long START_MS = 4_000;

    @Override
    public void onCreate() {
        super.onCreate();
        if (getPackageName().equals(getProcessName())) {
            SystemClock.sleep(START_MS);
            Log.d(KeysService.TAG, "started slowly");
        }
    }
}
