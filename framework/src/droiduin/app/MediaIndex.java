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
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * The media index behind {@link MediaProvider}: one SQLite table of the files in the shared
 * storage this process sees, with AOSP MediaProvider's {@code files} columns and its
 * collections as views ({@code images}, {@code video}, {@code audio}, {@code downloads},
 * audio albums, artists and genres).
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
 * which then notifies the collections' observers. Metadata of many files is read on a few
 * threads, and rows go to SQLite in one statement per batch (a JSON array through
 * {@code json_each}), not one native call per row.
 */
final class MediaIndex {
    private static final String TAG = "MediaIndex";
    /** The {@code _data} prefix: the primary external storage as Android names it. */
    static final String STORAGE = "/storage/emulated/0/";
    static final String VOLUME = "external_primary";
    /** Bumped when the schema changes: the old index is dropped. */
    private static final int SCHEMA = 1;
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
    /** Bit of {@link Changes} for the downloads collection (the others are media-type bits). */
    static final int DOWNLOADS = 1 << 16;

    /**
     * Columns a scan writes, in the JSON row order; those from {@code _size} on are the
     * file's and are rewritten when it changes.
     */
    private static final String[] SCAN_COLUMNS = {
        "_data", "_display_name", "relative_path", "bucket_id", "bucket_display_name",
        "volume_name", "is_download", "date_added", "generation_added",
        "_size", "date_modified", "generation_modified", "mime_type", "media_type", "width",
        "height", "orientation", "resolution", "datetaken", "duration", "title", "title_key",
        "artist", "artist_key", "artist_id", "album", "album_key", "album_id", "album_artist",
        "composer", "genre", "genre_key", "genre_id", "author", "writer", "cd_track_number",
        "disc_number", "track", "year", "num_tracks", "bitrate", "is_music", "is_podcast",
        "is_ringtone", "is_alarm", "is_notification", "is_audiobook", "is_recording",
    };
    private static final int FILE_COLUMNS = 9;
    /** Audio folders that aren't music, in the order of their {@code is_*} columns. */
    private static final List<String> SPECIAL_AUDIO = List.of("Podcasts", "Ringtones", "Alarms",
            "Notifications", "Audiobooks", "Recordings");
    private static final String UPSERT;

    static {
        StringBuilder sql = new StringBuilder("INSERT INTO files (")
                .append(String.join(", ", SCAN_COLUMNS)).append(") SELECT ");
        for (int i = 0; i < SCAN_COLUMNS.length; i++) {
            sql.append(i > 0 ? ", " : "").append("json_extract(value, '$[").append(i)
                    .append("]')");
        }
        sql.append(" FROM json_each(?) WHERE true ON CONFLICT(_data) DO UPDATE SET ");
        for (int i = FILE_COLUMNS; i < SCAN_COLUMNS.length; i++) {
            sql.append(i > FILE_COLUMNS ? ", " : "").append(SCAN_COLUMNS[i])
                    .append(" = excluded.").append(SCAN_COLUMNS[i]);
        }
        UPSERT = sql.toString();
    }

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
    private final HashMap<String, FileObserver> mWatches = new HashMap<>();

    /** What a refresh changed: media-type bits and {@link #DOWNLOADS}. */
    record Changes(int collections) {
        static final Changes NONE = new Changes(0);
    }

    /** A walked file's attributes. */
    private record Seen(long size, long modified, long added) {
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
        if (db.getVersion() != SCHEMA) {
            create(db);
        }
        String scope = scope();
        if (!scope.equals(meta(db, "scope"))) {
            // What the app sees changed, so the paths name other files: start over (also its
            // own items, or an item it owned could name a user's file at the same path).
            db.execSQL("DELETE FROM files");
            setMeta(db, "scope", scope);
        }
        String generation = meta(db, "generation");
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

    private static void create(SQLiteDatabase db) {
        db.beginTransaction();
        try {
            for (String name : new String[] {"images", "video", "audio", "downloads",
                    "audio_albums", "audio_artist_albums", "audio_artists", "audio_genres"}) {
                db.execSQL("DROP VIEW IF EXISTS " + name);
            }
            for (String name : new String[] {"files", "meta", "playlists", "playlist_members",
                    "thumbnails"}) {
                db.execSQL("DROP TABLE IF EXISTS " + name);
            }
            db.execSQL("CREATE TABLE files (_id INTEGER PRIMARY KEY AUTOINCREMENT,"
                    + " _data TEXT UNIQUE NOT NULL, _size INTEGER, format INTEGER,"
                    + " parent INTEGER, date_added INTEGER, date_modified INTEGER,"
                    + " mime_type TEXT, title TEXT, description TEXT, _display_name TEXT,"
                    + " picasa_id TEXT, orientation INTEGER, latitude DOUBLE, longitude DOUBLE,"
                    + " datetaken INTEGER, mini_thumb_magic INTEGER, bucket_id INTEGER,"
                    + " bucket_display_name TEXT, isprivate INTEGER, title_key TEXT,"
                    + " artist_id INTEGER, album_id INTEGER, composer TEXT, track INTEGER,"
                    + " year INTEGER, is_ringtone INTEGER, is_music INTEGER, is_alarm INTEGER,"
                    + " is_notification INTEGER, is_podcast INTEGER, is_audiobook INTEGER,"
                    + " is_recording INTEGER, album_artist TEXT, duration INTEGER,"
                    + " bookmark INTEGER, artist TEXT, album TEXT, resolution TEXT, tags TEXT,"
                    + " category TEXT, language TEXT, name TEXT, media_type INTEGER,"
                    + " is_drm INTEGER DEFAULT 0, width INTEGER, height INTEGER,"
                    + " owner_package_name TEXT, color_standard INTEGER,"
                    + " color_transfer INTEGER, color_range INTEGER, document_id TEXT,"
                    + " instance_id TEXT, original_document_id TEXT, relative_path TEXT,"
                    + " volume_name TEXT, artist_key TEXT, album_key TEXT, genre TEXT,"
                    + " genre_key TEXT, genre_id INTEGER, author TEXT, bitrate INTEGER,"
                    + " capture_framerate REAL, cd_track_number TEXT, compilation INTEGER,"
                    + " disc_number TEXT, num_tracks INTEGER, writer TEXT,"
                    + " is_favorite INTEGER DEFAULT 0, is_pending INTEGER DEFAULT 0,"
                    + " is_trashed INTEGER DEFAULT 0, is_download INTEGER DEFAULT 0,"
                    + " date_expires INTEGER, download_uri TEXT, referer_uri TEXT,"
                    + " exposure_time TEXT, f_number TEXT, iso INTEGER,"
                    + " scene_capture_type INTEGER, xmp BLOB, generation_added INTEGER,"
                    + " generation_modified INTEGER)");
            db.execSQL("CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT)");
            db.execSQL("CREATE TABLE playlists (_id INTEGER PRIMARY KEY, name TEXT, _data TEXT,"
                    + " date_added INTEGER, date_modified INTEGER)");
            db.execSQL("CREATE TABLE playlist_members (_id INTEGER PRIMARY KEY,"
                    + " audio_id INTEGER, playlist_id INTEGER, play_order INTEGER)");
            db.execSQL("CREATE TABLE thumbnails (_id INTEGER PRIMARY KEY, _data TEXT,"
                    + " image_id INTEGER, video_id INTEGER, kind INTEGER, width INTEGER,"
                    + " height INTEGER)");
            db.execSQL("CREATE VIEW images AS SELECT * FROM files WHERE media_type = 1");
            db.execSQL("CREATE VIEW video AS SELECT * FROM files WHERE media_type = 3");
            db.execSQL("CREATE VIEW audio AS SELECT *, _id AS audio_id FROM files"
                    + " WHERE media_type = 2");
            db.execSQL("CREATE VIEW downloads AS SELECT * FROM files WHERE is_download = 1");
            String tracks = " FROM files WHERE media_type = 2 AND is_pending = 0"
                    + " AND is_trashed = 0";
            String album = "album_id AS _id, album_id, album, album_key, NULL AS album_art,"
                    + " COUNT(*) AS numsongs, COUNT(*) AS numsongs_by_artist,"
                    + " MIN(year) AS minyear, MAX(year) AS maxyear, volume_name";
            db.execSQL("CREATE VIEW audio_albums AS SELECT " + album + ", MIN(artist) AS artist,"
                    + " MIN(artist_id) AS artist_id, MIN(artist_key) AS artist_key" + tracks
                    + " GROUP BY album_id");
            db.execSQL("CREATE VIEW audio_artist_albums AS SELECT " + album + ", artist,"
                    + " artist_id, artist_key" + tracks + " GROUP BY artist_id, album_id");
            db.execSQL("CREATE VIEW audio_artists AS SELECT artist_id AS _id, artist,"
                    + " artist_key, COUNT(DISTINCT album_id) AS number_of_albums,"
                    + " COUNT(*) AS number_of_tracks, volume_name" + tracks
                    + " GROUP BY artist_id");
            db.execSQL("CREATE VIEW audio_genres AS SELECT genre_id AS _id, genre AS name,"
                    + " volume_name" + tracks + " AND genre IS NOT NULL GROUP BY genre_id");
            setMeta(db, "version", Long.toHexString(new java.security.SecureRandom().nextLong()));
            db.setVersion(SCHEMA);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private static String meta(SQLiteDatabase db, String key) {
        try (Cursor c = db.rawQuery("SELECT value FROM meta WHERE key = ?", new String[] {key})) {
            return c.moveToFirst() ? c.getString(0) : null;
        }
    }

    private static void setMeta(SQLiteDatabase db, String key, String value) {
        db.execSQL("INSERT OR REPLACE INTO meta (key, value) VALUES (?, ?)",
                new Object[] {key, value});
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
        return meta(mDb, "version");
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
        Changes changes;
        synchronized (this) {
            if (!mScanned) {
                mScanned = true;
                long start = System.nanoTime();
                expirePending();
                changes = refresh(null);
                Log.i(TAG, new StringBuilder("Indexed shared storage in ")
                        .append((System.nanoTime() - start) / 1_000_000).append(" ms")
                        .toString());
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
        ArrayList<String> scopes = new ArrayList<>();
        for (String dir : mDirty) {
            if (scopes.isEmpty() || !dir.startsWith(scopes.get(scopes.size() - 1))) {
                scopes.add(dir);
            }
        }
        mDirty.clear();
        return refresh(scopes.get(0).isEmpty() ? null : scopes);
    }

    /**
     * Walks {@code scopes} (relative folders; null for everything), compares with the rows
     * there and writes the difference: new and changed files read again, gone ones removed.
     * The app's own items are kept while their file exists, also where no walk goes (pending
     * files are hidden).
     */
    private Changes refresh(List<String> scopes) {
        long now = System.currentTimeMillis() / 1000;
        HashMap<String, Seen> seen = new HashMap<>();
        ArrayList<String> dirs = new ArrayList<>();
        if (scans()) {
            java.util.HashSet<Object> visited = new java.util.HashSet<>();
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
                } else if (s.size != c.getLong(2) || s.modified != c.getLong(3)) {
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
            java.util.Set<Object> visited) {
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
        setMeta(mDb, "generation", Long.toString(++mGeneration));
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
        StringBuilder json = new StringBuilder(n * 256).append('[');
        int changed = 0;
        for (int i = 0; i < n; i++) {
            changed |= row(json.append(i > 0 ? "," : ""), rels.get(i), seen.get(i), probes[i],
                    generation);
        }
        mDb.execSQL(UPSERT, new Object[] {json.append(']').toString()});
        return changed;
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

    /** One JSON row in {@link #SCAN_COLUMNS} order; returns its collection bits. */
    private static int row(StringBuilder j, String rel, Seen s, MediaProbe p, long generation) {
        int slash = rel.lastIndexOf('/');
        String name = displayName(rel.substring(slash + 1));
        String relDir = slash >= 0 ? rel.substring(0, slash + 1) : "";
        String parent = new File(data(rel)).getParent();
        String bucket = slash >= 0 ? new File(relDir).getName() : null;
        boolean download = relDir.startsWith("Download/");
        String top = slash >= 0 ? relDir.substring(0, relDir.indexOf('/')) : "";
        boolean audio = p.mediaType == MediaProbe.TYPE_AUDIO;
        int track = 0;
        if (p.track != null) {
            track = leadingInt(p.track) + (p.disc != null ? leadingInt(p.disc) * 1000 : 0);
        }
        j.append('[');
        value(j, data(rel));
        value(j, name);
        value(j, relDir);
        value(j, parent.toLowerCase(Locale.ROOT).hashCode());
        value(j, bucket);
        value(j, VOLUME);
        value(j, download ? 1 : 0);
        value(j, s.added);
        value(j, generation);
        value(j, s.size);
        value(j, s.modified);
        value(j, generation);
        value(j, p.mime);
        value(j, p.mediaType);
        value(j, p.width);
        value(j, p.height);
        value(j, p.orientation);
        value(j, p.width != null && p.height != null ? p.width + "×" + p.height : null);
        value(j, p.dateTaken);
        value(j, p.duration);
        value(j, p.title);
        value(j, key(p.title));
        value(j, p.artist);
        value(j, key(p.artist));
        value(j, audio ? id(p.artist) : null);
        value(j, p.album);
        value(j, key(p.album));
        value(j, audio ? id(p.album + "\u0000" + p.albumArtist) : null);
        value(j, p.albumArtist);
        value(j, p.composer);
        value(j, p.genre);
        value(j, key(p.genre));
        value(j, p.genre != null ? id(p.genre) : null);
        value(j, p.author);
        value(j, p.writer);
        value(j, p.track);
        value(j, p.disc);
        value(j, audio ? track : null);
        value(j, p.year);
        value(j, p.numTracks);
        value(j, p.bitrate);
        value(j, audio ? (SPECIAL_AUDIO.contains(top) ? 0 : 1) : null);
        for (String kind : SPECIAL_AUDIO) {
            value(j, audio ? (top.equals(kind) ? 1 : 0) : null);
        }
        j.setLength(j.length() - 1);
        j.append(']');
        return 1 << p.mediaType | (download ? DOWNLOADS : 0);
    }

    private static int leadingInt(String s) {
        int v = 0;
        for (int i = 0; i < s.length() && Character.isDigit(s.charAt(i)) && v < 100_000; i++) {
            v = v * 10 + (s.charAt(i) - '0');
        }
        return v;
    }

    /** A sort key, as {@code MediaStore.Audio.keyFor} would give one: case-folded. */
    private static String key(String s) {
        return s != null ? s.toLowerCase(Locale.ROOT).trim() : null;
    }

    /** A stable positive id for a name (album, artist, genre). */
    private static long id(String s) {
        long h = 0xcbf29ce484222325L;
        String k = s != null ? s.toLowerCase(Locale.ROOT) : "";
        for (int i = 0; i < k.length(); i++) {
            h = (h ^ k.charAt(i)) * 0x100000001b3L;
        }
        return (h & Long.MAX_VALUE) % 1_000_000_000_000L + 1;
    }

    /** Appends {@code v} as a JSON value and a comma. */
    private static void value(StringBuilder j, Object v) {
        if (v == null) {
            j.append("null");
        } else if (v instanceof Number) {
            j.append(v);
        } else {
            String s = v.toString();
            j.append('"');
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '"' || c == '\\') {
                    j.append('\\').append(c);
                } else if (c < 0x20) {
                    j.append(String.format("\\u%04x", (int) c));
                } else {
                    j.append(c);
                }
            }
            j.append('"');
        }
        j.append(',');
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

    /** An inotify event in watched folder {@code rel}: walk it again once things settle. */
    private void changed(String rel, int event, String name) {
        if ((event & WATCH) == 0) {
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
            }
        }
        mHandler.removeCallbacks(mSettled);
        mHandler.postDelayed(mSettled, SETTLE_MS);
    }
}
