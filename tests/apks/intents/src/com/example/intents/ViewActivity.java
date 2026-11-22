package com.example.intents;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;

/**
 * singleTop VIEW handler: logs each intent's data, type, extras, and the first line of a
 * {@code file:} URI's content. {@code myscheme://quit} ends the app.
 */
public class ViewActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Log.d(MainActivity.TAG, "View.onCreate pid=" + android.os.Process.myPid() + " "
                + describe(getIntent()));
        quitOn(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        Log.d(MainActivity.TAG, "View.onNewIntent pid=" + android.os.Process.myPid() + " "
                + describe(intent));
        quitOn(intent);
    }

    private void quitOn(Intent intent) {
        if ("myscheme://quit".equals(intent.getDataString())) {
            finishAffinity();
        }
    }

    private String describe(Intent intent) {
        String text = "";
        if (intent.getData() != null && "file".equals(intent.getData().getScheme())) {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(
                    getContentResolver().openInputStream(intent.getData()), "UTF-8"))) {
                text = " text=" + r.readLine();
            } catch (Exception e) {
                text = " text=" + e;
            }
        }
        return "data=" + intent.getDataString() + " type=" + intent.getType() + " n="
                + intent.getIntExtra("n", -1) + " s=" + intent.getStringExtra("s") + text;
    }
}
