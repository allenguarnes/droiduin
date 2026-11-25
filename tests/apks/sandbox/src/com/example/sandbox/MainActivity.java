package com.example.sandbox;

import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Probes what the app sees, from Java and from its native library (jni/probe.c), and logs
 * one line per probe (tag Sandbox) for tests/framework/sandbox.sh, then finishes. Extras:
 * {@code secret} (a host file), {@code home} (the host home), {@code bus} (a private bus
 * socket outside the sandbox). The intent's data, if any, is an "open with" file. With
 * the {@code stay} extra it waits for a second "open with" (onNewIntent), logs that file
 * and finishes then; when that intent has a {@code mark} extra, it first writes it to the
 * system setting {@code sandbox_mark} (a request to the sandbox's host process).
 */
public class MainActivity extends Activity {
    static final String TAG = "Sandbox";

    static {
        System.loadLibrary("sandboxprobe");
    }

    static native String nativeRead(String path);

    static native String nativeWrite(String path, String text);

    static native String nativeList(String dir);

    static native String nativeDbus(String socket, String dest, String path, String iface,
            String member);

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String secret = getIntent().getStringExtra("secret");
        String home = getIntent().getStringExtra("home");
        String bus = getIntent().getStringExtra("bus");

        Log.d(TAG, "secret java=" + javaRead(secret) + " native=" + nativeRead(secret));
        String[] list = new File(home).list();
        Log.d(TAG, "home java=" + (list == null ? "null" : list.length) + " native="
                + nativeList(home));

        String dl = "/sdcard/Download/";
        new File(dl).mkdirs();
        Log.d(TAG, "download write=" + javaWrite(dl + "java.txt", "j") + ","
                + nativeWrite(dl + "native.txt", "n") + " read=" + javaRead(dl + "native.txt")
                + "," + nativeRead(dl + "java.txt"));

        File ext = getExternalFilesDir(null);
        String extWrite = javaWrite(new File(ext, "ext.txt").getPath(), "x");
        Log.d(TAG, "extfiles write=" + extWrite + " native=" + nativeRead(
                "/sdcard/Android/data/com.example.sandbox/files/ext.txt"));

        // An expansion file the test placed in the prefix's data/media/0, also by a path
        // built by hand (through android.system.Os, which maps Android paths); other apps'
        // OBB dirs are hidden.
        String obb = "/sdcard/Android/obb/com.example.sandbox/main.1.obb";
        Log.d(TAG, "obb java=" + javaRead(new File(getObbDir(), "main.1.obb").getPath())
                + " os=" + osRead(obb) + " native=" + nativeRead(obb)
                + " others=" + nativeList("/sdcard/Android/obb"));

        Log.d(TAG, "permission storage=" + (checkSelfPermission(
                "android.permission.READ_EXTERNAL_STORAGE") == 0 ? "granted" : "denied"));

        Uri data = getIntent().getData();
        if (data != null) {
            Log.d(TAG, "opened " + data.getScheme() + " java=" + javaRead(data.getPath())
                    + " native=" + nativeRead(data.getPath()));
        }

        String proxied = System.getenv("DROIDUIN_NOTIFICATIONS_BUS");
        String socket = proxied != null ? proxied.replace("unix:path=", "") : "";
        String n = "org.freedesktop.Notifications";
        Log.d(TAG, "dbus allowed=" + nativeDbus(socket, n, "/org/freedesktop/Notifications", n,
                "GetCapabilities") + " refused=" + nativeDbus(socket, "org.example.Secret",
                "/", "org.example.Secret", "Get") + " direct=" + nativeDbus(bus, n,
                "/org/freedesktop/Notifications", n, "GetCapabilities"));
        if (getIntent().getStringExtra("stay") == null) {
            finish();
        }
    }

    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        String mark = intent.getStringExtra("mark");
        if (mark != null) {
            Log.d(TAG, "mark put=" + android.provider.Settings.System.putString(
                    getContentResolver(), "sandbox_mark", mark));
        }
        Uri data = intent.getData();
        String path = data != null ? data.getPath() : "";
        Log.d(TAG, "reopened java=" + javaRead(path) + " native=" + nativeRead(path));
        finish();
    }

    private static String javaRead(String path) {
        try (FileInputStream in = new FileInputStream(path)) {
            byte[] b = new byte[512];
            int n = in.read(b);
            return n < 0 ? "" : new String(b, 0, n, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return e.getClass().getSimpleName();
        }
    }

    /** The start of file {@code path} read with android.system.Os, else the exception. */
    private static String osRead(String path) {
        try {
            java.io.FileDescriptor fd = Os.open(path, OsConstants.O_RDONLY, 0);
            try {
                byte[] b = new byte[512];
                int n = Os.read(fd, b, 0, b.length);
                return new String(b, 0, Math.max(n, 0), StandardCharsets.UTF_8);
            } finally {
                Os.close(fd);
            }
        } catch (Exception e) {
            return e.getClass().getSimpleName();
        }
    }

    private static String javaWrite(String path, String text) {
        try (FileOutputStream out = new FileOutputStream(path)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
            return "ok";
        } catch (Exception e) {
            return e.getClass().getSimpleName();
        }
    }
}
