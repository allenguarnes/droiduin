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
        // The factory gave the app's loader, the application was attached before the
        // activity was created, and the activity came from entry.dex.
        Log.d(TAG, "factory " + Factory.calls + " loader=" + (Factory.loader == app)
                + " entry=" + (getClass().getClassLoader() == DexApp.entry));
        Log.d(TAG, "app pathLoader=" + (app instanceof PathClassLoader) + " path="
                + app.toString().contains("DexPathList[[zip file \"") + " lib="
                + ((BaseDexClassLoader) app).findLibrary("none") + " arrays="
                + (app.loadClass("[B") == byte[].class) + ","
                + (app.loadClass("[Lcom/example/dexload/Shared;") == Shared[].class));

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

        dexTricks(app, dex, jar, files);

        Log.d(TAG, "timing dexClassLoader=" + dclNs / 1000 + "us inMemory=" + memNs / 1000
                + "us");
    }

    /** Never loaded before {@link #dexTricks} splices its loader in. */
    static final class Late {
    }

    /**
     * A loader spliced between the app's loader and its parent, as Meta's dextricks
     * (MultiDexClassLoader) does: it defines the classes of the app's own dex and of a
     * module dex in the app's loader (the putative loader).
     */
    static final class Splice extends ClassLoader {
        final DexFile base;
        final DexFile module;
        final ClassLoader putative;
        final List<String> seen = Collections.synchronizedList(new java.util.ArrayList<>());

        Splice(ClassLoader parent, DexFile base, DexFile module, ClassLoader putative) {
            super(parent);
            this.base = base;
            this.module = module;
            this.putative = putative;
        }

        @Override
        @SuppressWarnings("deprecation")
        public Class<?> loadClass(String name) throws ClassNotFoundException {
            try {
                return getParent().loadClass(name);
            } catch (ClassNotFoundException e) {
                // An app or module class.
            }
            seen.add(name);
            Class<?> c = base.loadClass(name, putative);
            if (c == null) {
                c = module.loadClass(name, putative);
            }
            if (c == null) {
                throw new ClassNotFoundException(name);
            }
            return c;
        }
    }

    /**
     * What Meta's dextricks and MultiDex-style loaders do through Android's private class
     * loader fields: add a dex element to a loader's {@code pathList}, then splice a loader
     * in as the app loader's {@code ClassLoader.parent} and load classes through it.
     */
    @SuppressWarnings("deprecation")
    private void dexTricks(ClassLoader app, File dex, File jar, File files) throws Exception {
        java.lang.reflect.Field pathListField =
                Class.forName("dalvik.system.BaseDexClassLoader").getDeclaredField("pathList");
        pathListField.setAccessible(true);
        Class<?> pathListClass = Class.forName("dalvik.system.DexPathList");
        java.lang.reflect.Field elementsField = pathListClass.getDeclaredField("dexElements");
        elementsField.setAccessible(true);
        Class<?> elementClass = Class.forName("dalvik.system.DexPathList$Element");
        java.lang.reflect.Field dexFileField = elementClass.getDeclaredField("dexFile");
        dexFileField.setAccessible(true);

        // The app's own dex: one element, named after the APK.
        Object[] appElements = (Object[]) elementsField.get(pathListField.get(app));
        DexFile base = (DexFile) dexFileField.get(appElements[0]);
        boolean baseOk = appElements.length == 1
                && base.getName().equals(getApplicationInfo().sourceDir);
        // App protectors read ART's cookie from it through JNI.
        java.lang.reflect.Field cookieField = DexFile.class.getDeclaredField("mCookie");
        cookieField.setAccessible(true);
        Object ids = cookieField.get(base);
        boolean cookie = cookieField.getType() == Object.class
                && ids instanceof long[] && ((long[]) ids).length > 0;

        // A dex element added to a loader at runtime (MultiDex, dextricks' OdexSchemeOreo).
        PathClassLoader grown = new PathClassLoader(new File(files, "none.dex").getPath(), app);
        java.lang.reflect.Method make = pathListClass.getDeclaredMethod("makeDexElements",
                List.class, File.class, List.class, ClassLoader.class);
        make.setAccessible(true);
        List<java.io.IOException> failed = new java.util.ArrayList<>();
        Object[] added = (Object[]) make.invoke(null, Collections.singletonList(jar), null,
                failed, grown);
        Object grownList = pathListField.get(grown);
        Object[] old = (Object[]) elementsField.get(grownList);
        Object[] all = (Object[]) java.lang.reflect.Array.newInstance(elementClass,
                old.length + added.length);
        System.arraycopy(old, 0, all, 0, old.length);
        System.arraycopy(added, 0, all, old.length, added.length);
        elementsField.set(grownList, all);
        Class<?> c = grown.loadClass(PLUGIN);
        Greeter g = (Greeter) c.getDeclaredConstructor().newInstance();
        Log.d(TAG, "dexElements base=" + baseOk + " cookie=" + cookie + " added="
                + added.length + " failed="
                + failed.size() + " own=" + (c.getClassLoader() == grown) + " "
                + g.greet(new AppGreeter()) + " path="
                + grown.toString().contains("zip file \"" + jar.getPath() + "\""));

        // Dex bytes added the same way (app protectors that decrypt their dex, through JNI).
        PathClassLoader memGrown = new PathClassLoader(new File(files, "none.dex").getPath(), app);
        java.lang.reflect.Method makeMem = pathListClass.getDeclaredMethod(
                "makeInMemoryDexElements", ByteBuffer[].class, List.class);
        makeMem.setAccessible(true);
        ByteBuffer dexBytes = ByteBuffer.wrap(java.nio.file.Files.readAllBytes(dex.toPath()));
        Object[] memAdded = (Object[]) makeMem.invoke(null, new ByteBuffer[] {dexBytes}, failed);
        Object memList = pathListField.get(memGrown);
        Object[] memOld = (Object[]) elementsField.get(memList);
        Object[] memAll = (Object[]) java.lang.reflect.Array.newInstance(elementClass,
                memOld.length + memAdded.length);
        System.arraycopy(memOld, 0, memAll, 0, memOld.length);
        System.arraycopy(memAdded, 0, memAll, memOld.length, memAdded.length);
        elementsField.set(memList, memAll);
        c = memGrown.loadClass(PLUGIN);
        g = (Greeter) c.getDeclaredConstructor().newInstance();
        Log.d(TAG, "memoryElements added=" + memAdded.length + " failed=" + failed.size()
                + " own=" + (c.getClassLoader() == memGrown) + " " + g.greet(new AppGreeter())
                + " position=" + dexBytes.position());

        // What split installers (TikTok's) and Tinker-style loaders call: the hidden
        // makePathElements forms, for dex (no loader given) and for native library
        // directories, whose elements then join a loader's dexElements and
        // nativeLibraryPathElements.
        PathClassLoader split = new PathClassLoader(new File(files, "none.dex").getPath(), app);
        java.lang.reflect.Method makePath = pathListClass.getDeclaredMethod("makePathElements",
                List.class, File.class, List.class);
        makePath.setAccessible(true);
        List<java.io.IOException> splitFailed = new java.util.ArrayList<>();
        Object[] pathAdded = (Object[]) makePath.invoke(null,
                new java.util.ArrayList<>(Collections.singletonList(dex)), files, splitFailed);
        Object splitList = pathListField.get(split);
        Object[] splitOld = (Object[]) elementsField.get(splitList);
        Object[] splitAll = (Object[]) java.lang.reflect.Array.newInstance(elementClass,
                splitOld.length + pathAdded.length);
        System.arraycopy(splitOld, 0, splitAll, 0, splitOld.length);
        System.arraycopy(pathAdded, 0, splitAll, splitOld.length, pathAdded.length);
        elementsField.set(splitList, splitAll);
        c = split.loadClass(PLUGIN);
        g = (Greeter) c.getDeclaredConstructor().newInstance();
        java.lang.reflect.Method makeNative = pathListClass.getDeclaredMethod("makePathElements",
                List.class);
        makeNative.setAccessible(true);
        Object[] libElements = (Object[]) makeNative.invoke(null,
                Collections.singletonList(new File(files, "libs")));
        java.lang.reflect.Field nativeField =
                pathListClass.getDeclaredField("nativeLibraryPathElements");
        nativeField.setAccessible(true);
        String before = split.findLibrary("foo");
        nativeField.set(splitList, libElements);
        Log.d(TAG, "pathElements added=" + pathAdded.length + " failed=" + splitFailed.size()
                + " own=" + (c.getClassLoader() == split) + " " + g.greet(new AppGreeter())
                + " lib=" + before + "," + split.findLibrary("foo").endsWith("/libs/libfoo.so"));

        // Splice a loader in as the app loader's parent.
        java.lang.reflect.Field parentField = ClassLoader.class.getDeclaredField("parent");
        parentField.setAccessible(true);
        ClassLoader system = (ClassLoader) parentField.get(app);
        DexFile module = DexFile.loadDex(dex.getPath(), null, 0);
        Splice splice = new Splice(system, base, module, app);
        parentField.set(app, splice);
        c = Class.forName(PLUGIN, true, app);
        g = (Greeter) c.getDeclaredConstructor().newInstance();
        Class<?> late = Class.forName(MainActivity.class.getName() + "$Late", true, app);
        Log.d(TAG, "splice system=" + (system == app.getParent().getParent()) + " parent="
                + (app.getParent() == splice) + " plugin=" + (c.getClassLoader() == app) + " "
                + g.greet(new AppGreeter()) + " late=" + (late.getClassLoader() == app)
                + " seen=" + splice.seen.contains(late.getName()) + " again="
                + (Class.forName(PLUGIN, false, app) == c));
        parentField.set(app, system);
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
