package droiduin.app;

import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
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

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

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

    private void load() {
        Map<String, Object> map = new HashMap<>();
        if (mFile.isFile()) {
            try (InputStream in = Files.newInputStream(mFile.toPath())) {
                map = readMap(in);
            } catch (IOException | XMLStreamException | RuntimeException e) {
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
            try (FileOutputStream out = new FileOutputStream(tmp);
                    Writer w = new OutputStreamWriter(out, StandardCharsets.UTF_8)) {
                writeMap(snapshot, w);
                w.flush();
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

    static Map<String, Object> readMap(InputStream in) throws XMLStreamException {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        XMLStreamReader r = factory.createXMLStreamReader(in, "UTF-8");
        Map<String, Object> map = new HashMap<>();
        while (r.hasNext()) {
            if (r.next() != XMLStreamConstants.START_ELEMENT || r.getLocalName().equals("map")) {
                continue;
            }
            String tag = r.getLocalName();
            String name = r.getAttributeValue(null, "name");
            String value = r.getAttributeValue(null, "value");
            Object v = switch (tag) {
                case "string" -> r.getElementText();
                case "int" -> Integer.parseInt(value);
                case "long" -> Long.parseLong(value);
                case "float" -> Float.parseFloat(value);
                case "boolean" -> Boolean.parseBoolean(value);
                case "set" -> readSet(r);
                default -> null; // "null" entries, or types SharedPreferences never writes
            };
            if (name != null && v != null) {
                map.put(name, v);
            }
        }
        return map;
    }

    private static Set<String> readSet(XMLStreamReader r) throws XMLStreamException {
        Set<String> set = new HashSet<>();
        while (r.hasNext()) {
            int event = r.next();
            if (event == XMLStreamConstants.START_ELEMENT && r.getLocalName().equals("string")) {
                set.add(r.getElementText());
            } else if (event == XMLStreamConstants.END_ELEMENT
                    && r.getLocalName().equals("set")) {
                break;
            }
        }
        return set;
    }

    static void writeMap(Map<String, Object> map, Writer w) throws IOException {
        w.write("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n");
        for (Map.Entry<String, Object> e : map.entrySet()) {
            String name = escape(e.getKey());
            Object v = e.getValue();
            if (v instanceof String s) {
                w.write("    <string name=\"" + name + "\">" + escape(s) + "</string>\n");
            } else if (v instanceof Set<?> set) {
                w.write("    <set name=\"" + name + "\">\n");
                for (Object s : set) {
                    w.write("        <string>" + escape((String) s) + "</string>\n");
                }
                w.write("    </set>\n");
            } else {
                String tag = v instanceof Integer ? "int" : v instanceof Long ? "long"
                        : v instanceof Float ? "float" : "boolean";
                w.write("    <" + tag + " name=\"" + name + "\" value=\"" + v + "\" />\n");
            }
        }
        w.write("</map>\n");
    }

    private static String escape(String s) {
        StringBuilder b = null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            String rep = switch (c) {
                case '&' -> "&amp;";
                case '<' -> "&lt;";
                case '>' -> "&gt;";
                case '"' -> "&quot;";
                case '\n' -> "&#10;";
                case '\r' -> "&#13;";
                default -> null;
            };
            if (rep != null && b == null) {
                b = new StringBuilder(s.length() + 16).append(s, 0, i);
            }
            if (b != null) {
                if (rep != null) {
                    b.append(rep);
                } else {
                    b.append(c);
                }
            }
        }
        return b == null ? s : b.toString();
    }
}
