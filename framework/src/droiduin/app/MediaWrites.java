package droiduin.app;

import android.app.Activity;
import android.app.PendingIntent;
import android.app.RecoverableSecurityException;
import android.app.RemoteAction;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.webkit.MimeTypeMap;

import droiduin.app.MediaProvider.Row;
import droiduin.app.MediaProvider.Target;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static droiduin.app.MediaProvider.AUDIO;
import static droiduin.app.MediaProvider.DOWNLOADS;
import static droiduin.app.MediaProvider.IMAGES;
import static droiduin.app.MediaProvider.VIDEO;
import static droiduin.app.MediaProvider.FILES;
import static droiduin.app.MediaProvider.itemUri;
import static droiduin.app.MediaProvider.parse;
import static droiduin.app.MediaProvider.row;
import static droiduin.app.MediaProvider.rows;

/**
 * The writes of {@link MediaProvider}: inserts, updates and deletes of media items, their
 * pending files, and the {@code MediaStore.create*Request} intents.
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
final class MediaWrites {
    private static final String TAG = "MediaProvider";
    /** The request intents' action ({@link #request}), resolved by {@link ActivityTask}. */
    private static final String ACTION_REQUEST = "droiduin.intent.action.MEDIA_REQUEST";
    /** How long a pending item is kept (AOSP: a week). */
    private static final long PENDING_SECONDS = 7 * 24 * 3600;
    private static final AtomicInteger sRequestCode = new AtomicInteger();
    /** Top-level folders each collection may hold, as AOSP MediaProvider allows. */
    private static final List<String> IMAGE_DIRS = List.of("DCIM", "Pictures");
    private static final List<String> VIDEO_DIRS = List.of("DCIM", "Movies", "Pictures");
    private static final List<String> AUDIO_DIRS = List.of("Alarms", "Audiobooks", "Music",
            "Notifications", "Podcasts", "Recordings", "Ringtones");
    /** Columns an app may set on its items; others are dropped, as AOSP ignores them. */
    private static final Set<String> MUTABLE = Set.of("_display_name", "mime_type", "title",
            "description", "datetaken", "is_pending", "date_expires", "is_favorite",
            "is_trashed", "orientation", "download_uri", "referer_uri", "tags", "category",
            "language", "bookmark", "latitude", "longitude", "author", "artist", "album",
            "album_artist", "composer", "genre", "year", "track", "duration", "width",
            "height", "is_music", "is_podcast", "is_ringtone", "is_alarm", "is_notification",
            "is_audiobook", "is_recording", "relative_path");

    private MediaWrites() {}

    /** {@code ContentProvider.insert} into collection {@code t}, named by {@code uri}. */
    static Uri insert(Target t, Uri uri, ContentValues values) {
        if (t.id() >= 0 || t.kind() > FILES || t.internal()) {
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
            int expected = switch (t.kind()) {
                case IMAGES -> MediaProbe.TYPE_IMAGE;
                case VIDEO -> MediaProbe.TYPE_VIDEO;
                case AUDIO -> MediaProbe.TYPE_AUDIO;
                default -> mediaType;
            };
            if (mediaType != expected) {
                throw new IllegalArgumentException("MIME type " + mime
                        + " cannot be inserted into " + uri);
            }
            String relDir = folder(v.getAsString("relative_path"), t.kind(), mediaType, uri);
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
        String mime = v.getAsString("mime_type");
        return itemUri(t.volume(), t.kind(),
                MediaProbe.mediaTypeOf(mime != null ? mime : MediaProbe.mimeOf(rel)), id);
    }

    /** {@code ContentProvider.update} of the items of {@code t}, named by {@code uri}. */
    static int update(Target t, Uri uri, ContentValues values, String selection,
            String[] selectionArgs) {
        if (!t.isMedia()) {
            throw new UnsupportedOperationException("Invalid URI " + uri);
        }
        MediaIndex index = MediaIndex.get();
        index.ensureFresh();
        int count = 0;
        for (Row r : rows(t, selection, selectionArgs)) {
            if (!r.own()) {
                if (t.id() >= 0) {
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
        boolean pending = v.containsKey("is_pending") ? truthy(v.get("is_pending")) : r.pending();
        String name = v.containsKey("_display_name")
                ? withExtension(sanitize(v.getAsString("_display_name")), r.mime()) : r.name();
        String relDir = v.containsKey("relative_path")
                ? folder(v.getAsString("relative_path"), t.kind(), r.mediaType(), uri) : r.relDir();
        v.remove("relative_path");
        if (!pending) {
            v.putNull("date_expires");
        }
        if (relDir.equals(r.relDir()) && name.equals(r.name()) && pending == r.pending()) {
            index.update(r.id(), v);
            return true;
        }
        File from = index.hostFile(r.rel());
        File dir = index.hostFile(relDir);
        dir.mkdirs();
        name = unique(index, relDir, name, r.rel());
        String fileName = pending ? pendingName(name) : name;
        String rel = relDir + fileName;
        if (!rel.equals(r.rel())) {
            ContentValues path = new ContentValues();
            path.put("_data", MediaIndex.data(rel));
            path.put("relative_path", relDir);
            String parent = new File(MediaIndex.data(rel)).getParent();
            path.put("bucket_id", parent.toLowerCase(Locale.ROOT).hashCode());
            path.put("bucket_display_name", new File(relDir).getName());
            path.put("is_download", relDir.startsWith("Download/") ? 1 : 0);
            // The move and the row's new path under the index's lock: a refresh between them
            // (an inotify event's, on the index thread) would find the row's file gone and
            // drop the row.
            synchronized (index) {
                try {
                    Files.move(from.toPath(), new File(dir, fileName).toPath());
                } catch (IOException e) {
                    android.util.Log.w(TAG, "Can't move " + r.rel() + " to " + rel + ": " + e);
                    return false;
                }
                index.update(r.id(), path);
            }
        }
        v.put("_display_name", name);
        v.put("is_pending", pending ? 1 : 0);
        index.index(rel, v, true);
        return true;
    }

    /** {@code ContentProvider.delete} of the items of {@code t}, named by {@code uri}. */
    static int delete(Target t, Uri uri, String selection, String[] selectionArgs) {
        if (!t.isMedia()) {
            throw new UnsupportedOperationException("Invalid URI " + uri);
        }
        MediaIndex index = MediaIndex.get();
        index.ensureFresh();
        int count = 0;
        for (Row r : rows(t, selection, selectionArgs)) {
            if (!r.own()) {
                if (t.id() >= 0) {
                    throw denied(uri);
                }
                continue;
            }
            index.hostFile(r.rel()).delete();
            index.remove(r.rel());
            index.notify(new MediaIndex.Changes(1 << r.mediaType()
                    | (r.relDir().startsWith("Download/") ? MediaIndex.DOWNLOADS : 0)));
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
    static boolean safe(String rel) {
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
    static SecurityException denied(Uri uri) {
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

    // ---- Requests ----

    /**
     * A {@code MediaStore.create*Request} ({@code kind} write, trash, delete or favorite):
     * an activity PendingIntent that {@link #runRequest} answers.
     */
    static PendingIntent request(String kind, List<Uri> uris, boolean value) {
        for (Uri uri : uris) {
            Target t = parse(uri);
            if (t == null || t.id() < 0 || !t.isMedia()) {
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
                if (!row(uri).own()) {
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
