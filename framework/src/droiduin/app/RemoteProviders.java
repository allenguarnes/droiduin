package droiduin.app;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;

import java.io.FileNotFoundException;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Content providers of other apps, through droiduin-system's activity manager
 * ({@link AmClient}): AOSP's {@code IContentProvider} on our binder.
 *
 * <p>Client side: {@link #get} asks the broker for an authority no provider here has and
 * wraps the binder it returns as a {@link Client}, a {@link ContentProvider} whose calls go
 * to the provider's process, so {@link android.content.ContentResolver} uses it like a local
 * one. Cursors come back whole: columns and rows in the reply, or, past
 * {@link #INLINE_ROWS_MAX} bytes of rows, the rows in a sealed memfd beside it, so a query
 * isn't bound by the 1 MB of a binder call (Android pages such results through
 * {@code CursorWindow}s); {@code openFile} returns the descriptor the provider opened.
 *
 * <p>Host side: {@link #publish} gives the broker a {@link Transport} for one of this app's
 * providers. Each call is checked with the broker first, as AOSP's
 * {@code ContentProvider.Transport} enforces: the provider's read or write permission, or a
 * URI grant, for the calling uid ({@code getType} and {@code call} are not checked, as on
 * Android). While a call runs, the provider's {@code getCallingPackage} is the calling app's
 * package (the one with the uid the broker stamped on the call).
 */
final class RemoteProviders {
    private static final int QUERY = 1;
    private static final int INSERT = 2;
    private static final int UPDATE = 3;
    private static final int DELETE = 4;
    private static final int GET_TYPE = 5;
    private static final int CALL = 6;
    private static final int OPEN_FILE = 7;

    // Cursor values.
    private static final int NULL = 0, LONG = 1, DOUBLE = 2, STRING = 3, BLOB = 4;
    // How a reply carries a cursor.
    private static final int NO_CURSOR = 0, ROWS_INLINE = 1, ROWS_IN_FD = 2;
    /** Most bytes of rows a reply carries itself. */
    private static final int INLINE_ROWS_MAX = 256 * 1024;

    private static final ConcurrentHashMap<String, Client> sClients = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Transport> sTransports =
            new ConcurrentHashMap<>();

    private RemoteProviders() {}

    // ---- client ----

    /** Another app's provider for {@code authority}, or null when there is none. */
    static ContentProvider get(String authority) {
        Client c = sClients.get(authority);
        if (c != null && c.mBinder.isBinderAlive()) {
            return c;
        }
        Object[] found = AmClient.getProvider(authority);
        if (found == null) {
            sClients.remove(authority);
            return null;
        }
        c = new Client(authority, (IBinder) found[0]);
        sClients.put(authority, c);
        return c;
    }

    /** A provider in another process. */
    private static final class Client extends ContentProvider {
        final String mAuthority;
        final IBinder mBinder;

        Client(String authority, IBinder binder) {
            mAuthority = authority;
            mBinder = binder;
        }

        /** Calls the provider; the reply after its exception status (the caller recycles it). */
        private Parcel call(int code, Parcel data) {
            Parcel reply = Parcel.obtain();
            try {
                mBinder.transact(code, data, reply, 0);
                reply.setDataPosition(0);
                reply.readException();
                return reply;
            } catch (RemoteException e) {
                reply.recycle();
                sClients.remove(mAuthority, this);
                throw new IllegalStateException("Provider " + mAuthority + " died", e);
            } catch (RuntimeException e) {
                reply.recycle();
                throw e;
            } finally {
                data.recycle();
            }
        }

        @Override
        public boolean onCreate() {
            return true;
        }

        @Override
        public Cursor query(Uri uri, String[] projection, Bundle args, CancellationSignal signal) {
            Parcel p = Parcel.obtain();
            p.writeString(uri.toString());
            p.writeStringArray(projection);
            p.writeBundle(args);
            Parcel reply = call(QUERY, p);
            Parcel rows = null;
            try {
                int form = reply.readInt();
                if (form == NO_CURSOR) {
                    return null;
                }
                String[] columns = reply.createStringArray();
                int count = reply.readInt();
                rows = form == ROWS_IN_FD ? readRows(reply.readFileDescriptor()) : reply;
                MatrixCursor cursor = new MatrixCursor(columns, Math.max(count, 1));
                Object[] row = new Object[columns.length];
                for (int i = 0; i < count; i++) {
                    for (int j = 0; j < columns.length; j++) {
                        row[j] = switch (rows.readInt()) {
                            case LONG -> rows.readLong();
                            case DOUBLE -> rows.readDouble();
                            case STRING -> rows.readString();
                            case BLOB -> rows.createByteArray();
                            default -> null;
                        };
                    }
                    cursor.addRow(row);
                }
                return cursor;
            } finally {
                if (rows != null && rows != reply) {
                    rows.recycle();
                }
                reply.recycle();
            }
        }

        /** The rows a provider put in a memfd, as a Parcel. */
        private Parcel readRows(ParcelFileDescriptor fd) {
            if (fd == null) {
                throw new IllegalStateException("Provider " + mAuthority + " sent no rows");
            }
            try (ParcelFileDescriptor.AutoCloseInputStream in =
                    new ParcelFileDescriptor.AutoCloseInputStream(fd)) {
                // The writer's offset is shared with it: read from the start.
                in.getChannel().position(0);
                byte[] bytes = in.readAllBytes();
                Parcel rows = Parcel.obtain();
                rows.unmarshall(bytes, 0, bytes.length);
                return rows;
            } catch (java.io.IOException e) {
                throw new IllegalStateException("Provider " + mAuthority + " rows: " + e, e);
            }
        }

        @Override
        public Cursor query(Uri uri, String[] projection, String selection,
                String[] selectionArgs, String sortOrder) {
            Bundle args = new Bundle();
            args.putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, selection);
            args.putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,
                    selectionArgs);
            args.putString(android.content.ContentResolver.QUERY_ARG_SQL_SORT_ORDER, sortOrder);
            return query(uri, projection, args, null);
        }

        @Override
        public Uri insert(Uri uri, ContentValues values, Bundle extras) {
            Parcel p = Parcel.obtain();
            p.writeString(uri.toString());
            writeValues(p, values);
            p.writeBundle(extras);
            Parcel reply = call(INSERT, p);
            try {
                String result = reply.readString();
                return result != null ? Uri.parse(result) : null;
            } finally {
                reply.recycle();
            }
        }

        @Override
        public Uri insert(Uri uri, ContentValues values) {
            return insert(uri, values, null);
        }

        @Override
        public int update(Uri uri, ContentValues values, Bundle args) {
            Parcel p = Parcel.obtain();
            p.writeString(uri.toString());
            writeValues(p, values);
            p.writeBundle(args);
            return readCount(call(UPDATE, p));
        }

        @Override
        public int update(Uri uri, ContentValues values, String selection, String[] args) {
            return update(uri, values, selectionArgs(selection, args));
        }

        @Override
        public int delete(Uri uri, Bundle args) {
            Parcel p = Parcel.obtain();
            p.writeString(uri.toString());
            p.writeBundle(args);
            return readCount(call(DELETE, p));
        }

        @Override
        public int delete(Uri uri, String selection, String[] args) {
            return delete(uri, selectionArgs(selection, args));
        }

        @Override
        public String getType(Uri uri) {
            Parcel p = Parcel.obtain();
            p.writeString(uri.toString());
            Parcel reply = call(GET_TYPE, p);
            try {
                return reply.readString();
            } finally {
                reply.recycle();
            }
        }

        @Override
        public Bundle call(String authority, String method, String arg, Bundle extras) {
            Parcel p = Parcel.obtain();
            p.writeString(method);
            p.writeString(arg);
            p.writeBundle(extras);
            Parcel reply = call(CALL, p);
            try {
                return reply.readBundle();
            } finally {
                reply.recycle();
            }
        }

        @Override
        public Bundle call(String method, String arg, Bundle extras) {
            return call(mAuthority, method, arg, extras);
        }

        @Override
        public ParcelFileDescriptor openFile(Uri uri, String mode, CancellationSignal signal)
                throws FileNotFoundException {
            Parcel p = Parcel.obtain();
            p.writeString(uri.toString());
            p.writeString(mode);
            Parcel reply;
            try {
                reply = call(OPEN_FILE, p);
            } catch (SecurityException e) {
                throw e;
            } catch (RuntimeException e) {
                FileNotFoundException f = new FileNotFoundException(e.getMessage());
                f.initCause(e);
                throw f;
            }
            try {
                ParcelFileDescriptor fd = reply.readFileDescriptor();
                if (fd == null) {
                    throw new FileNotFoundException("No file for " + uri);
                }
                return fd;
            } finally {
                reply.recycle();
            }
        }

        @Override
        public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
            return openFile(uri, mode, null);
        }

        @Override
        public android.content.res.AssetFileDescriptor openAssetFile(Uri uri, String mode,
                CancellationSignal signal) throws FileNotFoundException {
            return new android.content.res.AssetFileDescriptor(openFile(uri, mode, signal), 0, -1);
        }

        @Override
        public android.content.res.AssetFileDescriptor openTypedAssetFile(Uri uri,
                String mimeTypeFilter, Bundle opts, CancellationSignal signal)
                throws FileNotFoundException {
            return openAssetFile(uri, "r", signal);
        }
    }

    private static Bundle selectionArgs(String selection, String[] args) {
        Bundle b = new Bundle();
        b.putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, selection);
        b.putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args);
        return b;
    }

    private static int readCount(Parcel reply) {
        try {
            return reply.readInt();
        } finally {
            reply.recycle();
        }
    }

    private static void writeValues(Parcel p, ContentValues values) {
        p.writeInt(values != null ? 1 : 0);
        if (values != null) {
            values.writeToParcel(p, 0);
        }
    }

    private static ContentValues readValues(Parcel p) {
        return p.readInt() != 0 ? ContentValues.CREATOR.createFromParcel(p) : null;
    }

    // ---- host ----

    /** Gives the broker the binder of this app's provider for {@code authority} (any thread). */
    static void publish(long id, String authority) {
        ContentProvider provider = Providers.own(authority);
        Transport t = provider == null ? null
                : sTransports.computeIfAbsent(authority, a -> new Transport(provider));
        Parcel p = Parcel.obtain();
        p.writeLong(id);
        p.writeStrongBinder(t);
        AmClient.post(AmClient.PUBLISH_PROVIDER, p);
    }

    /** One of this app's providers, for other apps. */
    private static final class Transport extends Binder {
        final ContentProvider mProvider;

        Transport(ContentProvider provider) {
            mProvider = provider;
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (code < QUERY || code > OPEN_FILE) {
                return false;
            }
            int uid = Binder.getCallingUid();
            String caller = Providers.beginCall(uid == android.os.Process.myUid() ? null
                    : InstalledPackages.packageForUid(uid));
            try {
                if (code == CALL) {
                    Bundle result = mProvider.call(data.readString(), data.readString(),
                            data.readBundle());
                    reply.writeNoException();
                    reply.writeBundle(result);
                    return true;
                }
                Uri uri = Uri.parse(data.readString());
                if (code != GET_TYPE) {
                    boolean write = code == INSERT || code == UPDATE || code == DELETE;
                    enforce(uri, write);
                }
                reply.writeNoException();
                switch (code) {
                    case QUERY -> writeCursor(reply, mProvider.query(uri,
                            data.createStringArray(), data.readBundle(), null));
                    case INSERT -> {
                        Uri result = mProvider.insert(uri, readValues(data), data.readBundle());
                        reply.writeString(result != null ? result.toString() : null);
                    }
                    case UPDATE -> reply.writeInt(mProvider.update(uri, readValues(data),
                            data.readBundle()));
                    case DELETE -> reply.writeInt(mProvider.delete(uri, data.readBundle()));
                    case GET_TYPE -> reply.writeString(mProvider.getType(uri));
                    default -> {
                        String mode = data.readString();
                        android.content.res.AssetFileDescriptor afd =
                                mProvider.openAssetFile(uri, mode, null);
                        reply.writeFileDescriptor(afd != null
                                ? afd.getParcelFileDescriptor().getFileDescriptor() : null);
                    }
                }
                return true;
            } catch (Exception e) {
                reply.setDataSize(0);
                reply.setDataPosition(0);
                reply.writeException(e instanceof FileNotFoundException
                        ? new IllegalArgumentException(e.getMessage()) : e);
                return true;
            } finally {
                Providers.endCall(caller);
            }
        }

        /** Throws SecurityException unless the caller may read (or write) {@code uri}. */
        private void enforce(Uri uri, boolean write) {
            int uid = Binder.getCallingUid();
            if (uid == android.os.Process.myUid() || AmClient.checkProvider(uid, uri, write)) {
                return;
            }
            throw new SecurityException("Permission Denial: " + (write ? "writing " : "reading ")
                    + mProvider.getClass().getName() + " uri " + uri + " from uid " + uid
                    + " requires the provider's permission, or grantUriPermission()");
        }
    }

    /**
     * Writes a cursor's columns, row count and rows (and closes it): the rows inline, or in a
     * sealed memfd past {@link #INLINE_ROWS_MAX} bytes; {@code NO_CURSOR} for none.
     */
    private static void writeCursor(Parcel p, Cursor c) throws android.system.ErrnoException,
            java.io.IOException {
        if (c == null) {
            p.writeInt(NO_CURSOR);
            return;
        }
        Parcel rows = Parcel.obtain();
        try {
            String[] columns = c.getColumnNames();
            int count = writeRows(rows, c, columns);
            boolean inline = rows.dataSize() <= INLINE_ROWS_MAX;
            p.writeInt(inline ? ROWS_INLINE : ROWS_IN_FD);
            p.writeStringArray(columns);
            p.writeInt(count);
            if (inline) {
                p.appendFrom(rows, 0, rows.dataSize());
                return;
            }
            java.io.FileDescriptor fd = android.system.Os.memfd_create("cursor",
                    android.system.OsConstants.MFD_CLOEXEC);
            // Owns fd from here (closed with the reply).
            ParcelFileDescriptor memfd = ParcelFileDescriptor.dup(fd);
            p.writeOwnedFileDescriptor(memfd);
            // Not closed: that would close the descriptor, which the reply sends first.
            new java.io.FileOutputStream(memfd.getFileDescriptor()).write(rows.marshall());
        } finally {
            rows.recycle();
            c.close();
        }
    }

    /** Writes {@code c}'s rows: how many. */
    private static int writeRows(Parcel p, Cursor c, String[] columns) {
        int rows = 0;
        c.moveToPosition(-1);
        while (c.moveToNext()) {
            for (int j = 0; j < columns.length; j++) {
                switch (c.getType(j)) {
                    case Cursor.FIELD_TYPE_INTEGER -> {
                        p.writeInt(LONG);
                        p.writeLong(c.getLong(j));
                    }
                    case Cursor.FIELD_TYPE_FLOAT -> {
                        p.writeInt(DOUBLE);
                        p.writeDouble(c.getDouble(j));
                    }
                    case Cursor.FIELD_TYPE_STRING -> {
                        p.writeInt(STRING);
                        p.writeString(c.getString(j));
                    }
                    case Cursor.FIELD_TYPE_BLOB -> {
                        p.writeInt(BLOB);
                        p.writeByteArray(c.getBlob(j));
                    }
                    default -> p.writeInt(NULL);
                }
            }
            rows++;
        }
        return rows;
    }
}
