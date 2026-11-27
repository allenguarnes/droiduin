package com.example.documents;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;

/** The app's own picker: logs that it opened and finishes, cancelled. */
public class OwnPicker extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Log.d(MainActivity.TAG, "own picker " + getIntent().getAction());
        setResult(RESULT_CANCELED);
        finish();
    }
}
