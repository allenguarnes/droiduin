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
 * Logs the input method apps see (Settings.Secure, InputMethodManager, PackageManager).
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

        // A partial update, as apps set their language (YouTube): only the locales are
        // defined (the current ones), so night mode and font scale stay.
        android.content.res.Resources appRes = getApplicationContext().getResources();
        Configuration partial = new Configuration();
        partial.setLocales(appRes.getConfiguration().getLocales());
        appRes.updateConfiguration(partial, appRes.getDisplayMetrics());
        Configuration after = appRes.getConfiguration();
        android.app.UiModeManager ui = getSystemService(android.app.UiModeManager.class);
        // The Activity's own Resources (YouTube sets its Activity's night mode to "no", edited
        // in place, and reads the system's from the application): the application's stay.
        // Set back after the log line, for the snapshot.
        Configuration own = getResources().getConfiguration();
        int uiMode = own.uiMode;
        own.uiMode = (uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | Configuration.UI_MODE_NIGHT_NO;
        getResources().updateConfiguration(own, getResources().getDisplayMetrics());
        Log.d(TAG, "partial update night=" + after.isNightModeActive()
                + " fontScale=" + after.fontScale + " manager=" + ui.getNightMode()
                + " activity=" + getResources().getConfiguration().isNightModeActive()
                + " app=" + appRes.getConfiguration().isNightModeActive());
        own.uiMode = uiMode;
        getResources().updateConfiguration(own, getResources().getDisplayMetrics());

        boolean put = Settings.System.putString(cr, "droiduin_test", "7");
        Log.d(TAG, "put system=" + put + " read=" + Settings.System.getInt(cr, "droiduin_test", -1));
        try {
            Settings.Global.putInt(cr, Settings.Global.ADB_ENABLED, 1);
            Log.d(TAG, "put global allowed");
        } catch (SecurityException e) {
            Log.d(TAG, "put global denied");
        }

        ime(cr);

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

    /** The input method: its settings, InputMethodManager's view and its package's. */
    private void ime(ContentResolver cr) {
        String id = Settings.Secure.getString(cr, Settings.Secure.DEFAULT_INPUT_METHOD);
        String subtypeSetting = Settings.Secure.getString(cr,
                Settings.Secure.SELECTED_INPUT_METHOD_SUBTYPE);
        String write;
        try {
            Settings.Secure.putString(cr, Settings.Secure.DEFAULT_INPUT_METHOD, "x/.Y");
            write = "allowed";
        } catch (SecurityException e) {
            write = "denied";
        }
        Log.d(TAG, "ime default=" + id
                + " enabled=" + Settings.Secure.getString(cr, Settings.Secure.ENABLED_INPUT_METHODS)
                + " history=" + Settings.Secure.getString(cr, "input_methods_subtype_history")
                        .equals(id + ";" + subtypeSetting)
                + " write=" + write);
        android.view.inputmethod.InputMethodManager imm =
                getSystemService(android.view.inputmethod.InputMethodManager.class);
        android.view.inputmethod.InputMethodInfo info = imm.getCurrentInputMethodInfo();
        android.view.inputmethod.InputMethodSubtype st = imm.getCurrentInputMethodSubtype();
        android.content.pm.PackageManager pm = getPackageManager();
        Log.d(TAG, "ime list=" + imm.getInputMethodList().size()
                + " enabled=" + imm.getEnabledInputMethodList().get(0).getId()
                + " current=" + info.getId() + " " + info.getPackageName() + " "
                + info.getServiceName() + " label=" + info.loadLabel(pm)
                + " settings=" + info.getSettingsActivity()
                + " subtypes=" + info.getSubtypeCount()
                + " enabledSubtypes=" + imm.getEnabledInputMethodSubtypeList(info, true).size()
                + " subtype=" + st.getLocale() + "/" + st.getLanguageTag() + "/" + st.getMode()
                + " ascii=" + st.isAsciiCapable()
                + " setting=" + String.valueOf(st.hashCode()).equals(subtypeSetting));
        java.util.List<android.content.pm.ResolveInfo> found = pm.queryIntentServices(
                new Intent(android.view.inputmethod.InputMethod.SERVICE_INTERFACE),
                android.content.pm.PackageManager.GET_META_DATA);
        android.content.pm.ServiceInfo si = found.get(0).serviceInfo;
        String app;
        try {
            android.content.pm.ApplicationInfo ai = pm.getApplicationInfo(si.packageName, 0);
            app = pm.getApplicationLabel(ai) + " system="
                    + ((ai.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0);
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            app = "missing";
        }
        boolean bound = bindService(new Intent().setComponent(info.getComponent()),
                new android.content.ServiceConnection() {
                    @Override
                    public void onServiceConnected(android.content.ComponentName n,
                            android.os.IBinder b) {
                        Log.d(TAG, "ime connected");
                    }

                    @Override
                    public void onServiceDisconnected(android.content.ComponentName n) {
                    }
                }, Context.BIND_AUTO_CREATE);
        Log.d(TAG, "ime query=" + found.size() + " " + si.packageName + "/" + si.name
                + " permission=" + si.permission
                + " meta=" + si.metaData.containsKey("android.view.im")
                + " app=" + app + " bind=" + bound);
        imm.showInputMethodPicker();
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
