package com.example.system;

import android.content.Context;
import android.os.Environment;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Hard-coded Android paths opened with plain java.io reach the prefix: a file written through
 * /sdcard is the external storage directory's, /storage/emulated/0 and /storage/self/primary
 * show the same file, and /data/data/<package> is the app's data directory.
 */
final class AndroidPaths {
    static void log(Context context) throws IOException {
        File external = new File(Environment.getExternalStorageDirectory(), "paths.txt");
        try (FileOutputStream out = new FileOutputStream("/sdcard/paths.txt")) {
            out.write("sdcard".getBytes(StandardCharsets.UTF_8));
        }
        String viaStorage = new String(Files.readAllBytes(
                new File("/storage/emulated/0/paths.txt").toPath()), StandardCharsets.UTF_8);
        boolean primary = new File("/storage/self/primary/paths.txt").isFile();
        File data = new File("/data/data/" + context.getPackageName(), "paths.txt");
        try (FileOutputStream out = new FileOutputStream(data)) {
            out.write(1);
        }
        boolean dataDir = new File(context.getDataDir(), "paths.txt").isFile();
        Log.d(MainActivity.TAG, "androidPaths external=" + external.isFile() + " storage="
                + viaStorage + " primary=" + primary + " data=" + dataDir);
        external.delete();
        data.delete();
    }
}
