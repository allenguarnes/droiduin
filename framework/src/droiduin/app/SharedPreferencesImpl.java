package droiduin.app;

import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.Xml;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

/**
 * {@link SharedPreferences} backed by {@code <data>/shared_prefs/<name>.xml}, in the file
 * format Android's {@code XmlUtils.writeMapXml} writes ({@code <map>} of
 * {@code <string>}/{@code <int>}/{@code <long>}/{@code <float>}/{@code <boolean>}/{@code <set>}
 * entries), so preference files move between Droiduin and Android unchanged. One instance per
 * file per process. The file loads on a background thread at first use; readers block until
 * it has. {@code commit} writes synchronously, {@code apply} on a single writer thread.
 * Writes go to a temporary file and are renamed into place. Listeners run on the main thread.
 */
final class SharedPreferencesImpl implements SharedPreferences {
    private static final String TAG = "SharedPreferences";
    private static final Map<File, SharedPreferencesImpl> sCache = new HashMap<>();
    private static final ExecutorService sWriter = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "SharedPreferencesWriter");
        t.setDaemon(true);
        return t;
    });
    private static final Object PRESENT = new Object();

    private final File mFile;
    private final Object mLock = new Object();
    private final WeakHashMap<OnSharedPreferenceChangeListener, Object> mListeners =
            new WeakHashMap<>();
    private Map<String, Object> mMap;
    /** Bumped by each in-memory commit; the writer skips writes a newer one supersedes. */
    private long mGeneration;
    private long mWrittenGeneration;
    private Future<?> mPendingWrite;

    private SharedPreferencesImpl(File file) {
        mFile = file;
        sWriter.execute(this::load);
    }

    /** The process-wide instance for {@code file}. */
    static SharedPreferencesImpl get(File file) {
        synchronized (sCache) {
            return sCache.computeIfAbsent(file, SharedPreferencesImpl::new);
        }
    }

    /** Deletes {@code file} and drops its cached contents. */
    static boolean delete(File file) {
        synchronized (sCache) {
            SharedPreferencesImpl prefs = sCache.remove(file);
            if (prefs != null) {
                prefs.awaitWrites();
            }
        }
        return !file.exists() || file.delete();
    }

    /**
     * Waits until every write {@code apply} queued so far is done, as Android's
     * {@code QueuedWork.waitToFinish}: the writer is a daemon thread, which the process's end
     * would cut off.
     */
    static void waitToFinish() {
        try {
            sWriter.submit(() -> { }).get();
        } catch (Exception e) {
            Log.w(TAG, "waiting for queued writes failed: " + e);
        }
    }

    private void load() {
        Map<String, Object> map = new HashMap<>();
        if (mFile.isFile()) {
            try {
                map = readMap(Files.readString(mFile.toPath()));
            } catch (IOException | XmlPullParserException | RuntimeException e) {
                Log.w(TAG, "Cannot read " + mFile + ": " + e);
            }
        }
        synchronized (mLock) {
            mMap = map;
            mLock.notifyAll();
        }
    }

    /** Callers hold {@link #mLock}. */
    private void awaitLoaded() {
        boolean interrupted = false;
        while (mMap == null) {
            try {
                mLock.wait();
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void awaitWrites() {
        Future<?> pending;
        synchronized (mLock) {
            pending = mPendingWrite;
        }
        if (pending != null) {
            try {
                pending.get();
            } catch (Exception e) {
                Log.w(TAG, "write of " + mFile + " failed: " + e);
            }
        }
    }

    private Object read(String key) {
        synchronized (mLock) {
            awaitLoaded();
            return mMap.get(key);
        }
    }

    @Override
    public Map<String, ?> getAll() {
        synchronized (mLock) {
            awaitLoaded();
            return new HashMap<>(mMap);
        }
    }

    @Override
    public String getString(String key, String defValue) {
        Object v = read(key);
        return v != null ? (String) v : defValue;
    }

    @Override
    @SuppressWarnings("unchecked")
    public Set<String> getStringSet(String key, Set<String> defValues) {
        Object v = read(key);
        return v != null ? (Set<String>) v : defValues;
    }

    @Override
    public int getInt(String key, int defValue) {
        Object v = read(key);
        return v != null ? (Integer) v : defValue;
    }

    @Override
    public long getLong(String key, long defValue) {
        Object v = read(key);
        return v != null ? (Long) v : defValue;
    }

    @Override
    public float getFloat(String key, float defValue) {
        Object v = read(key);
        return v != null ? (Float) v : defValue;
    }

    @Override
    public boolean getBoolean(String key, boolean defValue) {
        Object v = read(key);
        return v != null ? (Boolean) v : defValue;
    }

    @Override
    public boolean contains(String key) {
        return read(key) != null;
    }

    @Override
    public Editor edit() {
        synchronized (mLock) {
            awaitLoaded();
        }
        return new EditorImpl();
    }

    @Override
    public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {
        synchronized (mLock) {
            mListeners.put(l, PRESENT);
        }
    }

    @Override
    public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {
        synchronized (mLock) {
            mListeners.remove(l);
        }
    }

    private final class EditorImpl implements Editor {
        private final Map<String, Object> mModified = new HashMap<>();
        private boolean mClear;

        private Editor put(String key, Object value) {
            synchronized (this) {
                mModified.put(key, value);
            }
            return this;
        }

        @Override
        public Editor putString(String key, String value) {
            return put(key, value);
        }

        @Override
        public Editor putStringSet(String key, Set<String> values) {
            return put(key, values == null ? null : new HashSet<>(values));
        }

        @Override
        public Editor putInt(String key, int value) {
            return put(key, value);
        }

        @Override
        public Editor putLong(String key, long value) {
            return put(key, value);
        }

        @Override
        public Editor putFloat(String key, float value) {
            return put(key, value);
        }

        @Override
        public Editor putBoolean(String key, boolean value) {
            return put(key, value);
        }

        @Override
        public Editor remove(String key) {
            // As on Android, a removal is a put of "this"; it wins over put(key, null).
            return put(key, this);
        }

        @Override
        public synchronized Editor clear() {
            mClear = true;
            return this;
        }

        /** Applies the edits to memory; returns the changed keys, or null if none. */
        private List<String> commitToMemory() {
            List<String> changed = new ArrayList<>();
            synchronized (mLock) {
                synchronized (this) {
                    if (mClear && !mMap.isEmpty()) {
                        changed.addAll(mMap.keySet());
                        mMap.clear();
                    }
                    for (Map.Entry<String, Object> e : mModified.entrySet()) {
                        String k = e.getKey();
                        Object v = e.getValue();
                        if (v == this || v == null) {
                            if (mMap.remove(k) == null) {
                                continue;
                            }
                        } else if (v.equals(mMap.put(k, v))) {
                            continue;
                        }
                        changed.add(k);
                    }
                    mModified.clear();
                    mClear = false;
                }
                if (changed.isEmpty()) {
                    return null;
                }
                mGeneration++;
                return changed;
            }
        }

        @Override
        public boolean commit() {
            List<String> changed = commitToMemory();
            if (changed == null) {
                return true;
            }
            notifyListeners(changed);
            Future<?> f = scheduleWrite();
            try {
                f.get();
                return true;
            } catch (Exception e) {
                return false;
            }
        }

        @Override
        public void apply() {
            List<String> changed = commitToMemory();
            if (changed != null) {
                scheduleWrite();
                notifyListeners(changed);
            }
        }
    }

    private Future<?> scheduleWrite() {
        synchronized (mLock) {
            Future<?> f = sWriter.submit(() -> {
                if (!writeIfStale()) {
                    throw new IOException("write of " + mFile + " failed");
                }
                return null;
            });
            mPendingWrite = f;
            return f;
        }
    }

    /** On the writer thread: writes the current map unless a later write already did. */
    private boolean writeIfStale() {
        Map<String, Object> snapshot;
        long generation;
        synchronized (mLock) {
            if (mGeneration == mWrittenGeneration) {
                return true;
            }
            generation = mGeneration;
            snapshot = new HashMap<>(mMap);
        }
        File dir = mFile.getParentFile();
        File tmp = new File(dir, mFile.getName() + ".tmp");
        try {
            Files.createDirectories(dir.toPath());
            StringBuilder xml = new StringBuilder(256);
            writeMap(snapshot, xml);
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(xml.toString().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            Files.move(tmp.toPath(), mFile.toPath(), StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Log.w(TAG, "Cannot write " + mFile + ": " + e);
            tmp.delete();
            return false;
        }
        synchronized (mLock) {
            if (generation > mWrittenGeneration) {
                mWrittenGeneration = generation;
            }
        }
        return true;
    }

    private void notifyListeners(List<String> keys) {
        final List<OnSharedPreferenceChangeListener> listeners;
        synchronized (mLock) {
            if (mListeners.isEmpty()) {
                return;
            }
            listeners = new ArrayList<>(mListeners.keySet());
        }
        Runnable notify = () -> {
            for (int i = keys.size() - 1; i >= 0; i--) {
                for (OnSharedPreferenceChangeListener l : listeners) {
                    if (l != null) {
                        l.onSharedPreferenceChanged(this, keys.get(i));
                    }
                }
            }
        };
        Looper main = Looper.getMainLooper();
        if (main == null || Looper.myLooper() == main) {
            notify.run();
        } else {
            new Handler(main).post(notify);
        }
    }

    // --- XmlUtils map format ---

    static Map<String, Object> readMap(String xml) throws XmlPullParserException, IOException {
        XmlPullParser p = Xml.newPullParser();
        p.setInput(new StringReader(xml));
        Map<String, Object> map = new HashMap<>();
        int event;
        while ((event = p.next()) != XmlPullParser.END_DOCUMENT) {
            if (event != XmlPullParser.START_TAG || p.getDepth() != 2) {
                continue;
            }
            String name = p.getAttributeValue(null, "name");
            String value = p.getAttributeValue(null, "value");
            Object v = switch (p.getName()) {
                case "string" -> p.nextText();
                case "int" -> Integer.parseInt(value);
                case "long" -> Long.parseLong(value);
                case "float" -> Float.parseFloat(value);
                case "boolean" -> Boolean.parseBoolean(value);
                case "set" -> readSet(p);
                default -> null; // "null" entries, or types SharedPreferences never writes
            };
            if (name != null && v != null) {
                map.put(name, v);
            }
        }
        return map;
    }

    private static Set<String> readSet(XmlPullParser p)
            throws XmlPullParserException, IOException {
        Set<String> set = new HashSet<>();
        int depth = p.getDepth();
        int event;
        while ((event = p.next()) != XmlPullParser.END_DOCUMENT
                && !(event == XmlPullParser.END_TAG && p.getDepth() == depth)) {
            if (event == XmlPullParser.START_TAG) {
                if (p.getName().equals("string")) {
                    set.add(p.nextText());
                } else if (p.getName().equals("null")) {
                    set.add(null);
                }
            }
        }
        return set;
    }

    /**
     * Writes {@code map} byte for byte as Android's {@code XmlUtils.writeMapXml} (its
     * {@code FastXmlSerializer} with indentation) does, entries in map order. One difference:
     * Android indents the end tag of a string ending in a newline, which adds spaces to the
     * value when read back; this writes the value unchanged.
     */
    static void writeMap(Map<String, Object> map, StringBuilder b) {
        b.append("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n");
        if (map.isEmpty()) {
            b.append("<map />\n");
            return;
        }
        b.append("<map>\n");
        for (Map.Entry<String, Object> e : map.entrySet()) {
            Object v = e.getValue();
            String tag = v instanceof String ? "string" : v instanceof Set ? "set"
                    : v instanceof Integer ? "int" : v instanceof Long ? "long"
                    : v instanceof Float ? "float" : "boolean";
            b.append("    <").append(tag).append(" name=\"");
            escape(e.getKey(), b);
            b.append('"');
            if (v instanceof String s) {
                b.append('>');
                escape(s, b);
                b.append("</string>\n");
            } else if (v instanceof Set<?> set) {
                if (set.isEmpty()) {
                    b.append(" />\n");
                    continue;
                }
                b.append(">\n");
                for (Object s : set) {
                    if (s == null) {
                        b.append("        <null />\n");
                    } else {
                        b.append("        <string>");
                        escape((String) s, b);
                        b.append("</string>\n");
                    }
                }
                b.append("    </set>\n");
            } else {
                b.append(" value=\"").append(v).append("\" />\n");
            }
        }
        b.append("</map>\n");
    }

    /** FastXmlSerializer's escapes: control characters as numeric references, and {@code "&<>}. */
    private static void escape(String s, StringBuilder b) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> b.append("&quot;");
                case '&' -> b.append("&amp;");
                case '<' -> b.append("&lt;");
                case '>' -> b.append("&gt;");
                default -> {
                    if (c < 32) {
                        b.append("&#").append((int) c).append(';');
                    } else {
                        b.append(c);
                    }
                }
            }
        }
    }
}
