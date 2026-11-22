package com.example.components;

import android.app.Application;
import android.content.Context;
import android.util.Log;

/** Logs where providers fall between attachBaseContext and onCreate. */
public class App extends Application {
    static final String TAG = "Components";

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        Log.d(TAG, "app attachBaseContext");
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Log.d(TAG, "app onCreate");
    }
}
