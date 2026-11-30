package droiduin.app;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.FileNotFoundException;
import java.util.List;
import java.util.Map;

/**
 * Android's built-in content providers. User dictionary, blocked numbers and SMS/MMS are inert
 * and empty. No host data is exposed: every query returns an
 * empty cursor whose columns are the requested projection, or the table's usual columns when
 * the projection is null, so loaders and {@code getColumnIndexOrThrow} work. {@code getType}
 * returns the contract MIME types. Writes are dropped the way a provider that refuses them
 * reports it ({@code insert} returns null, {@code update}/{@code delete}/{@code bulkInsert}
 * return 0) rather than throwing, since apps that hold the permission do not expect a
 * {@code SecurityException}. Files are never found. {@link Providers#get} falls back to these
 * after the app's own providers. Media has a real provider over the shared storage the app
 * sees, {@link MediaProvider}, and documents picked from the desktop have one,
 * {@link HostDocumentsProvider}, under ExternalStorageProvider's authority. The calendar,
 * contacts and call log are no stand-ins: Calendar Storage and Contacts Storage, preinstalled
 * packages, serve every app from their own processes ({@link RemoteProviders}).
 */
final class SystemProviders {
    private SystemProviders() {}

    /** The built-in provider for {@code authority}, or null. */
    static ContentProvider get(String authority) {
        return BY_AUTHORITY.get(authority);
    }

    /**
     * One collection: a path prefix ({@code *} matches any one segment; empty is the whole
     * authority), its directory and item MIME types (null when Android derives them from the row) and its usual columns.
     */
    private record Table(String[] path, String dirType, String itemType, String[] columns) {
        Table(String path, String dirType, String itemType, String columns) {
            this(path.isEmpty() ? new String[0] : path.split("/"), dirType, itemType, columns.split(" "));
        }

        /** How many leading segments of {@code segments} this table's path matches, or -1. */
        int match(List<String> segments) {
            if (segments.size() < path.length) {
                return -1;
            }
            for (int i = 0; i < path.length; i++) {
                if (!path[i].equals("*") && !path[i].equals(segments.get(i))) {
                    return -1;
                }
            }
            return path.length;
        }
    }

    /** A read-only provider over a few empty tables. */
    private static final class EmptyProvider extends ContentProvider {
        private final Table[] mTables;

        EmptyProvider(Table... tables) {
            mTables = tables;
        }

        /** The table with the longest path matching {@code uri}, or null. */
        private Table table(Uri uri) {
            List<String> segments = uri.getPathSegments();
            Table best = null;
            int bestLength = -1;
            for (Table t : mTables) {
                int n = t.match(segments);
                if (n > bestLength) {
                    best = t;
                    bestLength = n;
                }
            }
            return best;
        }

        @Override
        public boolean onCreate() {
            return true;
        }

        @Override
        public Cursor query(Uri uri, String[] projection, String selection,
                String[] selectionArgs, String sortOrder) {
            if (projection == null) {
                Table t = table(uri);
                projection = t != null ? t.columns : new String[] {"_id"};
            }
            return new MatrixCursor(projection, 0);
        }

        /** The item type when the path ends in a row id right after the table, else the dir type. */
        @Override
        public String getType(Uri uri) {
            Table t = table(uri);
            if (t == null) {
                return null;
            }
            List<String> segments = uri.getPathSegments();
            if (segments.size() == t.path.length + 1
                    && segments.get(segments.size() - 1).matches("\\d+")) {
                return t.itemType;
            }
            return t.dirType;
        }

        @Override
        public Uri insert(Uri uri, ContentValues values) {
            return null;
        }

        @Override
        public int bulkInsert(Uri uri, ContentValues[] values) {
            return 0;
        }

        @Override
        public int update(Uri uri, ContentValues values, String selection,
                String[] selectionArgs) {
            return 0;
        }

        @Override
        public int delete(Uri uri, String selection, String[] selectionArgs) {
            return 0;
        }

        @Override
        public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
            throw new FileNotFoundException("No file at " + uri);
        }

        @Override
        public AssetFileDescriptor openAssetFile(Uri uri, String mode)
                throws FileNotFoundException {
            throw new FileNotFoundException("No file at " + uri);
        }
    }

    // Usual columns, from the contracts' column interfaces.
    private static final String SMS = "_id thread_id address person date date_sent protocol"
            + " read status type reply_path_present subject body service_center locked sub_id"
            + " error_code creator seen";
    private static final String MMS = "_id thread_id date date_sent msg_box read m_id sub"
            + " sub_cs ct_t m_type m_size exp tr_id st seen sub_id creator locked";
    private static final String THREAD = "_id date message_count recipient_ids snippet"
            + " snippet_cs read archived type error has_attachment";

    private static final Map<String, ContentProvider> BY_AUTHORITY = Map.of(
            "media", new MediaProvider(),
            "user_dictionary", new EmptyProvider(
                    new Table("words", "vnd.android.cursor.dir/vnd.google.userword",
                            "vnd.android.cursor.item/vnd.google.userword",
                            "_id word frequency locale appid shortcut")),
            "com.android.blockednumber", new EmptyProvider(
                    new Table("blocked", "vnd.android.cursor.dir/blocked_number",
                            "vnd.android.cursor.item/blocked_number",
                            "_id original_number e164_number")),
            "sms", new EmptyProvider(
                    new Table("", "vnd.android-dir/sms", "vnd.android/sms", SMS)),
            "mms", new EmptyProvider(
                    new Table("", "vnd.android-dir/mms", null, MMS)),
            "mms-sms", new EmptyProvider(
                    new Table("", "vnd.android-dir/mms-sms", null, THREAD)),
            HostDocuments.AUTHORITY, new HostDocumentsProvider());
}
