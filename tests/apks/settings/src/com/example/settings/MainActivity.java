package com.example.settings;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.util.Log;
import android.util.TypedValue;

/**
 * Logs one line per creation with what the settings reach: night mode, font scale,
 * locales, the Material You accent, the DayNight theme's colorBackground and the clock
 * format; then checks Settings writes. Observes Secure.ui_night_mode and logs changes.
 */
public class MainActivity extends Activity {
    private static final String TAG = "Settings";
    private ContentObserver mObserver;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Configuration c = getResources().getConfiguration();
        TypedValue bg = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.colorBackground, bg, true);
        ContentResolver cr = getContentResolver();
        Log.d(TAG, "create night=" + c.isNightModeActive()
                + " fontScale=" + c.fontScale
                + " locales=" + c.getLocales().toLanguageTags()
                + " accent1_500=" + hex(getColor(android.R.color.system_accent1_500))
                + " neutral1_900=" + hex(getColor(android.R.color.system_neutral1_900))
                + " bg=" + hex(bg.data)
                + " time_12_24=" + Settings.System.getString(cr, Settings.System.TIME_12_24)
                + " is24=" + DateFormat.is24HourFormat(this)
                + " ui_night_mode=" + Settings.Secure.getInt(cr, "ui_night_mode", -1));

        boolean put = Settings.System.putString(cr, "droiduin_test", "7");
        Log.d(TAG, "put system=" + put + " read=" + Settings.System.getInt(cr, "droiduin_test", -1));
        try {
            Settings.Global.putInt(cr, Settings.Global.ADB_ENABLED, 1);
            Log.d(TAG, "put global allowed");
        } catch (SecurityException e) {
            Log.d(TAG, "put global denied");
        }

        mObserver = new ContentObserver(new Handler(Looper.getMainLooper())) {
            @Override
            public void onChange(boolean selfChange, Uri uri) {
                Log.d(TAG, "changed " + uri);
            }
        };
        cr.registerContentObserver(Settings.Secure.getUriFor("ui_night_mode"), false,
                mObserver);
    }

    @Override
    protected void onDestroy() {
        getContentResolver().unregisterContentObserver(mObserver);
        super.onDestroy();
    }

    private static String hex(int argb) {
        return String.format("#%08x", argb);
    }
}
