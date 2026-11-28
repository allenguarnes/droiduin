package com.example.exec;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import java.io.BufferedReader;
import java.io.InputStreamReader;

/** Runs {@code exec.command} in the app's sandbox, logs its output and exit status, finishes. */
public class MainActivity extends Activity {
    private static final String TAG = "Exec";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String command = System.getProperty("exec.command", "");
        try {
            Process p = new ProcessBuilder(command.split(" ")).redirectErrorStream(true).start();
            BufferedReader out = new BufferedReader(new InputStreamReader(p.getInputStream()));
            for (String line; (line = out.readLine()) != null; ) Log.d(TAG, line);
            Log.d(TAG, "exit " + p.waitFor());
        } catch (Exception e) {
            Log.d(TAG, "failed " + e);
        }
        finish();
    }
}
