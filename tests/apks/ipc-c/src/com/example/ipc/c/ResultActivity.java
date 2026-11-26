package com.example.ipc.c;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

/** No UI: answers 42 with the "q" extra plus "!" and its caller's package, and finishes. */
public class ResultActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Log.d(EchoService.TAG, "ResultActivity for " + getIntent().getStringExtra("q"));
        setResult(42, new Intent().putExtra("echo", getIntent().getStringExtra("q") + "! from "
                + getCallingPackage()));
        finish();
    }
}
