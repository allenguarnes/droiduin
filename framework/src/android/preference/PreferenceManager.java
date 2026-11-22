package android.preference;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.TypedArray;
import android.content.res.XmlResourceParser;
import android.util.TypedValue;

import org.xmlpull.v1.XmlPullParser;

/**
 * The static half of the (deprecated) framework PreferenceManager: the default
 * SharedPreferences file ({@code <package>_preferences}, as on Android) and
 * {@link #setDefaultValues}, which reads {@code android:key}/{@code android:defaultValue}
 * straight from the preference XML instead of inflating a Preference hierarchy. Instances
 * (PreferenceActivity/PreferenceFragment) are not supported; their members throw
 * {@link droiduin.NotImplemented}.
 */
@Deprecated public class PreferenceManager {
    @Deprecated public static final String KEY_HAS_SET_DEFAULT_VALUES = "_has_set_default_values";
    @Deprecated public static final String METADATA_KEY_PREFERENCES = "android.preference";
    PreferenceManager() {
    }
    @Deprecated public android.preference.PreferenceScreen createPreferenceScreen(android.content.Context p0) {
        throw new droiduin.NotImplemented("android.preference.PreferenceManager#createPreferenceScreen(android.content.Context)");
    }
    @Deprecated public android.preference.Preference findPreference(CharSequence p0) {
        throw new droiduin.NotImplemented("android.preference.PreferenceManager#findPreference(java.lang.CharSequence)");
    }
    @Deprecated public static android.content.SharedPreferences getDefaultSharedPreferences(android.content.Context p0) {
        return p0.getSharedPreferences(getDefaultSharedPreferencesName(p0), Context.MODE_PRIVATE);
    }
    @Deprecated public static String getDefaultSharedPreferencesName(android.content.Context p0) {
        return p0.getPackageName() + "_preferences";
    }
    @Deprecated public android.preference.PreferenceDataStore getPreferenceDataStore() {
        throw new droiduin.NotImplemented("android.preference.PreferenceManager#getPreferenceDataStore()");
    }
    @Deprecated public android.content.SharedPreferences getSharedPreferences() {
        throw new droiduin.NotImplemented("android.preference.PreferenceManager#getSharedPreferences()");
    }
    @Deprecated public int getSharedPreferencesMode() {
        throw new droiduin.NotImplemented("android.preference.PreferenceManager#getSharedPreferencesMode()");
    }
    @Deprecated public String getSharedPreferencesName() {
        throw new droiduin.NotImplemented("android.preference.PreferenceManager#getSharedPreferencesName()");
    }
    @Deprecated public boolean isStorageDefault() {
        throw new droiduin.NotImplemented("android.preference.PreferenceManager#isStorageDefault()");
    }
    @Deprecated public boolean isStorageDeviceProtected() {
        throw new droiduin.NotImplemented("android.preference.PreferenceManager#isStorageDeviceProtected()");
    }
    @Deprecated public static void setDefaultValues(android.content.Context p0, int p1, boolean p2) {
        setDefaultValues(p0, getDefaultSharedPreferencesName(p0), Context.MODE_PRIVATE, p1, p2);
    }
    @Deprecated public static void setDefaultValues(android.content.Context p0, String p1, int p2, int p3, boolean p4) {
        SharedPreferences marker = p0.getSharedPreferences(KEY_HAS_SET_DEFAULT_VALUES,
                Context.MODE_PRIVATE);
        if (!p4 && marker.getBoolean(KEY_HAS_SET_DEFAULT_VALUES, false)) {
            return;
        }
        SharedPreferences prefs = p0.getSharedPreferences(p1, p2);
        SharedPreferences.Editor editor = prefs.edit();
        try (XmlResourceParser parser = p0.getResources().getXml(p3)) {
            readDefaults(p0, parser, prefs, editor);
        } catch (java.io.IOException | org.xmlpull.v1.XmlPullParserException e) {
            throw new android.view.InflateException("Error reading preference defaults", e);
        }
        editor.apply();
        marker.edit().putBoolean(KEY_HAS_SET_DEFAULT_VALUES, true).apply();
    }

    private static final int[] KEY_DEFAULT = {
        android.R.attr.key, android.R.attr.defaultValue,
    };

    /**
     * Puts each element's {@code android:defaultValue} under its {@code android:key} unless
     * the key is already set. The stored type follows the value's type, except that text
     * preferences (EditText, List) always store strings and multi-select lists store the
     * string set of the referenced array, as their {@code onGetDefaultValue} does.
     */
    private static void readDefaults(Context context, XmlResourceParser parser,
            SharedPreferences prefs, SharedPreferences.Editor editor)
            throws java.io.IOException, org.xmlpull.v1.XmlPullParserException {
        android.content.res.Resources res = context.getResources();
        for (int type = parser.next(); type != XmlPullParser.END_DOCUMENT; type = parser.next()) {
            if (type != XmlPullParser.START_TAG) {
                continue;
            }
            TypedArray a = res.obtainAttributes(parser, KEY_DEFAULT);
            try {
                String key = a.getString(0);
                if (key == null || !a.hasValue(1) || prefs.contains(key)) {
                    continue;
                }
                String tag = parser.getName();
                if (tag.endsWith("MultiSelectListPreference")) {
                    int id = a.getResourceId(1, 0);
                    if (id != 0) {
                        editor.putStringSet(key, new java.util.HashSet<>(
                                java.util.Arrays.asList(res.getStringArray(id))));
                    }
                } else if (tag.endsWith("EditTextPreference") || tag.endsWith("ListPreference")) {
                    editor.putString(key, a.getString(1));
                } else {
                    int valueType = a.getType(1);
                    if (valueType == TypedValue.TYPE_INT_BOOLEAN) {
                        editor.putBoolean(key, a.getBoolean(1, false));
                    } else if (valueType >= TypedValue.TYPE_FIRST_INT
                            && valueType <= TypedValue.TYPE_LAST_INT) {
                        editor.putInt(key, a.getInt(1, 0));
                    } else if (valueType == TypedValue.TYPE_FLOAT) {
                        editor.putFloat(key, a.getFloat(1, 0));
                    } else {
                        editor.putString(key, a.getString(1));
                    }
                }
            } finally {
                a.recycle();
            }
        }
    }
    @Deprecated public void setPreferenceDataStore(android.preference.PreferenceDataStore p0) {
        throw new droiduin.NotImplemented("android.preference.PreferenceManager#setPreferenceDataStore(android.preference.PreferenceDataStore)");
    }
    @Deprecated public void setSharedPreferencesMode(int p0) {
        throw new droiduin.NotImplemented("android.preference.PreferenceManager#setSharedPreferencesMode(int)");
    }
    @Deprecated public void setSharedPreferencesName(String p0) {
        throw new droiduin.NotImplemented("android.preference.PreferenceManager#setSharedPreferencesName(java.lang.String)");
    }
    @Deprecated public void setStorageDefault() {
        throw new droiduin.NotImplemented("android.preference.PreferenceManager#setStorageDefault()");
    }
    @Deprecated public void setStorageDeviceProtected() {
        throw new droiduin.NotImplemented("android.preference.PreferenceManager#setStorageDeviceProtected()");
    }
    @Deprecated public static interface OnActivityDestroyListener {
        @Deprecated public void onActivityDestroy();
    }
    @Deprecated public static interface OnActivityResultListener {
        @Deprecated public boolean onActivityResult(int p0, int p1, android.content.Intent p2);
    }
    @Deprecated public static interface OnActivityStopListener {
        @Deprecated public void onActivityStop();
    }
}
