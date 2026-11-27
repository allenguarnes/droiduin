package com.example.state;

import android.app.Activity;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Saved-state check: each Button click counts (kept in the instance state Bundle) and appends
 * an "x" to the EditText (kept by the EditText's own saved state). Every onCreate logs the
 * restored values, the inflated layout's orientation, the density, the app's own locale (set
 * on its Resources at the first create) and the retained object; a ScrollView keeps its
 * position ({@link #watchScroll}). The app does not opt in to
 * OnBackInvokedCallbacks, so the one it registers (as AndroidX does on API 33+) is ignored and
 * Back reaches onBackPressed.
 */
public class MainActivity extends Activity {
    private int clicks;
    private EditText edit;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        watchScroll(savedInstanceState != null);
        if (savedInstanceState != null) {
            clicks = savedInstanceState.getInt("clicks");
        } else {
            // An app's own language, set on its Resources as many apps do: window size and
            // density changes keep it.
            android.content.res.Resources app = getApplicationContext().getResources();
            android.content.res.Configuration c =
                    new android.content.res.Configuration(app.getConfiguration());
            c.setLocale(java.util.Locale.FRANCE);
            app.updateConfiguration(c, app.getDisplayMetrics());
        }
        edit = (EditText) findViewById(R.id.edit);
        edit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                Log.d("State", "text " + s + " sel=" + edit.getSelectionStart() + ","
                        + edit.getSelectionEnd());
            }
        });
        CompoundButton.OnCheckedChangeListener log = new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton v, boolean isChecked) {
                Log.d("State", "checked " + getResources().getResourceEntryName(v.getId()) + "="
                        + isChecked);
            }
        };
        ((CompoundButton) findViewById(R.id.check)).setOnCheckedChangeListener(log);
        ((CompoundButton) findViewById(R.id.sw)).setOnCheckedChangeListener(log);
        ((CompoundButton) findViewById(R.id.toggle)).setOnCheckedChangeListener(log);
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                new android.window.OnBackInvokedCallback() {
                    @Override
                    public void onBackInvoked() {
                        Log.d("State", "back callback");
                    }
                });
        findViewById(R.id.button).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                clicks++;
                edit.append("x");
                Log.d("State", "click " + clicks);
            }
        });
    }

    /**
     * The ScrollView keeps its position in its own saved state: the first create scrolls it to
     * 50 px after its first layout, every relaunch logs where its first layout put it.
     */
    private void watchScroll(final boolean restored) {
        final ScrollView scroll = (ScrollView) findViewById(R.id.scroll);
        scroll.getViewTreeObserver().addOnGlobalLayoutListener(
                new ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override
                    public void onGlobalLayout() {
                        scroll.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                        if (restored) {
                            Log.d("State", "scroll restored " + scroll.getScrollY()
                                    + " density=" + getResources().getDisplayMetrics().density);
                        } else {
                            scroll.scrollTo(0, 50);
                            Log.d("State", "scroll set " + scroll.getScrollY());
                        }
                    }
                });
    }

    @Override
    protected void onPostCreate(Bundle savedInstanceState) {
        super.onPostCreate(savedInstanceState);
        // After onRestoreInstanceState: the views hold their restored state now.
        Log.d("State", "create saved=" + (savedInstanceState != null)
                + " layout=" + ((TextView) findViewById(R.id.orientation)).getText()
                + " density=" + getResources().getDisplayMetrics().density
                + " locale=" + getApplicationContext().getResources().getConfiguration()
                        .getLocales().get(0).toLanguageTag()
                + " clicks=" + clicks + " edit=" + edit.getText()
                + " retained=" + getLastNonConfigurationInstance()
                + " check=" + checked(R.id.check) + " switch=" + checked(R.id.sw)
                + " toggle=" + checked(R.id.toggle) + " radio="
                + getResources().getResourceEntryName(
                        ((RadioGroup) findViewById(R.id.radio)).getCheckedRadioButtonId()));
    }

    private boolean checked(int id) {
        return ((CompoundButton) findViewById(id)).isChecked();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt("clicks", clicks);
    }

    @Override
    public void onBackPressed() {
        Log.d("State", "onBackPressed");
        super.onBackPressed();
    }

    @Override
    public Object onRetainNonConfigurationInstance() {
        return "kept" + clicks;
    }
}
