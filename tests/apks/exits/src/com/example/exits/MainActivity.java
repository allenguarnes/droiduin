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
 * {@code crash} throws on start; {@code hang} blocks its main thread for good half a second
 * after starting (logging {@code D/Exits: hanging}); {@code kill} kills its own process
 * ({@code Process.killProcess(myPid())}, as apps' Exit buttons do) once it shows; a number of
 * milliseconds finishes after
 * that long (a clean exit); without the file it stays up. It first logs a debug and a warning
 * line with fake credentials in them, for the log tests (tests/framework/install.sh).
 */
public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String mode = mode();
        android.util.Log.d("Exits", "mode " + mode + ", Auth=ya29.PlantedFakeToken0123456789");
        android.util.Log.w("Exits", "Authorization: Bearer PlantedFakeToken0123456789");
        if (mode.equals("crash")) {
            throw new IllegalStateException("exits: crashing on start as asked");
        }
        TextView text = new TextView(this);
        text.setText("Exits: " + (mode.isEmpty() ? "stays up" : "ends in " + mode + " ms"));
        setContentView(text);
        if (mode.equals("hang")) {
            new Handler(getMainLooper()).postDelayed(() -> {
                android.util.Log.d("Exits", "hanging");
                android.os.SystemClock.sleep(Long.MAX_VALUE);
            }, 500);
        } else if (mode.equals("kill")) {
            new Handler(getMainLooper()).postDelayed(
                    () -> android.os.Process.killProcess(android.os.Process.myPid()), 1500);
        } else if (!mode.isEmpty()) {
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
