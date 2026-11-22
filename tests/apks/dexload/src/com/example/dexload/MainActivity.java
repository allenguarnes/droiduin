package com.example.dexload;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import dalvik.system.BaseDexClassLoader;
import dalvik.system.DelegateLastClassLoader;
import dalvik.system.DexClassLoader;
import dalvik.system.DexFile;
import dalvik.system.InMemoryDexClassLoader;
import dalvik.system.PathClassLoader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.List;

/**
 * Loads the plugin dex from assets at runtime with each dalvik.system loader and logs what
 * it sees; the test compares the lines. Timings go to a separate line.
 */
public class MainActivity extends Activity {
    static final String TAG = "DexLoad";
    static final String PLUGIN = "com.example.dexload.Plugin";

    /** The app's own Greeter, handed to the plugin. */
    static final class AppGreeter implements Greeter {
        @Override
        public String name() {
            return "app";
        }

        @Override
        public String greet(Greeter other) {
            return "hi " + other.name();
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            run();
        } catch (Exception e) {
            Log.e(TAG, "failed", e);
        }
        finish();
    }

    private void run() throws Exception {
        File files = getFilesDir();
        File dex = copy("plugin.dex", files);
        File jar = copy("plugin.jar", files);
        File libs = new File(files, "libs");
        libs.mkdirs();
        new FileOutputStream(new File(libs, "libfoo.so")).close();
        ClassLoader app = getClassLoader();
        Log.d(TAG, "app pathLoader=" + (app instanceof PathClassLoader) + " path="
                + app.toString().contains("DexPathList[[zip file \"") + " lib="
                + ((BaseDexClassLoader) app).findLibrary("none"));

        long t0 = System.nanoTime();
        DexClassLoader dcl = new DexClassLoader(jar.getPath(), null, libs.getPath(), app);
        long dclNs = System.nanoTime() - t0;
        Class<?> c = dcl.loadClass(PLUGIN);
        Object plugin = c.getDeclaredConstructor().newInstance();
        Log.d(TAG, "dex reflect=" + c.getMethod("name").invoke(plugin) + " iface="
                + ((Greeter) plugin).greet(new AppGreeter()) + " own=" + (c.getClassLoader() == dcl)
                + " greeter=" + (dcl.loadClass("com.example.dexload.Greeter") == Greeter.class));
        URL url = dcl.getResource("plugin/hello.txt");
        Log.d(TAG, "resource " + new String(read(url.openStream()), "UTF-8").trim() + " missing="
                + dcl.getResource("plugin/none.txt") + " lib="
                + dcl.findLibrary("foo").endsWith("/files/libs/libfoo.so") + " noLib="
                + dcl.findLibrary("bar"));
        Log.d(TAG, "toString " + dcl.toString().replace(files.getPath(), "<files>"));
        // The translated jar's entries, served from its mapping.
        URL own = app.getResource("com/example/dexload/MainActivity.class");
        java.net.URLConnection conn = own.openConnection();
        byte[] cls = read(conn.getInputStream());
        int classUrls = java.util.Collections.list(
                dcl.getResources(PLUGIN.replace('.', '/') + ".class")).size();
        Log.d(TAG, "classResource magic=" + Integer.toHexString(((cls[0] & 0xff) << 24)
                | ((cls[1] & 0xff) << 16) | ((cls[2] & 0xff) << 8) | (cls[3] & 0xff))
                + " length=" + (conn.getContentLengthLong() == cls.length)
                + " jar=" + own.toString().startsWith("jar:file:")
                + " dir=" + (app.getResource("com/example/dexload/") != null)
                + " noDir=" + app.getResource("com/example/nope/")
                + " plugin=" + classUrls);

        byte[] bytes = read(getAssets().open("plugin.dex"));
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        t0 = System.nanoTime();
        InMemoryDexClassLoader mem = new InMemoryDexClassLoader(buffer, app);
        long memNs = System.nanoTime() - t0;
        Greeter g = (Greeter) mem.loadClass(PLUGIN).getDeclaredConstructor().newInstance();
        Log.d(TAG, "memory " + g.greet(new AppGreeter()) + " position=" + buffer.position()
                + " " + mem.toString());

        DelegateLastClassLoader last = new DelegateLastClassLoader(dex.getPath(), app);
        g = (Greeter) last.loadClass(PLUGIN).getDeclaredConstructor().newInstance();
        Log.d(TAG, "delegateLast " + g.greet(new AppGreeter()) + " shared="
                + (last.loadClass("com.example.dexload.Shared").getClassLoader() == last)
                + " string=" + (last.loadClass("java.lang.String") == String.class)
                + " greeter=" + (last.loadClass("com.example.dexload.Greeter") == Greeter.class)
                + " parentFirst=" + dcl.loadClass("com.example.dexload.Shared")
                        .getMethod("who").invoke(null));

        @SuppressWarnings("deprecation")
        DexFile df = DexFile.loadDex(dex.getPath(), null, 0);
        List<String> names = Collections.list(df.entries());
        Collections.sort(names);
        ClassLoader custom = new ClassLoader(app) {};
        @SuppressWarnings("deprecation")
        Class<?> defined = df.loadClass("com/example/dexload/Plugin", custom);
        Log.d(TAG, "dexFile " + names + " defined=" + (defined.getClassLoader() == custom)
                + " missing=" + df.loadClass("com/example/Nope", custom) + " name="
                + df.getName().equals(dex.getPath()));
        df.close();

        Log.d(TAG, "timing dexClassLoader=" + dclNs / 1000 + "us inMemory=" + memNs / 1000
                + "us");
    }

    private File copy(String asset, File dir) throws IOException {
        File f = new File(dir, asset);
        try (InputStream in = getAssets().open(asset); OutputStream out =
                new FileOutputStream(f)) {
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
            }
        }
        return f;
    }

    private static byte[] read(InputStream in) throws IOException {
        try (InputStream i = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = i.read(buf)) > 0; ) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }
}
