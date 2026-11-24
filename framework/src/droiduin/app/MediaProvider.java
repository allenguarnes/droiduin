package droiduin.app;

import android.app.Activity;
import android.app.PendingIntent;
import android.app.RecoverableSecurityException;
import android.app.RemoteAction;
import android.content.ClipDescription;
import android.content.ContentProvider;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.database.sqlite.SQLiteQueryBuilder;
import android.graphics.Bitmap;
import android.graphics.Point;
import android.graphics.drawable.Icon;
import android.media.ThumbnailUtils;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.Size;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Android's media provider (authority {@code media}) over the process's {@link MediaIndex},
 * after AOSP MediaProvider: the images, video, audio, downloads and files collections and
 * their items ({@code content://media/<volume>/images/media/<id>} ...), audio albums,
 * artists and genres, queried with real SQL on the index (projection, selection with its
 * arguments, sort order, group by, limit and offset, {@code QUERY_ARG_MATCH_*}), opened as
 * files, and as thumbnails ({@link ContentResolver#loadThumbnail}). The {@code internal}
 * volume is empty, as are playlists and the legacy thumbnail tables.
 *
 * <p>Writes follow scoped storage. Inserting creates a file in the collection's folders
 * ({@code Pictures/}, {@code DCIM/} for images ...; {@code RELATIVE_PATH} picks one), owned by
 * the app; with {@code IS_PENDING} it is the hidden {@code .pending-<expiry>-<name>} until
 * an update clears the flag. The app may write, rename, move and delete its own items. Other
 * items are read-only: writing or deleting one by its URI throws
 * {@link RecoverableSecurityException} (from API 29; {@link SecurityException} before) whose
 * action, like the {@code MediaStore.create*Request} intents, comes back
 * {@code RESULT_CANCELED}: there is no consent prompt, and no user file the app didn't create
 * is ever changed or deleted. A request for the app's own items only is carried out and
 * comes back {@code RESULT_OK}. Selection-based updates and deletes skip other items, as
 * AOSP does.
 */
final class MediaProvider extends ContentProvider {
    private static final String TAG = "MediaProvider";
    /** The request intents' action ({@link #request}), resolved by {@link ActivityTask}. */
    private static final String ACTION_REQUEST = "droiduin.intent.action.MEDIA_REQUEST";
    // Methods of call(), used by MediaStore and MediaScannerConnection.
    private static final String CALL_VERSION = "droiduin:version";
    private static final String CALL_GENERATION = "droiduin:generation";
    private static final String CALL_SCAN = "droiduin:scan_file";
    private static final String CALL_REQUEST = "droiduin:request";
    /** How long a pending item is kept (AOSP: a week). */
    private static final long PENDING_SECONDS = 7 * 24 * 3600;
    private static final AtomicInteger sRequestCode = new AtomicInteger();

    // URI kinds.
    private static final int IMAGES = 0;
    private static final int VIDEO = 1;
    private static final int AUDIO = 2;
    private static final int DOWNLOADS = 3;
    private static final int FILES = 4;
    private static final int GENRE_MEMBERS = 5;
    private static final int ALBUMS = 6;
    private static final int ARTISTS = 7;
    private static final int ARTIST_ALBUMS = 8;
    private static final int GENRES = 9;
    private static final int MEDIA_GENRES = 10;
    private static final int PLAYLISTS = 11;
    private static final int PLAYLIST_MEMBERS = 12;
    private static final int THUMBNAILS = 13;
    private static final int ALBUM_ART = 14;
    private static final String[] TABLES = {
        "images", "video", "audio", "downloads", "files", "audio", "audio_albums",
        "audio_artists", "audio_artist_albums", "audio_genres", "audio_genres", "playlists",
        "playlist_members", "thumbnails", null,
    };
    private static final String[] DIR_TYPES = {
        "vnd.android.cursor.dir/image", "vnd.android.cursor.dir/video",
        "vnd.android.cursor.dir/audio", null, null, "vnd.android.cursor.dir/audio",
        "vnd.android.cursor.dir/albums", "vnd.android.cursor.dir/artists",
        "vnd.android.cursor.dir/albums", "vnd.android.cursor.dir/genre",
        "vnd.android.cursor.dir/genre", "vnd.android.cursor.dir/playlist",
        "vnd.android.cursor.dir/audio", null, null,
    };
    private static final String[] ITEM_TYPES = {
        null, null, null, null, null, null, "vnd.android.cursor.item/album",
        "vnd.android.cursor.item/artist", "vnd.android.cursor.item/album",
        "vnd.android.cursor.item/genre", "vnd.android.cursor.item/genre",
        "vnd.android.cursor.item/playlist", null, null, "image/jpeg",
    };
    /** Top-level folders each collection may hold, as AOSP MediaProvider allows. */
    private static final List<String> IMAGE_DIRS = List.of("DCIM", "Pictures");
    private static final List<String> VIDEO_DIRS = List.of("DCIM", "Movies", "Pictures");
    private static final List<String> AUDIO_DIRS = List.of("Alarms", "Audiobooks", "Music",
            "Notifications", "Podcasts", "Recordings", "Ringtones");
    private static final List<String> ALL_DIRS = List.of("Alarms", "Audiobooks", "DCIM",
            "Documents", "Download", "Movies", "Music", "Notifications", "Pictures", "Podcasts",
            "Recordings", "Ringtones");
    /** Columns an app may set on its items; others are dropped, as AOSP ignores them. */
    private static final Set<String> MUTABLE = Set.of("_display_name", "mime_type", "title",
            "description", "datetaken", "is_pending", "date_expires", "is_favorite",
            "is_trashed", "orientation", "download_uri", "referer_uri", "tags", "category",
            "language", "bookmark", "latitude", "longitude", "author", "artist", "album",
            "album_artist", "composer", "genre", "year", "track", "duration", "width",
            "height", "is_music", "is_podcast", "is_ringtone", "is_alarm", "is_notification",
            "is_audiobook", "is_recording", "relative_path");

    /** A media URI: its volume, kind, item id (or -1) and parent id (nested collections). */
    private record Target(String volume, int kind, long id, long parent) {
        boolean isMedia() {
            return kind <= GENRE_MEMBERS;
        }

        boolean internal() {
            return volume.equals(MediaStore.VOLUME_INTERNAL);
        }
    }

    /** An item's row. */
    private record Row(long id, String rel, boolean own, boolean pending, String name,
            String relDir, String mime, int mediaType, long modified) {}

    @Override
    public boolean onCreate() {
        return true;
    }

    private static Target parse(Uri uri) {
        List<String> s = uri.getPathSegments();
        if (s.size() < 2 || !MediaStore.AUTHORITY.equals(uri.getAuthority())) {
            return null;
        }
        String volume = s.get(0);
        if (!volume.equals(MediaStore.VOLUME_EXTERNAL)
                && !volume.equals(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                && !volume.equals(MediaStore.VOLUME_INTERNAL)) {
            return null;
        }
        String b = s.size() > 2 ? s.get(2) : "";
        boolean nested = s.size() == 5;
        switch (s.get(1)) {
            case "images", "video" -> {
                if (b.equals("media") || b.equals("thumbnails")) {
                    int kind = b.equals("thumbnails") ? THUMBNAILS
                            : s.get(1).equals("images") ? IMAGES : VIDEO;
                    return item(volume, kind, s, 3);
                }
            }
            case "audio" -> {
                switch (b) {
                    case "media" -> {
                        return nested && s.get(4).equals("genres")
                                ? nested(volume, MEDIA_GENRES, s) : item(volume, AUDIO, s, 3);
                    }
                    case "albums" -> {
                        return item(volume, ALBUMS, s, 3);
                    }
                    case "artists" -> {
                        return nested && s.get(4).equals("albums")
                                ? nested(volume, ARTIST_ALBUMS, s) : item(volume, ARTISTS, s, 3);
                    }
                    case "genres" -> {
                        return nested && s.get(4).equals("members")
                                ? nested(volume, GENRE_MEMBERS, s) : item(volume, GENRES, s, 3);
                    }
                    case "playlists" -> {
                        return nested && s.get(4).equals("members")
                                ? nested(volume, PLAYLIST_MEMBERS, s)
                                : item(volume, PLAYLISTS, s, 3);
                    }
                    case "albumart" -> {
                        return s.size() == 4 ? item(volume, ALBUM_ART, s, 3) : null;
                    }
                    default -> {
                    }
                }
            }
            case "downloads" -> {
                return item(volume, DOWNLOADS, s, 2);
            }
            case "file" -> {
                return item(volume, FILES, s, 2);
            }
            default -> {
            }
        }
        return null;
    }

    private static Target item(String volume, int kind, List<String> s, int at) {
        if (s.size() == at) {
            return new Target(volume, kind, -1, -1);
        }
        long id = s.size() == at + 1 ? id(s.get(at)) : -1;
        return id >= 0 ? new Target(volume, kind, id, -1) : null;
    }

    private static Target nested(String volume, int kind, List<String> s) {
        long parent = id(s.get(3));
        return parent >= 0 ? new Target(volume, kind, -1, parent) : null;
    }

    private static long id(String segment) {
        try {
            return Long.parseLong(segment);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static Target require(Uri uri) {
        Target t = parse(uri);
        if (t == null) {
            throw new IllegalArgumentException("Unknown URL " + uri);
        }
        return t;
    }

    /** The collection URI of an item of {@code mediaType} in {@code volume}. */
    private static Uri itemUri(String volume, int kind, int mediaType, long id) {
        String path = switch (kind) {
            case DOWNLOADS -> "downloads";
            case FILES -> "file";
            default -> switch (mediaType) {
                case MediaProbe.TYPE_IMAGE -> "images/media";
                case MediaProbe.TYPE_VIDEO -> "video/media";
                case MediaProbe.TYPE_AUDIO -> "audio/media";
                default -> "file";
            };
        };
        return Uri.parse("content://media/" + volume + "/" + path + "/" + id);
    }

    // ---- Query ----

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs,
            String sortOrder) {
        Bundle args = new Bundle();
        args.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection);
        args.putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs);
        args.putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, sortOrder);
        return query(uri, projection, args, null);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs,
            String sortOrder, CancellationSignal signal) {
        Bundle args = new Bundle();
        args.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection);
        args.putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs);
        args.putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, sortOrder);
        return query(uri, projection, args, signal);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, Bundle queryArgs, CancellationSignal signal) {
        Target t = require(uri);
        if (t.kind == ALBUM_ART) {
            throw new IllegalArgumentException("Unknown URL " + uri);
        }
        Bundle args = queryArgs != null ? queryArgs : Bundle.EMPTY;
        MediaIndex index = MediaIndex.get();
        index.ensureFresh();
        ArrayList<String> where = scope(t);
        if (t.isMedia()) {
            boolean item = t.id >= 0;
            boolean include = item || "1".equals(uri.getQueryParameter("includePending"));
            match(where, "is_pending", args.getInt(MediaStore.QUERY_ARG_MATCH_PENDING),
                    include ? MediaStore.MATCH_INCLUDE : MediaStore.MATCH_EXCLUDE);
            match(where, "is_trashed", args.getInt(MediaStore.QUERY_ARG_MATCH_TRASHED),
                    item ? MediaStore.MATCH_INCLUDE : MediaStore.MATCH_EXCLUDE);
            match(where, "is_favorite", args.getInt(MediaStore.QUERY_ARG_MATCH_FAVORITE),
                    MediaStore.MATCH_INCLUDE);
        }
        ArrayList<String> honored = new ArrayList<>();
        String selection = args.getString(ContentResolver.QUERY_ARG_SQL_SELECTION);
        if (selection != null && !selection.isBlank()) {
            where.add(selection);
            honored.add(ContentResolver.QUERY_ARG_SQL_SELECTION);
            honored.add(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS);
        }
        String sort = args.getString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER);
        String[] sortColumns = args.getStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS);
        if (sort == null && sortColumns != null && sortColumns.length > 0) {
            sort = String.join(", ", sortColumns);
            int direction = args.getInt(ContentResolver.QUERY_ARG_SORT_DIRECTION, -1);
            if (direction == ContentResolver.QUERY_SORT_DIRECTION_ASCENDING) {
                sort += " ASC";
            } else if (direction == ContentResolver.QUERY_SORT_DIRECTION_DESCENDING) {
                sort += " DESC";
            }
            honored.add(ContentResolver.QUERY_ARG_SORT_COLUMNS);
            honored.add(ContentResolver.QUERY_ARG_SORT_DIRECTION);
        } else if (sort != null) {
            honored.add(ContentResolver.QUERY_ARG_SQL_SORT_ORDER);
        }
        String limit = args.getString(ContentResolver.QUERY_ARG_SQL_LIMIT);
        if (limit == null && args.containsKey(ContentResolver.QUERY_ARG_LIMIT)) {
            limit = Integer.toString(args.getInt(ContentResolver.QUERY_ARG_LIMIT));
            honored.add(ContentResolver.QUERY_ARG_LIMIT);
            if (args.containsKey(ContentResolver.QUERY_ARG_OFFSET)) {
                limit += " OFFSET " + args.getInt(ContentResolver.QUERY_ARG_OFFSET);
                honored.add(ContentResolver.QUERY_ARG_OFFSET);
            }
        } else if (limit != null) {
            honored.add(ContentResolver.QUERY_ARG_SQL_LIMIT);
        }
        String sql = SQLiteQueryBuilder.buildQueryString(false, TABLES[t.kind], projection,
                and(where), args.getString(ContentResolver.QUERY_ARG_SQL_GROUP_BY),
                args.getString(ContentResolver.QUERY_ARG_SQL_HAVING), sort, limit);
        Cursor c = index.db().rawQuery(sql,
                args.getStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS), signal);
        c.setNotificationUri(index.mContext.getContentResolver(), uri);
        if (!honored.isEmpty()) {
            Bundle extras = new Bundle();
            extras.putStringArray(ContentResolver.EXTRA_HONORED_ARGS,
                    honored.toArray(new String[0]));
            c.setExtras(extras);
        }
        return c;
    }

    /** The conditions of {@code t} itself: volume, item and parent. */
    private static ArrayList<String> scope(Target t) {
        ArrayList<String> where = new ArrayList<>();
        if (t.internal()) {
            where.add("0");
        }
        if (t.id >= 0) {
            where.add("_id = " + t.id);
        }
        switch (t.kind) {
            case ARTIST_ALBUMS -> where.add("artist_id = " + t.parent);
            case GENRE_MEMBERS -> where.add("genre_id = " + t.parent);
            case MEDIA_GENRES -> where.add("_id IN (SELECT genre_id FROM files WHERE _id = "
                    + t.parent + ")");
            case PLAYLIST_MEMBERS -> where.add("playlist_id = " + t.parent);
            default -> {
            }
        }
        return where;
    }

    /** Adds the {@code MATCH_*} condition {@code mode} (or {@code fallback}) on {@code column}. */
    private static void match(List<String> where, String column, int mode, int fallback) {
        switch (mode == MediaStore.MATCH_DEFAULT ? fallback : mode) {
            case MediaStore.MATCH_EXCLUDE -> where.add(column + " = 0");
            case MediaStore.MATCH_ONLY -> where.add(column + " = 1");
            default -> {
            }
        }
    }

    private static String and(List<String> where) {
        if (where.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (String w : where) {
            sb.append(sb.length() > 0 ? " AND (" : "(").append(w).append(')');
        }
        return sb.toString();
    }

    /** The rows of {@code t} matching {@code selection}, pending and trashed ones included. */
    private static ArrayList<Row> rows(Target t, String selection, String[] args) {
        ArrayList<String> where = scope(t);
        if (selection != null && !selection.isBlank()) {
            where.add(selection);
        }
        ArrayList<Row> rows = new ArrayList<>();
        String sql = SQLiteQueryBuilder.buildQueryString(false, TABLES[t.kind], new String[] {
            "_id", "_data", "owner_package_name", "is_pending", "_display_name",
            "relative_path", "mime_type", "media_type", "date_modified",
        }, and(where), null, null, null, null);
        try (Cursor c = MediaIndex.get().db().rawQuery(sql, args)) {
            while (c.moveToNext()) {
                String data = c.getString(1);
                if (!data.startsWith(MediaIndex.STORAGE)) {
                    continue;
                }
                rows.add(new Row(c.getLong(0), data.substring(MediaIndex.STORAGE.length()),
                        !c.isNull(2), c.getInt(3) != 0, c.getString(4), c.getString(5),
                        c.getString(6), c.getInt(7), c.getLong(8)));
            }
        }
        return rows;
    }

    /** The item {@code uri} names; FileNotFoundException when there is none. */
    private static Row row(Uri uri) throws FileNotFoundException {
        Target t = parse(uri);
        if (t == null || t.id < 0 || !t.isMedia() || t.internal()) {
            throw new FileNotFoundException("No item at " + uri);
        }
        MediaIndex.get().ensureFresh();
        ArrayList<Row> rows = rows(t, null, null);
        if (rows.isEmpty()) {
            throw new FileNotFoundException("No item at " + uri);
        }
        return rows.get(0);
    }

    @Override
    public String getType(Uri uri) {
        Target t = parse(uri);
        if (t == null) {
            return null;
        }
        if (t.id < 0) {
            return DIR_TYPES[t.kind];
        }
        if (!t.isMedia()) {
            return ITEM_TYPES[t.kind];
        }
        try {
            return row(uri).mime;
        } catch (FileNotFoundException e) {
            return null;
        }
    }

    // ---- Files ----

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        Row r = row(uri);
        int bits = ParcelFileDescriptor.parseMode(mode);
        MediaIndex index = MediaIndex.get();
        File file = index.hostFile(r.rel);
        if ((bits & ParcelFileDescriptor.MODE_READ_ONLY) == bits) {
            return ParcelFileDescriptor.open(file, bits);
        }
        if (!r.own) {
            throw denied(uri);
        }
        try {
            // Read the file again once the app has written it.
            return ParcelFileDescriptor.open(file, bits, index.handler(),
                    e -> index.index(r.rel, null, true));
        } catch (IOException e) {
            throw new FileNotFoundException(e.getMessage());
        }
    }

    @Override
    public AssetFileDescriptor openTypedAssetFile(Uri uri, String mimeTypeFilter, Bundle opts,
            CancellationSignal signal) throws FileNotFoundException {
        Target t = parse(uri);
        if (t != null && t.kind == ALBUM_ART && t.id >= 0) {
            return albumArt(t.id, signal);
        }
        Row r = row(uri);
        boolean image = ClipDescription.compareMimeTypes("image/*", mimeTypeFilter)
                || mimeTypeFilter.equals("image/*");
        Point size = opts != null ? opts.getParcelable(ContentResolver.EXTRA_SIZE, Point.class)
                : null;
        if (image && r.mediaType != MediaProbe.TYPE_IMAGE
                && (size != null || r.mediaType == MediaProbe.TYPE_VIDEO
                        || r.mediaType == MediaProbe.TYPE_AUDIO)) {
            return thumbnail(r, signal);
        }
        if (mimeTypeFilter.equals("*/*") || r.mime != null
                && ClipDescription.compareMimeTypes(r.mime, mimeTypeFilter)) {
            // An image is its own thumbnail: the decoder samples it down and applies EXIF.
            return new AssetFileDescriptor(openFile(uri, "r"), 0, -1);
        }
        throw new FileNotFoundException("Can't open " + uri + " as type " + mimeTypeFilter);
    }

    @Override
    public AssetFileDescriptor openTypedAssetFile(Uri uri, String mimeTypeFilter, Bundle opts)
            throws FileNotFoundException {
        return openTypedAssetFile(uri, mimeTypeFilter, opts, null);
    }

    @Override
    public AssetFileDescriptor openAssetFile(Uri uri, String mode) throws FileNotFoundException {
        Target t = parse(uri);
        if (t != null && t.kind == ALBUM_ART && t.id >= 0) {
            return albumArt(t.id, null);
        }
        return new AssetFileDescriptor(openFile(uri, mode), 0, -1);
    }

    /** A video frame or audio cover, made once into the app's cache. */
    private static AssetFileDescriptor thumbnail(Row r, CancellationSignal signal)
            throws FileNotFoundException {
        MediaIndex index = MediaIndex.get();
        File dir = new File(index.mContext.getCacheDir(), "droiduin_media_thumbs");
        File thumb = new File(dir, r.id + "-" + r.modified + ".jpg");
        if (!thumb.isFile()) {
            File file = index.hostFile(r.rel);
            Size size = new Size(512, 512);
            try {
                Bitmap bitmap = r.mediaType == MediaProbe.TYPE_VIDEO
                        ? ThumbnailUtils.createVideoThumbnail(file, size, signal)
                        : ThumbnailUtils.createAudioThumbnail(file, size, signal);
                dir.mkdirs();
                File tmp = new File(dir, thumb.getName() + ".tmp");
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out);
                }
                Files.move(tmp.toPath(), thumb.toPath(), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException | RuntimeException e) {
                throw new FileNotFoundException("No thumbnail for " + r.rel + ": " + e);
            }
        }
        return new AssetFileDescriptor(
                ParcelFileDescriptor.open(thumb, ParcelFileDescriptor.MODE_READ_ONLY), 0, -1);
    }

    private static AssetFileDescriptor albumArt(long albumId, CancellationSignal signal)
            throws FileNotFoundException {
        MediaIndex index = MediaIndex.get();
        index.ensureFresh();
        ArrayList<Row> rows = rows(new Target(MediaStore.VOLUME_EXTERNAL, AUDIO, -1, -1),
                "album_id = " + albumId + " AND is_pending = 0", null);
        if (rows.isEmpty()) {
            throw new FileNotFoundException("No album " + albumId);
        }
        return thumbnail(rows.get(0), signal);
    }

    // ---- Writes ----

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        Target t = require(uri);
        if (t.id >= 0 || t.kind > FILES || t.internal()) {
            throw new UnsupportedOperationException("Invalid URI " + uri);
        }
        MediaIndex index = MediaIndex.get();
        index.ensureFresh();
        ContentValues v = mutable(values);
        boolean pending = v.containsKey("is_pending") && truthy(v.get("is_pending"));
        String legacy = values != null ? values.getAsString("_data") : null;
        String rel;
        boolean own = true;
        if (legacy != null) {
            // Pre-Q apps name the file; it must be in storage the app sees. A file that is
            // already there is indexed but stays not the app's (it can't delete it this way).
            rel = index.relativePath(legacy);
            if (rel == null || !safe(rel)) {
                throw new IllegalArgumentException("Invalid _data " + legacy);
            }
            v.remove("relative_path");
            File file = index.hostFile(rel);
            file.getParentFile().mkdirs();
            try {
                own = file.createNewFile();
            } catch (IOException e) {
                throw new IllegalStateException("Can't create " + legacy, e);
            }
        } else {
            String mime = v.getAsString("mime_type");
            String name = v.getAsString("_display_name");
            if (name == null) {
                name = v.getAsString("title");
            }
            name = sanitize(name != null ? name : Long.toString(System.currentTimeMillis()));
            if (mime == null) {
                mime = MediaProbe.mimeOf(name);
            }
            if (mime == null) {
                mime = "application/octet-stream";
            }
            name = withExtension(name, mime);
            int mediaType = MediaProbe.mediaTypeOf(mime);
            int expected = switch (t.kind) {
                case IMAGES -> MediaProbe.TYPE_IMAGE;
                case VIDEO -> MediaProbe.TYPE_VIDEO;
                case AUDIO -> MediaProbe.TYPE_AUDIO;
                default -> mediaType;
            };
            if (mediaType != expected) {
                throw new IllegalArgumentException("MIME type " + mime
                        + " cannot be inserted into " + uri);
            }
            String relDir = folder(v.getAsString("relative_path"), t.kind, mediaType, uri);
            File dir = index.hostFile(relDir);
            dir.mkdirs();
            name = unique(index, relDir, name, null);
            String fileName = pending ? pendingName(name) : name;
            rel = relDir + fileName;
            try {
                if (!new File(dir, fileName).createNewFile()) {
                    throw new IllegalStateException("Can't create " + rel);
                }
            } catch (IOException e) {
                throw new IllegalStateException("Can't create " + rel, e);
            }
            v.put("_display_name", name);
            v.put("mime_type", mime);
            v.remove("relative_path");
        }
        if (own) {
            v.put("owner_package_name", index.mPackage);
            v.put("is_pending", pending ? 1 : 0);
            if (pending && !v.containsKey("date_expires")) {
                v.put("date_expires", System.currentTimeMillis() / 1000 + PENDING_SECONDS);
            }
        } else {
            v.clear();
        }
        long id = index.index(rel, v, own);
        if (id < 0) {
            return null;
        }
        return itemUri(t.volume, t.kind, MediaProbe.mediaTypeOf(v.getAsString("mime_type") != null
                ? v.getAsString("mime_type") : MediaProbe.mimeOf(rel)), id);
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        Target t = require(uri);
        if (!t.isMedia()) {
            throw new UnsupportedOperationException("Invalid URI " + uri);
        }
        MediaIndex index = MediaIndex.get();
        index.ensureFresh();
        int count = 0;
        for (Row r : rows(t, selection, selectionArgs)) {
            if (!r.own) {
                if (t.id >= 0) {
                    throw denied(uri);
                }
                continue;
            }
            if (apply(index, t, r, mutable(values), uri)) {
                count++;
            }
        }
        return count;
    }

    /** Sets {@code v} on the app's item {@code r}, renaming its file as needed. */
    private static boolean apply(MediaIndex index, Target t, Row r, ContentValues v, Uri uri) {
        boolean pending = v.containsKey("is_pending") ? truthy(v.get("is_pending")) : r.pending;
        String name = v.containsKey("_display_name")
                ? withExtension(sanitize(v.getAsString("_display_name")), r.mime) : r.name;
        String relDir = v.containsKey("relative_path")
                ? folder(v.getAsString("relative_path"), t.kind, r.mediaType, uri) : r.relDir;
        v.remove("relative_path");
        if (!pending) {
            v.putNull("date_expires");
        }
        if (relDir.equals(r.relDir) && name.equals(r.name) && pending == r.pending) {
            index.update(r.id, v);
            return true;
        }
        File from = index.hostFile(r.rel);
        File dir = index.hostFile(relDir);
        dir.mkdirs();
        name = unique(index, relDir, name, r.rel);
        String fileName = pending ? pendingName(name) : name;
        String rel = relDir + fileName;
        if (!rel.equals(r.rel)) {
            try {
                Files.move(from.toPath(), new File(dir, fileName).toPath());
            } catch (IOException e) {
                android.util.Log.w(TAG, "Can't move " + r.rel + " to " + rel + ": " + e);
                return false;
            }
            ContentValues path = new ContentValues();
            path.put("_data", MediaIndex.data(rel));
            path.put("relative_path", relDir);
            String parent = new File(MediaIndex.data(rel)).getParent();
            path.put("bucket_id", parent.toLowerCase(Locale.ROOT).hashCode());
            path.put("bucket_display_name", new File(relDir).getName());
            path.put("is_download", relDir.startsWith("Download/") ? 1 : 0);
            index.update(r.id, path);
        }
        v.put("_display_name", name);
        v.put("is_pending", pending ? 1 : 0);
        index.index(rel, v, true);
        return true;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        Target t = require(uri);
        if (!t.isMedia()) {
            throw new UnsupportedOperationException("Invalid URI " + uri);
        }
        MediaIndex index = MediaIndex.get();
        index.ensureFresh();
        int count = 0;
        for (Row r : rows(t, selection, selectionArgs)) {
            if (!r.own) {
                if (t.id >= 0) {
                    throw denied(uri);
                }
                continue;
            }
            index.hostFile(r.rel).delete();
            index.remove(r.rel);
            index.notify(new MediaIndex.Changes(1 << r.mediaType
                    | (r.relDir.startsWith("Download/") ? MediaIndex.DOWNLOADS : 0)));
            count++;
        }
        return count;
    }

    /** {@code values} without the columns apps may not set. */
    private static ContentValues mutable(ContentValues values) {
        ContentValues v = new ContentValues();
        if (values != null) {
            for (String key : values.keySet()) {
                if (MUTABLE.contains(key)) {
                    Object value = values.get(key);
                    if (value == null) {
                        v.putNull(key);
                    } else if (value instanceof Boolean b) {
                        v.put(key, b ? 1 : 0);
                    } else {
                        v.put(key, value.toString());
                    }
                }
            }
        }
        return v;
    }

    private static boolean truthy(Object value) {
        if (value == null) {
            return false;
        }
        String s = value.toString();
        return !s.equals("0") && !s.equalsIgnoreCase("false");
    }

    /** A display name without path separators, control characters or leading dots. */
    private static String sanitize(String name) {
        StringBuilder sb = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            sb.append(c == '/' || c < 0x20 || c == 0x7F ? '_' : c);
        }
        String s = sb.toString().trim();
        while (s.startsWith(".")) {
            s = s.substring(1);
        }
        return s.isEmpty() ? Long.toString(System.currentTimeMillis()) : s;
    }

    /** {@code name} with the extension of {@code mime} appended when it has another one. */
    private static String withExtension(String name, String mime) {
        String ext = mime != null ? MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
                : null;
        if (ext == null) {
            return name;
        }
        String current = MediaProbe.mimeOf(name);
        return current != null && current.equalsIgnoreCase(mime) ? name : name + "." + ext;
    }

    private static String pendingName(String name) {
        return ".pending-" + (System.currentTimeMillis() / 1000 + PENDING_SECONDS) + "-" + name;
    }

    /**
     * The folder (relative, with a trailing slash) an item of {@code mediaType} goes to in
     * collection {@code kind}: {@code relativePath} when the collection allows its top-level
     * folder, else IllegalArgumentException; the collection's default when null.
     */
    private static String folder(String relativePath, int kind, int mediaType, Uri uri) {
        List<String> allowed = switch (kind) {
            case IMAGES -> IMAGE_DIRS;
            case VIDEO -> VIDEO_DIRS;
            case AUDIO -> AUDIO_DIRS;
            case DOWNLOADS -> List.of("Download");
            default -> switch (mediaType) {
                case MediaProbe.TYPE_IMAGE -> IMAGE_DIRS;
                case MediaProbe.TYPE_VIDEO -> VIDEO_DIRS;
                case MediaProbe.TYPE_AUDIO -> AUDIO_DIRS;
                default -> List.of("Documents", "Download");
            };
        };
        if (relativePath == null) {
            String first = switch (kind) {
                case IMAGES -> "Pictures";
                case VIDEO -> "Movies";
                case AUDIO -> "Music";
                case DOWNLOADS -> "Download";
                default -> allowed.contains("Pictures") ? "Pictures"
                        : allowed.contains("Music") ? "Music" : "Download";
            };
            return first + "/";
        }
        String rel = relativePath.replaceAll("/+", "/");
        while (rel.startsWith("/")) {
            rel = rel.substring(1);
        }
        if (!rel.endsWith("/")) {
            rel += "/";
        }
        String top = rel.substring(0, rel.indexOf('/'));
        if (!safe(rel) || !allowed.contains(top)) {
            throw new IllegalArgumentException("Primary directory " + top + " not allowed for "
                    + uri + "; allowed directories are " + allowed);
        }
        return rel;
    }

    /** No {@code .}/{@code ..} or hidden segments, and not into Android/. */
    private static boolean safe(String rel) {
        if (rel.startsWith("Android/")) {
            return false;
        }
        for (String segment : rel.split("/")) {
            if (segment.isEmpty() || segment.startsWith(".")) {
                return false;
            }
        }
        return true;
    }

    /** {@code name}, or {@code name (n).ext}, free in {@code relDir} on disk and in the index. */
    private static String unique(MediaIndex index, String relDir, String name, String self) {
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        File dir = index.hostFile(relDir);
        for (int n = 0; ; n++) {
            String candidate = n == 0 ? name : base + " (" + n + ")" + ext;
            if (self != null && (relDir + candidate).equals(self)) {
                return candidate;
            }
            if (new File(dir, candidate).exists()) {
                continue;
            }
            try (Cursor c = index.db().rawQuery("SELECT 1 FROM files WHERE relative_path = ?"
                    + " AND _display_name = ? AND _data != ?", new String[] {relDir, candidate,
                        self != null ? MediaIndex.data(self) : ""})) {
                if (!c.moveToFirst()) {
                    return candidate;
                }
            }
        }
    }

    /** Writing or deleting another's item: Android's recoverable exception, never granted. */
    private static SecurityException denied(Uri uri) {
        MediaIndex index = MediaIndex.get();
        String message = index.mPackage + " has no access to " + uri;
        if (index.mTargetSdk < 29) {
            return new SecurityException(message);
        }
        PendingIntent intent = request("write", List.of(uri), true);
        return new RecoverableSecurityException(new SecurityException(message),
                "Allow access to this item?", new RemoteAction(
                        Icon.createWithResource("android", android.R.drawable.ic_menu_edit),
                        "Allow", "Allow access to this item", intent));
    }

    // ---- Requests and calls ----

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        MediaIndex index = MediaIndex.get();
        Bundle out = new Bundle();
        switch (method) {
            case CALL_VERSION -> out.putString("value", index.version());
            case CALL_GENERATION -> {
                index.ensureFresh();
                out.putLong("value", index.generation());
            }
            case CALL_SCAN -> {
                String rel = index.relativePath(arg);
                if (rel != null && safe(rel) && index.hostFile(rel).isFile()) {
                    index.ensureFresh();
                    long id = index.index(rel, null, false);
                    if (id >= 0) {
                        int type = MediaProbe.mediaTypeOf(MediaProbe.mimeOf(rel));
                        out.putParcelable("uri", itemUri(MediaStore.VOLUME_EXTERNAL, IMAGES,
                                type, id));
                    }
                } else if (rel != null) {
                    index.remove(rel);
                }
            }
            case CALL_REQUEST -> out.putParcelable("value", request(arg,
                    extras.getParcelableArrayList("uris", Uri.class),
                    extras.getBoolean("value")));
            default -> {
                return null;
            }
        }
        return out;
    }

    /**
     * A {@code MediaStore.create*Request} ({@code kind} write, trash, delete or favorite):
     * an activity PendingIntent that {@link #runRequest} answers.
     */
    private static PendingIntent request(String kind, List<Uri> uris, boolean value) {
        for (Uri uri : uris) {
            Target t = parse(uri);
            if (t == null || t.id < 0 || !t.isMedia()) {
                throw new IllegalArgumentException("Not a media item: " + uri);
            }
        }
        Intent intent = new Intent(ACTION_REQUEST).putExtra("kind", kind)
                .putExtra("value", value).putParcelableArrayListExtra("uris", new ArrayList<>(uris));
        return PendingIntent.getActivity(MediaIndex.get().mContext,
                sRequestCode.incrementAndGet(), intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT);
    }

    static boolean handlesRequest(Intent intent) {
        return ACTION_REQUEST.equals(intent.getAction());
    }

    /**
     * Answers a request intent with an activity result: {@code RESULT_OK} after carrying it
     * out when every item is the app's own, else {@code RESULT_CANCELED} with nothing done.
     */
    static int runRequest(Intent intent) {
        ArrayList<Uri> uris = intent.getParcelableArrayListExtra("uris", Uri.class);
        String kind = intent.getStringExtra("kind");
        boolean value = intent.getBooleanExtra("value", false);
        if (uris == null || kind == null) {
            return Activity.RESULT_CANCELED;
        }
        try {
            for (Uri uri : uris) {
                if (!row(uri).own) {
                    return Activity.RESULT_CANCELED;
                }
            }
        } catch (FileNotFoundException e) {
            return Activity.RESULT_CANCELED;
        }
        ContentResolver resolver = MediaIndex.get().mContext.getContentResolver();
        for (Uri uri : uris) {
            ContentValues v = new ContentValues();
            switch (kind) {
                case "delete" -> resolver.delete(uri, null, null);
                case "trash" -> {
                    v.put("is_trashed", value ? 1 : 0);
                    resolver.update(uri, v, null, null);
                }
                case "favorite" -> {
                    v.put("is_favorite", value ? 1 : 0);
                    resolver.update(uri, v, null, null);
                }
                default -> {
                }
            }
        }
        return Activity.RESULT_OK;
    }
}
