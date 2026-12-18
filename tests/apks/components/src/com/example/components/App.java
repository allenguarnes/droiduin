package com.example.components;

import android.app.Application;
import android.content.Context;
import android.util.Log;

/**
 * Logs where providers fall between attachBaseContext and onCreate, and what the app
 * context's layout inflater is bound to, and whether a context derived in attachBaseContext
 * (before the Application exists, as Firefox's locale wrapper) later finds the Application.
 */
public class App extends Application {
    static final String TAG = "Components";
    private Context mEarlyDerived;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        mEarlyDerived = base.createConfigurationContext(base.getResources().getConfiguration());
        Log.d(TAG, "app attachBaseContext");
    }

    @Override
    public void onCreate() {
        super.onCreate();
        // As AOSP, the app context's inflater is bound to the Application itself, so a
        // getResources() override applies to layouts it inflates.
        Log.d(TAG, "app onCreate inflater="
                + (android.view.LayoutInflater.from(this).getContext() == this)
                + " derivedApp=" + (mEarlyDerived.getApplicationContext() == this)
                + " ownApp=" + (getApplicationContext() == this));
    }
}
