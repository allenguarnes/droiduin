package com.example.widgets;

import android.app.Activity;
import android.os.Bundle;
import android.widget.ArrayAdapter;
import android.widget.Spinner;

/** Buttons, inputs, compound buttons, progress and a Spinner; one subclass per theme. */
public class ControlsActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.controls);
        Spinner spinner = (Spinner) findViewById(R.id.spinner);
        ArrayAdapter<CharSequence> adapter = ArrayAdapter.createFromResource(this,
                R.array.choices, android.R.layout.simple_spinner_item);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
    }

    /** Theme.DeviceDefault.Light. */
    public static class DeviceDefaultLight extends ControlsActivity {}

    /** Theme.DeviceDefault (dark). */
    public static class DeviceDefaultDark extends ControlsActivity {}

    /** Theme.Material (dark). */
    public static class MaterialDark extends ControlsActivity {}
}
