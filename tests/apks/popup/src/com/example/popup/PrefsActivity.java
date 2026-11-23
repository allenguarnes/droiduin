package com.example.popup;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.preference.CheckBoxPreference;
import android.preference.EditTextPreference;
import android.preference.ListPreference;
import android.preference.MultiSelectListPreference;
import android.preference.Preference;
import android.preference.PreferenceActivity;
import android.preference.PreferenceFragment;
import android.preference.PreferenceGroup;
import android.preference.PreferenceManager;
import android.preference.PreferenceScreen;
import android.preference.SwitchPreference;
import android.util.Log;
import android.widget.ListView;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The android.preference test: res/xml/prefs.xml (a checkbox with on/off summaries, an
 * EditTextPreference depending on it, a ListPreference with a %s summary, a switch, a
 * multi-select list and a nested PreferenceScreen with a RingtonePreference), logged with tag
 * "Prefs".
 *
 * <p>With -Dpopup.prefs=probe (no input): the legacy single-list mode. setDefaultValues fills
 * the defaults from the XML (once: a second call without readAgain keeps a changed value),
 * the hierarchy is inflated, then rows are clicked through the ListView (the checkbox through
 * its change listener, persisted, its dependent disabled and enabled again) and values set
 * from code (switch, list with its summary, edit text, multi-select), each change reaching the
 * OnSharedPreferenceChangeListener. The window stays up for a snapshot.
 *
 * <p>With -Dpopup.prefs=live: the headers mode. The General header opens GeneralFragment
 * (prefs.xml) in place (single pane); its listeners log every change and click, and Back
 * returns from it to the headers.
 */
public class PrefsActivity extends PreferenceActivity {
    static final String TAG = "Prefs";
    private static final boolean PROBE = "probe".equals(System.getProperty("popup.prefs"));

    private final SharedPreferences.OnSharedPreferenceChangeListener mPrefListener =
            new SharedPreferences.OnSharedPreferenceChangeListener() {
                @Override
                public void onSharedPreferenceChanged(SharedPreferences p, String key) {
                    Log.d(TAG, "stored " + key + "=" + p.getAll().get(key));
                }
            };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        PreferenceManager.getDefaultSharedPreferences(this)
                .registerOnSharedPreferenceChangeListener(mPrefListener);
        if (PROBE) {
            probeDefaults();
            addPreferencesFromResource(R.xml.prefs);
            listen(getPreferenceScreen());
            // Rows are clickable once the list is bound (posted by addPreferencesFromResource).
            getListView().post(new Runnable() {
                @Override
                public void run() {
                    probe();
                }
            });
        }
    }

    @Override
    public void onBuildHeaders(List<Header> target) {
        if (!PROBE) {
            loadHeadersFromResource(R.xml.headers, target);
            Log.d(TAG, "headers " + target.size() + " " + target.get(0).getTitle(getResources())
                    + " multiPane=" + onIsMultiPane());
        }
    }

    @Override
    protected boolean isValidFragment(String fragmentName) {
        return GeneralFragment.class.getName().equals(fragmentName);
    }

    @Override
    public void onBackPressed() {
        Log.d(TAG, "back headers=" + hasHeaders());
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        PreferenceManager.getDefaultSharedPreferences(this)
                .unregisterOnSharedPreferenceChangeListener(mPrefListener);
        Log.d(TAG, "destroyed");
        super.onDestroy();
    }

    /** The fragment of the General header. */
    public static class GeneralFragment extends PreferenceFragment {
        @Override
        public void onCreate(Bundle savedInstanceState) {
            super.onCreate(savedInstanceState);
            addPreferencesFromResource(R.xml.prefs);
            listen(getPreferenceScreen());
            Log.d(TAG, "fragment from=" + getArguments().getString("from") + " prefs="
                    + getPreferenceScreen().getPreferenceCount());
        }
    }

    /** Logs every change (the color list refuses red) and click of the hierarchy. */
    static void listen(PreferenceGroup group) {
        for (int i = 0; i < group.getPreferenceCount(); i++) {
            Preference p = group.getPreference(i);
            p.setOnPreferenceChangeListener(new Preference.OnPreferenceChangeListener() {
                @Override
                public boolean onPreferenceChange(Preference pref, Object value) {
                    boolean ok = !"r".equals(value);
                    Log.d(TAG, "change " + pref.getKey() + "=" + value + (ok ? "" : " refused"));
                    return ok;
                }
            });
            p.setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(Preference pref) {
                    Log.d(TAG, "click " + pref.getKey());
                    return false;
                }
            });
            if (p instanceof PreferenceGroup) {
                listen((PreferenceGroup) p);
            }
        }
    }

    private void probeDefaults() {
        PreferenceManager.setDefaultValues(this, R.xml.prefs, false);
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
        Log.d(TAG, "defaults " + sorted(prefs.getAll()));
        prefs.edit().putString("name", "Zed").commit();
        PreferenceManager.setDefaultValues(this, R.xml.prefs, false);
        PreferenceManager.setDefaultValues(this, R.xml.prefs, true);
        Log.d(TAG, "defaults again name=" + prefs.getString("name", null));
        prefs.edit().putString("name", "Ann").commit();
    }

    private void probe() {
        PreferenceScreen root = getPreferenceScreen();
        CheckBoxPreference sync = (CheckBoxPreference) findPreference("sync");
        EditTextPreference name = (EditTextPreference) findPreference("name");
        ListPreference color = (ListPreference) findPreference("color");
        SwitchPreference wifi = (SwitchPreference) findPreference("wifi");
        MultiSelectListPreference days = (MultiSelectListPreference) findPreference("days");
        PreferenceScreen nested = (PreferenceScreen) findPreference("nested");
        SharedPreferences prefs = getPreferenceManager().getSharedPreferences();
        ListView list = getListView();
        Log.d(TAG, "inflated root=" + root.getPreferenceCount() + " rows=" + list.getCount()
                + " nested=" + nested.getPreferenceCount() + ","
                + findPreference("debug").getClass().getSimpleName() + " sync="
                + sync.isChecked() + "," + sync.getSummaryOn() + "/" + sync.getSummaryOff()
                + " name=" + name.getText() + "," + name.isEnabled() + " color="
                + color.getValue() + "," + color.getSummary() + " days="
                + new TreeSet<>(days.getValues()) + " file="
                + getPreferenceManager().getSharedPreferencesName());

        // Row 1 is Sync (row 0 its category): a click through the list's item click.
        list.performItemClick(null, 1, 0);
        Log.d(TAG, "sync clicked checked=" + sync.isChecked() + " stored="
                + prefs.getBoolean("sync", true) + " nameEnabled=" + name.isEnabled());
        list.performItemClick(null, 1, 0);
        Log.d(TAG, "sync clicked checked=" + sync.isChecked() + " nameEnabled="
                + name.isEnabled());

        wifi.setChecked(true);
        color.setValue("b");
        name.setText("Bob");
        days.setValues(new TreeSet<>(Arrays.asList("tue")));
        Log.d(TAG, "set wifi=" + prefs.getBoolean("wifi", false) + " color="
                + prefs.getString("color", null) + "," + color.getSummary() + ","
                + color.getEntry() + " name=" + prefs.getString("name", null) + " days="
                + prefs.getStringSet("days", null));
    }

    private static Map<String, ?> sorted(Map<String, ?> all) {
        TreeMap<String, Object> m = new TreeMap<>();
        for (Map.Entry<String, ?> e : all.entrySet()) {
            Object v = e.getValue();
            m.put(e.getKey(), v instanceof java.util.Set ? new TreeSet<>((java.util.Set<?>) v) : v);
        }
        return m;
    }
}
