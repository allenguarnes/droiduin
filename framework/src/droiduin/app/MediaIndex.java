package droiduin.app;

import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.net.Uri;
import android.os.Environment;
import android.os.FileObserver;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * The media index behind {@link MediaProvider}: one SQLite table of the files in the shared
 * storage this process sees, with AOSP MediaProvider's {@code files} columns and its
 * collections as views ({@link MediaSchema}). This class decides what is indexed and keeps
 * it fresh: the walks, the refreshes and the inotify watches.
 *
 * <p><b>What is indexed.</b> Shared storage ({@code /sdcard}) already shows what the app may
 * see, from its storage permission: the user's folders with Allow, storage of its own with
 * Allow privately, the same with Don't allow (see {@link Environment}). On top of that, as
 * Android 13+ does, the declared permissions decide the media types: READ_MEDIA_IMAGES,
 * READ_MEDIA_VIDEO and READ_MEDIA_AUDIO each (from API 33), READ/WRITE_EXTERNAL_STORAGE all
 * three before; other files (documents, archives) only for apps targeting API 29 or lower,
 * or declaring MANAGE_EXTERNAL_STORAGE. Without a granted one nothing is scanned and the app
 * sees only the items it inserted itself, as Android shows an app without media permission.
 * Our storage permission is one group, so all READ_MEDIA_* share its answer.
 *
 * <p><b>When.</b> The first query walks the storage (hidden files and folders, folders with
 * {@code .nomedia}, and {@code Android/data} and {@code Android/obb} are skipped), stats
 * every file and reads metadata ({@link MediaProbe}) only of files new or changed since the
 * index was saved: the index persists in the app's no-backup dir, so ids stay stable across
 * launches and a later launch costs a walk. Each walked folder gets an inotify watch
 * ({@link FileObserver}); a change marks its folder, which is walked again (with its
 * subfolders) by the next query, or on a background thread 300 ms after the last change,
 * which then notifies the collections' observers. As Android scans a file when its writer
 * closes it, a file's change is its close or its move in (not its creation, while it is still
 * being written), and a closed file is read again even if its size and time look unchanged.
 * A query first waits until the inotify events queued before it are handled ({@link #sync}),
 * so a file the app wrote and closed is in its next query. Metadata of many files is read on
 * a few threads, and rows go to SQLite in one statement per batch ({@link MediaSchema}).
 */
final class MediaIndex {
    private static final String TAG = "MediaIndex";
    /** The {@code _data} prefix: the primary external storage as Android names it. */
    static final String STORAGE = "/storage/emulated/0/";
    static final String VOLUME = "external_primary";
    /**
     * Shared folders the launcher can map elsewhere without the sandbox's mounts, in the
     * order a walk prefers them (see {@link #walk}).
     */
    private static final String[] FOLDERS = {
        "Pictures", "Movies", "Music", "Download", "Documents", "DCIM",
    };
    private static final int WATCH = FileObserver.CREATE | FileObserver.DELETE
            | FileObserver.MOVED_FROM | FileObserver.MOVED_TO | FileObserver.CLOSE_WRITE
            | FileObserver.DELETE_SELF | FileObserver.MOVE_SELF;
    private static final long SETTLE_MS = 300;
    /** inotify: the event's file is a folder. */
    private static final int IN_ISDIR = 0x40000000;
    /** How long a query waits for earlier inotify events ({@link #sync}). */
    private static final long SYNC_TIMEOUT_MS = 2000;
    /** Bit of {@link Changes} for the downloads collection (the others are media-type bits). */
    static final int DOWNLOADS = 1 << 16;

    private static MediaIndex sIndex;

    final Context mContext;
    final String mPackage;
    final int mTargetSdk;
    /** Media types the permissions show ({@link MediaProbe} types), and other files. */
    private final boolean mImages;
    private final boolean mVideo;
    private final boolean mAudio;
    private final boolean mOther;
    private final File mRoot;
    /** Shared folders the launcher mapped elsewhere (no sandbox), and where to. */
    private final String[] mMappedNames;
    private final File[] mMappedDirs;
    private final SQLiteDatabase mDb;
    private final Handler mHandler;
    private final Runnable mSettled = this::refreshChangedAndNotify;
    private long mGeneration;
    private boolean mScanned;
    /** Folders (relative, with a trailing slash; "" is the root) changed since the last walk. */
    private final TreeSet<String> mDirty = new TreeSet<>();
    /** Files (relative) closed after writing or moved in since the last walk: read again. */
    private final HashSet<String> mClosed = new HashSet<>();
    private final HashMap<String, FileObserver> mWatches = new HashMap<>();
    /**
     * The {@link #sync} barrier: a watched private file, touched by a query. inotify queues
     * the process's events in order, so once its event is handled so are the earlier ones.
     * Set once the first folders are watched (the field keeps the watch: observers are held
     * weakly); {@link #mSyncLock} guards the counters, and {@link #mSyncTurn} lets one query
     * at a time touch and wait.
     */
    private volatile File mSyncFile;
    private FileObserver mSyncWatch;
    private final Object mSyncTurn = new Object();
    private final Object mSyncLock = new Object();
    private long mSyncEvents;
    private Thread mWatchThread;

    /** What a refresh changed: media-type bits and {@link #DOWNLOADS}. */
    record Changes(int collections) {
        static final Changes NONE = new Changes(0);
    }

    /** A walked file's attributes. */
    record Seen(long size, long modified, long added) {
        static Seen of(BasicFileAttributes a, long now) {
            long modified = a.lastModifiedTime().toMillis() / 1000;
            long added = a.creationTime().toMillis() / 1000;
            return new Seen(a.size(), modified, added > 0 && added <= now ? added : now);
        }
    }

    /** The process's index, opened on first use. */
    static synchronized MediaIndex get() {
        if (sIndex == null) {
            sIndex = new MediaIndex(android.app.ActivityThread.currentApplication());
        }
        return sIndex;
    }

    private MediaIndex(Context context) {
        mContext = context;
        mPackage = context.getPackageName();
        mTargetSdk = context.getApplicationInfo().targetSdkVersion;
        boolean legacy = granted("android.permission.READ_EXTERNAL_STORAGE")
                || granted("android.permission.WRITE_EXTERNAL_STORAGE");
        boolean visual = granted("android.permission.READ_MEDIA_VISUAL_USER_SELECTED");
        if (mTargetSdk >= 33) {
            mImages = visual || granted("android.permission.READ_MEDIA_IMAGES");
            mVideo = visual || granted("android.permission.READ_MEDIA_VIDEO");
            mAudio = granted("android.permission.READ_MEDIA_AUDIO");
        } else {
            mImages = mVideo = mAudio = legacy;
        }
        mOther = (mTargetSdk <= 29 && legacy)
                || granted("android.permission.MANAGE_EXTERNAL_STORAGE");
        mRoot = Environment.getExternalStorageDirectory();
        ArrayList<String> names = new ArrayList<>();
        ArrayList<File> dirs = new ArrayList<>();
        for (String name : FOLDERS) {
            File mapped = Environment.getExternalStoragePublicDirectory(name);
            if (!mapped.equals(new File(mRoot, name))) {
                names.add(name);
                dirs.add(mapped);
            }
        }
        mMappedNames = names.toArray(new String[0]);
        mMappedDirs = dirs.toArray(new File[0]);
        mDb = open(new File(context.getNoBackupFilesDir(), "droiduin_media.db"));
        HandlerThread thread = new HandlerThread(TAG);
        thread.setDaemon(true);
        thread.start();
        mHandler = new Handler(thread.getLooper());
    }

    private boolean granted(String permission) {
        return mContext.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    /** Whether files of {@code mediaType} are visible beyond the app's own. */
    private boolean visible(int mediaType) {
        return switch (mediaType) {
            case MediaProbe.TYPE_IMAGE -> mImages;
            case MediaProbe.TYPE_VIDEO -> mVideo;
            case MediaProbe.TYPE_AUDIO, MediaProbe.TYPE_PLAYLIST -> mAudio;
            default -> mOther;
        };
    }

    private boolean scans() {
        return mImages || mVideo || mAudio || mOther;
    }

    // ---- Database ----

    private SQLiteDatabase open(File file) {
        file.getParentFile().mkdirs();
        SQLiteDatabase db;
        try {
            db = SQLiteDatabase.openOrCreateDatabase(file, null);
        } catch (SQLiteException e) {
            Log.w(TAG, "Recreating the media index: " + e);
            SQLiteDatabase.deleteDatabase(file);
            db = SQLiteDatabase.openOrCreateDatabase(file, null);
        }
        MediaSchema.ensure(db);
        String scope = scope();
        if (!scope.equals(MediaSchema.meta(db, "scope"))) {
            // What the app sees changed, so the paths name other files: start over (also its
            // own items, or an item it owned could name a user's file at the same path).
            db.execSQL("DELETE FROM files");
            MediaSchema.setMeta(db, "scope", scope);
        }
        String generation = MediaSchema.meta(db, "generation");
        mGeneration = generation != null ? Long.parseLong(generation) : 0;
        return db;
    }

    /** What decides the indexed files: the storage answer, the visible types, the roots. */
    private String scope() {
        StringBuilder s = new StringBuilder().append(Permissions.stored(Permissions.STORAGE))
                .append(mImages ? " images" : "").append(mVideo ? " video" : "")
                .append(mAudio ? " audio" : "").append(mOther ? " other" : "")
                .append(' ').append(mRoot);
        for (int i = 0; i < mMappedNames.length; i++) {
            s.append(' ').append(mMappedNames[i]).append('=').append(mMappedDirs[i]);
        }
        return s.toString();
    }

    SQLiteDatabase db() {
        return mDb;
    }

    /** The index's background thread (watch events, write-close rescans). */
    Handler handler() {
        return mHandler;
    }

    /** {@code MediaStore.getVersion}: changes when the index is recreated. */
    String version() {
        return MediaSchema.meta(mDb, "version");
    }

    synchronized long generation() {
        return mGeneration;
    }

    // ---- Paths ----

    /** The host file of a path relative to the storage root. */
    File hostFile(String rel) {
        for (int i = 0; i < mMappedNames.length; i++) {
            String name = mMappedNames[i];
            if (rel.equals(name) || rel.startsWith(name + "/")) {
                return new File(mMappedDirs[i], rel.substring(name.length()));
            }
        }
        return new File(mRoot, rel);
    }

    /**
     * The path relative to the storage root of {@code path}, an Android path
     * ({@code /storage/emulated/0/...}, {@code /sdcard/...}) or a path where the app sees its
     * storage; null when it is outside, or climbs out with {@code ..}.
     */
    String relativePath(String path) {
        if (path == null) {
            return null;
        }
        String norm = new File(path).toPath().normalize().toString();
        for (String android : new String[] {"/storage/emulated/0", "/storage/self/primary",
                "/sdcard", "/mnt/sdcard"}) {
            if (norm.startsWith(android + "/")) {
                return norm.substring(android.length() + 1);
            }
        }
        for (int i = 0; i < mMappedNames.length; i++) {
            String dir = mMappedDirs[i].getPath();
            if (norm.startsWith(dir + "/")) {
                return mMappedNames[i] + norm.substring(dir.length());
            }
        }
        String root = mRoot.getPath();
        return norm.startsWith(root + "/") ? norm.substring(root.length() + 1) : null;
    }

    /** The {@code _data} of a relative path. */
    static String data(String rel) {
        return STORAGE + rel;
    }

    // ---- Refresh ----

    /**
     * Brings the index up to date for a query: the first walk, then the folders changed
     * since. Observers of changed collections hear it after the index is updated.
     */
    void ensureFresh() {
        sync();
        Changes changes;
        synchronized (this) {
            if (!mScanned) {
                mScanned = true;
                long start = System.nanoTime();
                expirePending();
                changes = refresh(null, Set.of());
                if (Log.DIAGNOSTICS) {
                    Log.i(TAG, new StringBuilder("Indexed shared storage in ")
                            .append((System.nanoTime() - start) / 1_000_000).append(" ms")
                            .toString());
                }
            } else {
                changes = refreshChanged();
            }
        }
        notify(changes);
    }

    private void refreshChangedAndNotify() {
        Changes changes;
        synchronized (this) {
            changes = refreshChanged();
        }
        notify(changes);
    }

    /**
     * Deletes the files of the app's pending items past their expiry (an app that died
     * before publishing); the walk then drops their rows. As AOSP's idle maintenance.
     */
    private void expirePending() {
        ArrayList<String> rels = new ArrayList<>();
        try (Cursor c = mDb.rawQuery("SELECT _data FROM files WHERE is_pending = 1"
                + " AND owner_package_name IS NOT NULL AND date_expires < ?",
                new String[] {Long.toString(System.currentTimeMillis() / 1000)})) {
            while (c.moveToNext()) {
                String data = c.getString(0);
                if (data.startsWith(STORAGE)) {
                    rels.add(data.substring(STORAGE.length()));
                }
            }
        }
        for (String rel : rels) {
            if (rel.substring(rel.lastIndexOf('/') + 1).startsWith(".pending-")) {
                hostFile(rel).delete();
            }
        }
    }

    /** Walks again the changed folders, ancestors only (a walk covers subfolders). */
    private Changes refreshChanged() {
        if (mDirty.isEmpty()) {
            return Changes.NONE;
        }
        // Each closed file's folder is dirty too, so this walk covers them all.
        HashSet<String> closed = new HashSet<>(mClosed);
        mClosed.clear();
        ArrayList<String> scopes = new ArrayList<>();
        for (String dir : mDirty) {
            if (scopes.isEmpty() || !dir.startsWith(scopes.get(scopes.size() - 1))) {
                scopes.add(dir);
            }
        }
        mDirty.clear();
        return refresh(scopes.get(0).isEmpty() ? null : scopes, closed);
    }

    /**
     * Walks {@code scopes} (relative folders; null for everything), compares with the rows
     * there and writes the difference: new and changed files (and those {@code closed}) read
     * again, gone ones removed. The app's own items are kept while their file exists, also
     * where no walk goes (pending files are hidden).
     */
    private Changes refresh(List<String> scopes, Set<String> closed) {
        long now = System.currentTimeMillis() / 1000;
        HashMap<String, Seen> seen = new HashMap<>();
        ArrayList<String> dirs = new ArrayList<>();
        if (scans()) {
            HashSet<Object> visited = new HashSet<>();
            for (String scope : scopes != null ? scopes : List.of("")) {
                walk(scope, seen, dirs, now, visited);
            }
        }
        StringBuilder where = new StringBuilder();
        ArrayList<String> args = new ArrayList<>();
        if (scopes != null) {
            for (String scope : scopes) {
                where.append(where.length() == 0 ? " WHERE " : " OR ")
                        .append("(_data >= ? AND _data < ?)");
                args.add(data(scope));
                args.add(data(scope.substring(0, scope.length() - 1)) + '0');
            }
        }
        ArrayList<String> probe = new ArrayList<>();
        ArrayList<Seen> probeSeen = new ArrayList<>();
        StringBuilder gone = new StringBuilder("[");
        int changed = 0;
        try (Cursor c = mDb.rawQuery("SELECT _id, _data, _size, date_modified,"
                + " owner_package_name, media_type, is_download FROM files" + where,
                args.toArray(new String[0]))) {
            while (c.moveToNext()) {
                String data = c.getString(1);
                String rel = data.startsWith(STORAGE) ? data.substring(STORAGE.length()) : null;
                Seen s = rel != null ? seen.remove(rel) : null;
                if (s == null && rel != null && !c.isNull(4)) {
                    s = stat(hostFile(rel), now);
                }
                if (s == null) {
                    gone.append(gone.length() > 1 ? "," : "").append(c.getLong(0));
                    changed |= 1 << c.getInt(5) | (c.getInt(6) != 0 ? DOWNLOADS : 0);
                } else if (s.size != c.getLong(2) || s.modified != c.getLong(3)
                        || closed.contains(rel)) {
                    probe.add(rel);
                    probeSeen.add(s);
                }
            }
        }
        for (Map.Entry<String, Seen> e : seen.entrySet()) {
            probe.add(e.getKey());
            probeSeen.add(e.getValue());
        }
        if (!probe.isEmpty() || gone.length() > 1) {
            mDb.beginTransaction();
            try {
                long generation = nextGeneration();
                if (!probe.isEmpty()) {
                    changed |= write(probe, probeSeen, generation);
                }
                if (gone.length() > 1) {
                    mDb.execSQL("DELETE FROM files WHERE _id IN (SELECT value FROM json_each(?))",
                            new Object[] {gone.append(']').toString()});
                }
                mDb.setTransactionSuccessful();
            } finally {
                mDb.endTransaction();
            }
        }
        watch(dirs, scopes);
        return new Changes(changed);
    }

    private static Seen stat(File file, long now) {
        try {
            BasicFileAttributes a = Files.readAttributes(file.toPath(), BasicFileAttributes.class,
                    LinkOption.NOFOLLOW_LINKS);
            return a.isRegularFile() ? Seen.of(a, now) : null;
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * Adds the visible files under {@code scope} to {@code seen} and its folders to
     * {@code dirs}. A folder already {@code visited} (by file key) is skipped: shared folders
     * can show one host folder twice (DCIM and Pictures both default to the XDG pictures
     * folder), and the whole storage walks the shared folders first, in
     * {@link #FOLDERS} order, so such a folder is indexed under its first name.
     */
    private void walk(String scope, Map<String, Seen> seen, List<String> dirs, long now,
            Set<Object> visited) {
        Path start = hostFile(scope).toPath();
        if (scope.isEmpty()) {
            for (String name : FOLDERS) {
                walk(name + "/", seen, dirs, now, visited);
            }
        }
        try {
            Files.walkFileTree(start, java.util.EnumSet.noneOf(java.nio.file.FileVisitOption.class),
                    Integer.MAX_VALUE, new SimpleFileVisitor<Path>() {
                        @Override
                        public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes a) {
                            String rel = relative(dir);
                            if (rel == null) {
                                return FileVisitResult.SKIP_SUBTREE;
                            }
                            if (!rel.isEmpty()) {
                                rel += "/";
                            }
                            if (!dir.equals(start) && dir.getFileName().toString().startsWith(".")
                                    || rel.equals("Android/data/") || rel.equals("Android/obb/")
                                    || Files.exists(dir.resolve(".nomedia"),
                                            LinkOption.NOFOLLOW_LINKS)) {
                                return FileVisitResult.SKIP_SUBTREE;
                            }
                            Object key = a.fileKey();
                            if (key != null && !visited.add(key)
                                    || scope.isEmpty() && !dir.equals(start) && shared(rel)) {
                                return FileVisitResult.SKIP_SUBTREE;
                            }
                            dirs.add(rel);
                            return FileVisitResult.CONTINUE;
                        }

                        @Override
                        public FileVisitResult visitFile(Path file, BasicFileAttributes a) {
                            String name = file.getFileName().toString();
                            if (a.isRegularFile() && !name.startsWith(".")
                                    && visible(MediaProbe.mediaTypeOf(MediaProbe.mimeOf(name)))) {
                                String rel = relative(file);
                                if (rel != null) {
                                    seen.put(rel, Seen.of(a, now));
                                }
                            }
                            return FileVisitResult.CONTINUE;
                        }

                        @Override
                        public FileVisitResult visitFileFailed(Path file, IOException e) {
                            return FileVisitResult.CONTINUE;
                        }

                        private String relative(Path p) {
                            String sub = start.relativize(p).toString();
                            if (scope.isEmpty()) {
                                return sub;
                            }
                            return sub.isEmpty() ? scope.substring(0, scope.length() - 1)
                                    : scope + sub;
                        }
                    });
        } catch (IOException e) {
            Log.w(TAG, "Can't walk " + start + ": " + e);
        }
    }

    /** Whether {@code rel} (a folder with a slash) is a shared folder, walked on its own. */
    private static boolean shared(String rel) {
        for (String name : FOLDERS) {
            if (rel.equals(name + "/")) {
                return true;
            }
        }
        return false;
    }

    private long nextGeneration() {
        MediaSchema.setMeta(mDb, "generation", Long.toString(++mGeneration));
        return mGeneration;
    }

    /**
     * Reads {@code rels} (on a few threads when there are many) and upserts them in one
     * statement. Returns the collection bits written.
     */
    private int write(List<String> rels, List<Seen> seen, long generation) {
        int n = rels.size();
        MediaProbe[] probes = new MediaProbe[n];
        int threads = Math.min(4, Runtime.getRuntime().availableProcessors());
        if (n >= 32 && threads > 1) {
            ExecutorService pool = Executors.newFixedThreadPool(threads, r -> {
                Thread t = new Thread(r, TAG);
                t.setDaemon(true);
                return t;
            });
            try {
                ArrayList<Future<?>> parts = new ArrayList<>();
                for (int k = 0; k < threads; k++) {
                    final int first = k;
                    parts.add(pool.submit(() -> {
                        for (int i = first; i < n; i += threads) {
                            probes[i] = probe(rels.get(i), seen.get(i));
                        }
                    }));
                }
                for (Future<?> part : parts) {
                    part.get();
                }
            } catch (InterruptedException | java.util.concurrent.ExecutionException e) {
                throw new IllegalStateException("Reading media metadata failed", e);
            } finally {
                pool.shutdown();
            }
        } else {
            for (int i = 0; i < n; i++) {
                probes[i] = probe(rels.get(i), seen.get(i));
            }
        }
        return MediaSchema.upsert(mDb, rels, seen, probes, generation);
    }

    private MediaProbe probe(String rel, Seen s) {
        int slash = rel.lastIndexOf('/');
        String name = displayName(rel.substring(slash + 1));
        String folder = slash > 0 ? rel.substring(rel.lastIndexOf('/', slash - 1) + 1, slash)
                : null;
        return MediaProbe.probe(hostFile(rel), name, folder, s.modified);
    }

    /** A file name without the {@code .pending-<expiry>-} of a pending item's file. */
    static String displayName(String fileName) {
        if (fileName.startsWith(".pending-") || fileName.startsWith(".trashed-")) {
            int dash = fileName.indexOf('-', ".pending-".length());
            if (dash > 0) {
                return fileName.substring(dash + 1);
            }
        }
        return fileName;
    }

    // ---- Single items (the provider's writes and scans) ----

    /**
     * Indexes the file at {@code rel} now, then sets {@code values} on its row. Returns its id,
     * or -1 when there is no regular file there or the app may not see it (unless
     * {@code own}).
     */
    long index(String rel, ContentValues values, boolean own) {
        long id;
        Changes changes;
        synchronized (this) {
            long now = System.currentTimeMillis() / 1000;
            Seen s = stat(hostFile(rel), now);
            if (s == null) {
                remove(rel);
                return -1;
            }
            int slash = rel.lastIndexOf('/');
            if (!own && !visible(MediaProbe.mediaTypeOf(MediaProbe.mimeOf(rel.substring(slash + 1))))) {
                return -1;
            }
            mDb.beginTransaction();
            try {
                int changed = write(List.of(rel), List.of(s), nextGeneration());
                id = idOf(rel);
                if (values != null && values.size() > 0) {
                    mDb.update("files", values, "_id = " + id, null);
                }
                mDb.setTransactionSuccessful();
                changes = new Changes(changed);
            } finally {
                mDb.endTransaction();
            }
        }
        notify(changes);
        return id;
    }

    private long idOf(String rel) {
        try (Cursor c = mDb.rawQuery("SELECT _id FROM files WHERE _data = ?",
                new String[] {data(rel)})) {
            return c.moveToFirst() ? c.getLong(0) : -1;
        }
    }

    /** Drops the row of {@code rel}, if any. */
    synchronized void remove(String rel) {
        int n = mDb.delete("files", "_data = ?", new String[] {data(rel)});
        if (n > 0) {
            nextGeneration();
        }
    }

    /** Updates row {@code id} with {@code values}, as a write the app made. */
    synchronized void update(long id, ContentValues values) {
        values.put("generation_modified", nextGeneration());
        mDb.update("files", values, "_id = " + id, null);
    }

    /** Tells the observers of the collections in {@code changes}. */
    void notify(Changes changes) {
        int c = changes.collections();
        if (c == 0) {
            return;
        }
        ArrayList<String> paths = new ArrayList<>();
        if ((c & 1 << MediaProbe.TYPE_IMAGE) != 0) {
            paths.add("images/media");
        }
        if ((c & 1 << MediaProbe.TYPE_VIDEO) != 0) {
            paths.add("video/media");
        }
        if ((c & (1 << MediaProbe.TYPE_AUDIO | 1 << MediaProbe.TYPE_PLAYLIST)) != 0) {
            paths.add("audio/media");
            paths.add("audio/albums");
            paths.add("audio/artists");
            paths.add("audio/genres");
        }
        if ((c & DOWNLOADS) != 0) {
            paths.add("downloads");
        }
        paths.add("file");
        android.content.ContentResolver resolver = mContext.getContentResolver();
        for (String volume : new String[] {"external", VOLUME}) {
            for (String path : paths) {
                resolver.notifyChange(Uri.parse("content://media/" + volume + "/" + path), null);
            }
        }
    }

    // ---- Watching ----

    /** Watches the walked {@code dirs}; stops watching folders under {@code scopes} now gone. */
    private void watch(List<String> dirs, List<String> scopes) {
        TreeSet<String> walked = new TreeSet<>(dirs);
        for (Iterator<Map.Entry<String, FileObserver>> it = mWatches.entrySet().iterator();
                it.hasNext(); ) {
            Map.Entry<String, FileObserver> e = it.next();
            if (!walked.contains(e.getKey()) && inScope(e.getKey(), scopes)) {
                e.getValue().stopWatching();
                it.remove();
            }
        }
        for (String rel : dirs) {
            if (!mWatches.containsKey(rel)) {
                FileObserver observer = new FileObserver(hostFile(rel), WATCH) {
                    @Override
                    public void onEvent(int event, String path) {
                        changed(rel, event, path);
                    }
                };
                observer.startWatching();
                mWatches.put(rel, observer);
            }
        }
        if (mSyncFile == null && !mWatches.isEmpty()) {
            watchSync();
        }
    }

    /** Starts the {@link #sync} barrier: a watch of a folder of the index's own. */
    private void watchSync() {
        File dir = new File(mContext.getNoBackupFilesDir(), "droiduin_media_sync");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            Log.w(TAG, "Can't make " + dir + "; queries won't wait for file events");
            return;
        }
        mSyncWatch = new FileObserver(dir, FileObserver.CLOSE_WRITE) {
            @Override
            public void onEvent(int event, String path) {
                synchronized (mSyncLock) {
                    mWatchThread = Thread.currentThread();
                    mSyncEvents++;
                    mSyncLock.notifyAll();
                }
            }
        };
        mSyncWatch.startWatching();
        mSyncFile = new File(dir, "sync");
    }

    /**
     * Waits until the inotify events queued before this call are handled: touches the sync
     * file and waits for its event (about 0.1 ms). Not on the watch thread itself (an app's
     * observer querying), which would wait for itself; not before the first walk, when
     * nothing is watched. A wait that times out (say the watch failed at inotify's limit)
     * turns the barrier off, so queries don't keep paying for it.
     */
    private void sync() {
        File file = mSyncFile;
        if (file == null) {
            return;
        }
        synchronized (mSyncTurn) {
            synchronized (mSyncLock) {
                if (Thread.currentThread() == mWatchThread) {
                    return;
                }
                long events = mSyncEvents;
                try {
                    new FileOutputStream(file).close();
                } catch (IOException e) {
                    return;
                }
                long deadline = System.nanoTime() + SYNC_TIMEOUT_MS * 1_000_000;
                while (mSyncEvents == events) {
                    long left = deadline - System.nanoTime();
                    if (left <= 0) {
                        Log.w(TAG, "File events are late; queries no longer wait for them");
                        mSyncFile = null;
                        return;
                    }
                    try {
                        mSyncLock.wait(left / 1_000_000 + 1);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }
        }
    }

    private static boolean inScope(String rel, List<String> scopes) {
        if (scopes == null) {
            return true;
        }
        for (String scope : scopes) {
            if (rel.startsWith(scope)) {
                return true;
            }
        }
        return false;
    }

    /**
     * An inotify event in watched folder {@code rel}: walk it again once things settle. A new
     * file counts when its writer closes it; a new folder at once (it needs a watch).
     */
    private void changed(String rel, int event, String name) {
        if ((event & WATCH) == 0
                || (event & FileObserver.CREATE) != 0 && (event & IN_ISDIR) == 0) {
            return;
        }
        if ((event & (FileObserver.DELETE_SELF | FileObserver.MOVE_SELF)) == 0 && name != null
                && name.startsWith(".") && !name.equals(".nomedia")) {
            return;
        }
        synchronized (this) {
            if ((event & (FileObserver.DELETE_SELF | FileObserver.MOVE_SELF)) != 0
                    && !rel.isEmpty()) {
                int slash = rel.lastIndexOf('/', rel.length() - 2);
                mDirty.add(slash < 0 ? "" : rel.substring(0, slash + 1));
            } else {
                mDirty.add(rel);
                if ((event & (FileObserver.CLOSE_WRITE | FileObserver.MOVED_TO)) != 0
                        && (event & IN_ISDIR) == 0 && name != null) {
                    mClosed.add(rel + name);
                }
            }
        }
        mHandler.removeCallbacks(mSettled);
        mHandler.postDelayed(mSettled, SETTLE_MS);
    }
}
