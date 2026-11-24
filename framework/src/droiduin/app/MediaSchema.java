package droiduin.app;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.io.File;
import java.util.List;
import java.util.Locale;

/**
 * The SQLite schema of {@link MediaIndex} and the rows a scan writes into it. The schema is
 * AOSP MediaProvider's {@code files} table with its collections as views ({@code images},
 * {@code video}, {@code audio}, {@code downloads}, audio albums, artists and genres), the
 * empty playlist and thumbnail tables, and a {@code meta} key-value table. Scanned files go
 * in as one JSON array per batch, upserted through {@code json_each} in one statement rather
 * than one native call per row; a row's columns derive from its path, its walked attributes
 * and its {@link MediaProbe} metadata.
 */
final class MediaSchema {
    /** Bumped when the schema changes: the old index is dropped. */
    private static final int VERSION = 1;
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

    private MediaSchema() {}

    /** Creates the schema in {@code db} unless it has the current one (dropping an old one). */
    static void ensure(SQLiteDatabase db) {
        if (db.getVersion() == VERSION) {
            return;
        }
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
            db.setVersion(VERSION);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    static String meta(SQLiteDatabase db, String key) {
        try (Cursor c = db.rawQuery("SELECT value FROM meta WHERE key = ?", new String[] {key})) {
            return c.moveToFirst() ? c.getString(0) : null;
        }
    }

    static void setMeta(SQLiteDatabase db, String key, String value) {
        db.execSQL("INSERT OR REPLACE INTO meta (key, value) VALUES (?, ?)",
                new Object[] {key, value});
    }

    /**
     * Upserts the files {@code rels} (walked as {@code seen}, read as {@code probes}) in one
     * statement. Returns their collection bits ({@link MediaIndex.Changes}).
     */
    static int upsert(SQLiteDatabase db, List<String> rels, List<MediaIndex.Seen> seen,
            MediaProbe[] probes, long generation) {
        int n = rels.size();
        StringBuilder json = new StringBuilder(n * 256).append('[');
        int changed = 0;
        for (int i = 0; i < n; i++) {
            changed |= row(json.append(i > 0 ? "," : ""), rels.get(i), seen.get(i), probes[i],
                    generation);
        }
        db.execSQL(UPSERT, new Object[] {json.append(']').toString()});
        return changed;
    }

    /** One JSON row in {@link #SCAN_COLUMNS} order; returns its collection bits. */
    private static int row(StringBuilder j, String rel, MediaIndex.Seen s, MediaProbe p,
            long generation) {
        int slash = rel.lastIndexOf('/');
        String name = MediaIndex.displayName(rel.substring(slash + 1));
        String relDir = slash >= 0 ? rel.substring(0, slash + 1) : "";
        String parent = new File(MediaIndex.data(rel)).getParent();
        String bucket = slash >= 0 ? new File(relDir).getName() : null;
        boolean download = relDir.startsWith("Download/");
        String top = slash >= 0 ? relDir.substring(0, relDir.indexOf('/')) : "";
        boolean audio = p.mediaType == MediaProbe.TYPE_AUDIO;
        int track = 0;
        if (p.track != null) {
            track = leadingInt(p.track) + (p.disc != null ? leadingInt(p.disc) * 1000 : 0);
        }
        j.append('[');
        value(j, MediaIndex.data(rel));
        value(j, name);
        value(j, relDir);
        value(j, parent.toLowerCase(Locale.ROOT).hashCode());
        value(j, bucket);
        value(j, MediaIndex.VOLUME);
        value(j, download ? 1 : 0);
        value(j, s.added());
        value(j, generation);
        value(j, s.size());
        value(j, s.modified());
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
        return 1 << p.mediaType | (download ? MediaIndex.DOWNLOADS : 0);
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
}
