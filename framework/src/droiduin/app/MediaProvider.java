package droiduin.app;

import android.content.ClipDescription;
import android.content.ContentProvider;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.database.sqlite.SQLiteQueryBuilder;
import android.graphics.Bitmap;
import android.graphics.Point;
import android.media.ThumbnailUtils;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.Size;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Android's media provider (authority {@code media}) over the process's {@link MediaIndex},
 * after AOSP MediaProvider: the images, video, audio, downloads and files collections and
 * their items ({@code content://media/<volume>/images/media/<id>} ...), audio albums,
 * artists and genres, queried with real SQL on the index (projection, selection with its
 * arguments, sort order, group by, limit and offset, {@code QUERY_ARG_MATCH_*}), opened as
 * files, and as thumbnails ({@link ContentResolver#loadThumbnail}). The {@code internal}
 * volume is empty, as are playlists and the legacy thumbnail tables.
 * Writes (inserts, updates, deletes and {@code MediaStore.create*Request} intents) are
 * {@link MediaWrites}.
 */
final class MediaProvider extends ContentProvider {
    // Methods of call(), used by MediaStore and MediaScannerConnection.
    private static final String CALL_VERSION = "droiduin:version";
    private static final String CALL_GENERATION = "droiduin:generation";
    private static final String CALL_SCAN = "droiduin:scan_file";
    private static final String CALL_REQUEST = "droiduin:request";

    // URI kinds.
    static final int IMAGES = 0;
    static final int VIDEO = 1;
    static final int AUDIO = 2;
    static final int DOWNLOADS = 3;
    static final int FILES = 4;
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

    /** A media URI: its volume, kind, item id (or -1) and parent id (nested collections). */
    record Target(String volume, int kind, long id, long parent) {
        boolean isMedia() {
            return kind <= GENRE_MEMBERS;
        }

        boolean internal() {
            return volume.equals(MediaStore.VOLUME_INTERNAL);
        }
    }

    /** An item's row. */
    record Row(long id, String rel, boolean own, boolean pending, String name,
            String relDir, String mime, int mediaType, long modified) {}

    @Override
    public boolean onCreate() {
        return true;
    }

    static Target parse(Uri uri) {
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
    static Uri itemUri(String volume, int kind, int mediaType, long id) {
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
    static ArrayList<Row> rows(Target t, String selection, String[] args) {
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
    static Row row(Uri uri) throws FileNotFoundException {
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
            throw MediaWrites.denied(uri);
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

    // ---- Writes (MediaWrites) ----

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return MediaWrites.insert(require(uri), uri, values);
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return MediaWrites.update(require(uri), uri, values, selection, selectionArgs);
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return MediaWrites.delete(require(uri), uri, selection, selectionArgs);
    }

    // ---- Calls ----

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
                if (rel != null && MediaWrites.safe(rel) && index.hostFile(rel).isFile()) {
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
            case CALL_REQUEST -> out.putParcelable("value", MediaWrites.request(arg,
                    extras.getParcelableArrayList("uris", Uri.class),
                    extras.getBoolean("value")));
            default -> {
                return null;
            }
        }
        return out;
    }
}
