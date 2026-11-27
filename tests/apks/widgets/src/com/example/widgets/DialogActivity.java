package com.example.widgets;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.widget.TextView;

/** An AlertDialog (title, message, three buttons) over a plain Activity. */
public class DialogActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        TextView t = new TextView(this);
        t.setText("Behind the dialog");
        setContentView(t);
        new AlertDialog.Builder(this)
                .setTitle("Dialog title")
                .setMessage("A message long enough to wrap onto a second line inside the dialog.")
                .setPositiveButton("OK", null)
                .setNegativeButton("Cancel", null)
                .setNeutralButton("Later", null)
                .show();
    }

    /** Theme.DeviceDefault.Light. */
    public static class DeviceDefault extends DialogActivity {}
}
