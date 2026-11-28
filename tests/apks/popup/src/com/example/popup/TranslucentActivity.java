package com.example.popup;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.util.Log;

/**
 * A translucent Activity (its theme's window background is transparent) over the main one,
 * showing an AlertDialog on its theme's alertDialogTheme, which dims by 0.32: both Activities
 * show through the dim, darkened once. Logs when the dialog is shown.
 */
public class TranslucentActivity extends Activity {
    private static final String TAG = "Popup";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        new AlertDialog.Builder(this).setTitle("Over translucent").setMessage("Dimmed once")
                .setPositiveButton("OK", null).show();
        Log.d(TAG, "translucent dialog shown");
    }
}
