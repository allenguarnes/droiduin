package com.example.settings;

import android.app.Activity;
import android.app.LocaleConfig;
import android.app.LocaleManager;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.LocaleList;
import android.os.Looper;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.util.Log;
import android.util.TypedValue;

/**
 * Logs one line per creation with what the settings reach: night mode, font scale,
 * locales, the Material You accent, the DayNight theme's colorBackground and the clock
 * format; then checks Settings writes. Observes Secure.ui_night_mode and logs changes.
 *
 * <p>With {@code -Dsettings.locales}: logs the per-app languages (LocaleManager, the
 * configuration, a translated string, LocaleConfig) on each creation; with
 * {@code -Dsettings.locales=set}, the first creation also checks another package's languages
 * (com.example.hello, which it didn't install: denied) and the override LocaleConfig, then sets German, which recreates the Activity.
 */
public class MainActivity extends Activity {
    private static final String TAG = "Settings";
    private ContentObserver mObserver;
    private static boolean sLocalesSet;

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
        String locales = System.getProperty("settings.locales");
        if (locales != null) {
            locales(c, "set".equals(locales));
        }
    }

    private void locales(Configuration c, boolean set) {
        LocaleManager lm = getSystemService(LocaleManager.class);
        LocaleConfig config = new LocaleConfig(this);
        Log.d(TAG, "locale app=" + lm.getApplicationLocales().toLanguageTags()
                + " own=" + lm.getApplicationLocales(getPackageName()).toLanguageTags()
                + " config=" + c.getLocales().toLanguageTags()
                + " default=" + LocaleList.getDefault().toLanguageTags()
                + " system=" + lm.getSystemLocales().toLanguageTags()
                + " hello=" + getString(R.string.hello)
                + " supported=" + sorted(config.getSupportedLocales()) + "," + config.getStatus()
                + "," + config.getDefaultLocale());
        if (!set || sLocalesSet) {
            return;
        }
        sLocalesSet = true;
        String missing;
        try {
            missing = lm.getApplicationLocales("com.example.missing").toLanguageTags();
        } catch (IllegalArgumentException e) {
            missing = "IllegalArgument";
        }
        String other;
        try {
            other = lm.getApplicationLocales("com.example.hello").toLanguageTags();
        } catch (SecurityException e) {
            other = "Security";
        }
        lm.setOverrideLocaleConfig(new LocaleConfig(LocaleList.forLanguageTags("fr,de")));
        String override = sorted(lm.getOverrideLocaleConfig().getSupportedLocales())
                + "," + sorted(new LocaleConfig(this).getSupportedLocales())
                + "," + sorted(LocaleConfig.fromContextIgnoringOverride(this)
                        .getSupportedLocales());
        lm.setOverrideLocaleConfig(null);
        Log.d(TAG, "locale missing=" + missing + " other=" + other + " override=" + override
                + " removed=" + lm.getOverrideLocaleConfig());
        getApplicationContext().registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                LocaleList list = intent.getParcelableExtra(Intent.EXTRA_LOCALE_LIST);
                Log.d(TAG, "locale broadcast " + intent.getStringExtra(Intent.EXTRA_PACKAGE_NAME)
                        + " " + list.toLanguageTags());
            }
        }, new IntentFilter(Intent.ACTION_LOCALE_CHANGED), Context.RECEIVER_NOT_EXPORTED);
        lm.setApplicationLocales(LocaleList.forLanguageTags("de"));
        Log.d(TAG, "locale set app=" + lm.getApplicationLocales().toLanguageTags());
    }

    /** The tags of {@code list}, sorted. */
    private static String sorted(LocaleList list) {
        if (list == null) {
            return "null";
        }
        String[] tags = list.toLanguageTags().split(",");
        java.util.Arrays.sort(tags);
        return String.join("/", tags);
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
