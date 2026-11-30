package com.example.intents;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;

/** The second activity taking {@code com.example.intents.PICK}: logs that it started. */
public class ChoiceActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Log.d(MainActivity.TAG, "Choice.onCreate action=" + getIntent().getAction());
    }
}
