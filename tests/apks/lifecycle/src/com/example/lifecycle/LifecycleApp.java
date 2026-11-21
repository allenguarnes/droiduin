package com.example.lifecycle;

import android.app.Application;
import android.util.Log;

public class LifecycleApp extends Application {
    static final String TAG = "Lifecycle";

    @Override
    public void onCreate() {
        super.onCreate();
        Log.d(TAG, "Application.onCreate " + getPackageName()
                + " main=" + (getMainLooper() == android.os.Looper.myLooper()));
    }
}
