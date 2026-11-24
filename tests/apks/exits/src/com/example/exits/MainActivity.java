package com.example.exits;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.widget.TextView;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;

/**
 * Ends as {@code files/mode} in its data dir says, for the hub's launch states test:
 * {@code crash} throws on start; a number of milliseconds finishes after that long (a clean
 * exit); without the file it stays up.
 */
public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String mode = mode();
        if (mode.equals("crash")) {
            throw new IllegalStateException("exits: crashing on start as asked");
        }
        TextView text = new TextView(this);
        text.setText("Exits: " + (mode.isEmpty() ? "stays up" : "ends in " + mode + " ms"));
        setContentView(text);
        if (!mode.isEmpty()) {
            new Handler(getMainLooper()).postDelayed(this::finish, Long.parseLong(mode));
        }
    }

    private String mode() {
        File file = new File(getFilesDir(), "mode");
        byte[] bytes = new byte[64];
        try (FileInputStream in = new FileInputStream(file)) {
            int n = in.read(bytes);
            return n > 0 ? new String(bytes, 0, n, "UTF-8").trim() : "";
        } catch (IOException e) {
            return "";
        }
    }
}
