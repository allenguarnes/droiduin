package com.example.components;

import android.app.Application;
import android.content.Context;
import android.util.Log;

/**
 * Logs where providers fall between attachBaseContext and onCreate, and what the app
 * context's layout inflater is bound to.
 */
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
        // As AOSP, the app context's inflater is bound to the Application itself, so a
        // getResources() override applies to layouts it inflates.
        Log.d(TAG, "app onCreate inflater="
                + (android.view.LayoutInflater.from(this).getContext() == this));
    }
}
