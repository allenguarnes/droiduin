package com.example.restricted.client;

import android.app.Activity;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;

/** Queries the host's provider once, logs what it got, and finishes. */
public class QueryActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        new Thread(new Runnable() {
            @Override
            public void run() {
                String got = "none";
                try (Cursor c = getContentResolver().query(
                        Uri.parse("content://com.example.restricted.data"), null, null, null,
                        null)) {
                    if (c != null && c.moveToFirst()) {
                        got = c.getCount() + " " + c.getString(0);
                    }
                } catch (RuntimeException e) {
                    got = e.toString();
                }
                Log.d("RestrictedClient", "query " + got);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        finish();
                    }
                });
            }
        }, "query").start();
    }
}
