/*
 * Copyright (C) 2013 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// Derived from AOSP frameworks/base/core/java/android/provider/DocumentsProvider.java @ android-15.0.0_r36

package android.provider;

import android.content.ClipDescription;
import android.content.ContentProvider;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.IntentSender;
import android.content.pm.ProviderInfo;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.graphics.Point;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract.Document;
import android.provider.DocumentsContract.Path;
import android.util.Log;

import java.io.FileNotFoundException;
import java.util.LinkedList;
import java.util.List;
import java.util.Objects;

/**
 * Base class for a document provider: routes {@code content://} queries, opens and
 * {@code call}s (what {@link DocumentsContract} sends) to the document methods, as AOSP does.
 * Droiduin: in process, so there are no permission checks or URI grants (the caller is always
 * the app itself), and the manifest checks of {@code attachInfo} (exported, MANAGE_DOCUMENTS)
 * are left out. A provider attached without an authority answers any. A
 * {@link FileNotFoundException} from a {@code call} reaches {@link DocumentsContract}'s
 * callers as itself, as on Android.
 */
public abstract class DocumentsProvider extends ContentProvider {
    private static final String TAG = "DocumentsProvider";

    private static final int MATCH_ROOTS = 1;
    private static final int MATCH_ROOT = 2;
    private static final int MATCH_RECENT = 3;
    private static final int MATCH_SEARCH = 4;
    private static final int MATCH_DOCUMENT = 5;
    private static final int MATCH_CHILDREN = 6;
    private static final int MATCH_DOCUMENT_TREE = 7;
    private static final int MATCH_CHILDREN_TREE = 8;

    /** Null: any authority (a built-in provider attached without one). */
    private String mAuthority;

    /** A {@code call} failed with this {@link FileNotFoundException}. */
    static final class NotFound extends RuntimeException {
        NotFound(FileNotFoundException cause) {
            super(cause.getMessage(), cause);
        }
    }

    public DocumentsProvider() {
    }

    @Override
    public void attachInfo(Context context, ProviderInfo info) {
        if (info != null && info.authority != null) {
            mAuthority = info.authority.split(";")[0];
        }
        super.attachInfo(context, info);
    }

    /** AOSP's UriMatcher table, on the path alone. */
    private static int match(Uri uri) {
        List<String> s = uri.getPathSegments();
        int n = s.size();
        if (n == 0) {
            return -1;
        }
        switch (s.get(0)) {
            case "root":
                if (n == 1) {
                    return MATCH_ROOTS;
                }
                if (n == 2) {
                    return MATCH_ROOT;
                }
                if (n == 3 && s.get(2).equals("recent")) {
                    return MATCH_RECENT;
                }
                if (n == 3 && s.get(2).equals("search")) {
                    return MATCH_SEARCH;
                }
                return -1;
            case "document":
                if (n == 2) {
                    return MATCH_DOCUMENT;
                }
                return n == 3 && s.get(2).equals("children") ? MATCH_CHILDREN : -1;
            case "tree":
                if (n < 4 || !s.get(2).equals("document")) {
                    return -1;
                }
                if (n == 4) {
                    return MATCH_DOCUMENT_TREE;
                }
                return n == 5 && s.get(4).equals("children") ? MATCH_CHILDREN_TREE : -1;
            default:
                return -1;
        }
    }

    public boolean isChildDocument(String parentDocumentId, String documentId) {
        return false;
    }

    private void enforceTreeForExtraUris(Bundle extras) {
        enforceTree(extras.getParcelable(DocumentsContract.EXTRA_URI, Uri.class));
        enforceTree(extras.getParcelable(DocumentsContract.EXTRA_PARENT_URI, Uri.class));
        enforceTree(extras.getParcelable(DocumentsContract.EXTRA_TARGET_URI, Uri.class));
    }

    /** A tree URI may only name its tree's documents. */
    private void enforceTree(Uri documentUri) {
        if (documentUri != null && DocumentsContract.isTreeUri(documentUri)) {
            final String parent = DocumentsContract.getTreeDocumentId(documentUri);
            final String child = DocumentsContract.getDocumentId(documentUri);
            if (Objects.equals(parent, child)) {
                return;
            }
            if (!isChildDocument(parent, child)) {
                throw new SecurityException(
                        "Document " + child + " is not a descendant of " + parent);
            }
        }
    }

    public String createDocument(String parentDocumentId, String mimeType, String displayName)
            throws FileNotFoundException {
        throw new UnsupportedOperationException("Create not supported");
    }

    public String renameDocument(String documentId, String displayName)
            throws FileNotFoundException {
        throw new UnsupportedOperationException("Rename not supported");
    }

    public void deleteDocument(String documentId) throws FileNotFoundException {
        throw new UnsupportedOperationException("Delete not supported");
    }

    public String copyDocument(String sourceDocumentId, String targetParentDocumentId)
            throws FileNotFoundException {
        throw new UnsupportedOperationException("Copy not supported");
    }

    public String moveDocument(String sourceDocumentId, String sourceParentDocumentId,
            String targetParentDocumentId) throws FileNotFoundException {
        throw new UnsupportedOperationException("Move not supported");
    }

    public void removeDocument(String documentId, String parentDocumentId)
            throws FileNotFoundException {
        throw new UnsupportedOperationException("Remove not supported");
    }

    public Path findDocumentPath(String parentDocumentId, String childDocumentId)
            throws FileNotFoundException {
        throw new UnsupportedOperationException("findDocumentPath not supported.");
    }

    public IntentSender createWebLinkIntent(String documentId, Bundle options)
            throws FileNotFoundException {
        throw new UnsupportedOperationException("createWebLink is not supported.");
    }

    public abstract Cursor queryRoots(String[] projection) throws FileNotFoundException;

    public Cursor queryRecentDocuments(String rootId, String[] projection)
            throws FileNotFoundException {
        throw new UnsupportedOperationException("Recent not supported");
    }

    public Cursor queryRecentDocuments(String rootId, String[] projection, Bundle queryArgs,
            CancellationSignal signal) throws FileNotFoundException {
        Objects.requireNonNull(rootId, "rootId can not be null");
        Cursor c = queryRecentDocuments(rootId, projection);
        Bundle extras = new Bundle();
        c.setExtras(extras);
        extras.putStringArray(ContentResolver.EXTRA_HONORED_ARGS, new String[0]);
        return c;
    }

    public abstract Cursor queryDocument(String documentId, String[] projection)
            throws FileNotFoundException;

    public abstract Cursor queryChildDocuments(
            String parentDocumentId, String[] projection, String sortOrder)
            throws FileNotFoundException;

    public Cursor queryChildDocuments(String parentDocumentId, String[] projection,
            Bundle queryArgs) throws FileNotFoundException {
        return queryChildDocuments(parentDocumentId, projection, getSortClause(queryArgs));
    }

    public Cursor querySearchDocuments(String rootId, String query, String[] projection)
            throws FileNotFoundException {
        throw new UnsupportedOperationException("Search not supported");
    }

    public Cursor querySearchDocuments(String rootId, String[] projection, Bundle queryArgs)
            throws FileNotFoundException {
        Objects.requireNonNull(rootId, "rootId can not be null");
        Objects.requireNonNull(queryArgs, "queryArgs can not be null");
        return querySearchDocuments(rootId,
                queryArgs.getString(DocumentsContract.QUERY_ARG_DISPLAY_NAME, ""), projection);
    }

    public void ejectRoot(String rootId) {
        throw new UnsupportedOperationException("Eject not supported");
    }

    public Bundle getDocumentMetadata(String documentId) throws FileNotFoundException {
        throw new UnsupportedOperationException("Metadata not supported");
    }

    public String getDocumentType(String documentId) throws FileNotFoundException {
        try (Cursor cursor = queryDocument(documentId, null)) {
            if (cursor.moveToFirst()) {
                return cursor.getString(cursor.getColumnIndexOrThrow(Document.COLUMN_MIME_TYPE));
            }
            return null;
        }
    }

    public abstract ParcelFileDescriptor openDocument(String documentId, String mode,
            CancellationSignal signal) throws FileNotFoundException;

    public AssetFileDescriptor openDocumentThumbnail(String documentId, Point sizeHint,
            CancellationSignal signal) throws FileNotFoundException {
        throw new UnsupportedOperationException("Thumbnails not supported");
    }

    public AssetFileDescriptor openTypedDocument(String documentId, String mimeTypeFilter,
            Bundle opts, CancellationSignal signal) throws FileNotFoundException {
        throw new FileNotFoundException("The requested MIME type is not supported.");
    }

    @Override
    public final Cursor query(Uri uri, String[] projection, String selection,
            String[] selectionArgs, String sortOrder) {
        // The Bundle form is the transport method, as on Android O and later.
        throw new UnsupportedOperationException("Pre-Android-O query format not supported.");
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
            String[] selectionArgs, String sortOrder, CancellationSignal cancellationSignal) {
        throw new UnsupportedOperationException("Pre-Android-O query format not supported.");
    }

    @Override
    public final Cursor query(Uri uri, String[] projection, Bundle queryArgs,
            CancellationSignal cancellationSignal) {
        try {
            switch (match(uri)) {
                case MATCH_ROOTS:
                    return queryRoots(projection);
                case MATCH_RECENT:
                    return queryRecentDocuments(DocumentsContract.getRootId(uri), projection,
                            queryArgs, cancellationSignal);
                case MATCH_SEARCH:
                    return querySearchDocuments(DocumentsContract.getRootId(uri), projection,
                            searchArgs(uri, queryArgs));
                case MATCH_DOCUMENT:
                case MATCH_DOCUMENT_TREE:
                    enforceTree(uri);
                    return queryDocument(DocumentsContract.getDocumentId(uri), projection);
                case MATCH_CHILDREN:
                case MATCH_CHILDREN_TREE:
                    enforceTree(uri);
                    return queryChildDocuments(DocumentsContract.getDocumentId(uri), projection,
                            queryArgs);
                default:
                    throw new UnsupportedOperationException("Unsupported Uri " + uri);
            }
        } catch (FileNotFoundException e) {
            Log.w(TAG, "Failed during query: " + e);
            return null;
        }
    }

    /** Query arguments of a search URI: its {@code query} as the display name to match. */
    private static Bundle searchArgs(Uri uri, Bundle queryArgs) {
        Bundle args = queryArgs != null ? new Bundle(queryArgs) : new Bundle();
        String query = DocumentsContract.getSearchDocumentsQuery(uri);
        if (query != null && !args.containsKey(DocumentsContract.QUERY_ARG_DISPLAY_NAME)) {
            args.putString(DocumentsContract.QUERY_ARG_DISPLAY_NAME, query);
        }
        return args;
    }

    private static String getSortClause(Bundle queryArgs) {
        return queryArgs != null ? queryArgs.getString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER)
                : null;
    }

    @Override
    public final String getType(Uri uri) {
        try {
            switch (match(uri)) {
                case MATCH_ROOT:
                    return DocumentsContract.Root.MIME_TYPE_ITEM;
                case MATCH_DOCUMENT:
                case MATCH_DOCUMENT_TREE:
                    enforceTree(uri);
                    return getDocumentType(DocumentsContract.getDocumentId(uri));
                default:
                    return null;
            }
        } catch (FileNotFoundException e) {
            Log.w(TAG, "Failed during getType: " + e);
            return null;
        }
    }

    @Override
    public final String getTypeAnonymous(Uri uri) {
        return match(uri) == MATCH_ROOT ? DocumentsContract.Root.MIME_TYPE_ITEM : null;
    }

    /** A tree document's plain document URI (there are no grants to extend). */
    @Override
    public Uri canonicalize(Uri uri) {
        if (match(uri) == MATCH_DOCUMENT_TREE) {
            enforceTree(uri);
            return DocumentsContract.buildDocumentUri(uri.getAuthority(),
                    DocumentsContract.getDocumentId(uri));
        }
        return null;
    }

    @Override
    public final Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("Insert not supported");
    }

    @Override
    public final int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Delete not supported");
    }

    @Override
    public final int update(Uri uri, ContentValues values, String selection,
            String[] selectionArgs) {
        throw new UnsupportedOperationException("Update not supported");
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        if (!method.startsWith("android:")) {
            // Not a platform method.
            return super.call(method, arg, extras);
        }
        try {
            return callUnchecked(method, arg, extras);
        } catch (FileNotFoundException e) {
            throw new NotFound(e);
        }
    }

    private Bundle callUnchecked(String method, String arg, Bundle extras)
            throws FileNotFoundException {
        final Bundle out = new Bundle();
        enforceTreeForExtraUris(extras);
        final Uri extraUri = extras.getParcelable(DocumentsContract.EXTRA_URI, Uri.class);
        final Uri extraTargetUri =
                extras.getParcelable(DocumentsContract.EXTRA_TARGET_URI, Uri.class);
        final Uri extraParentUri =
                extras.getParcelable(DocumentsContract.EXTRA_PARENT_URI, Uri.class);

        if (DocumentsContract.METHOD_EJECT_ROOT.equals(method)) {
            ejectRoot(DocumentsContract.getRootId(extraUri));
            return out;
        }

        final Uri documentUri = extraUri;
        final String authority = documentUri.getAuthority();
        final String documentId = DocumentsContract.getDocumentId(documentUri);
        if (mAuthority != null && !mAuthority.equals(authority)) {
            throw new SecurityException(
                    "Requested authority " + authority + " doesn't match provider " + mAuthority);
        }

        if (DocumentsContract.METHOD_IS_CHILD_DOCUMENT.equals(method)) {
            final Uri childUri = extraTargetUri;
            final String childId = DocumentsContract.getDocumentId(childUri);
            out.putBoolean(DocumentsContract.EXTRA_RESULT,
                    Objects.equals(authority, childUri.getAuthority())
                            && isChildDocument(documentId, childId));
        } else if (DocumentsContract.METHOD_CREATE_DOCUMENT.equals(method)) {
            final String mimeType = extras.getString(Document.COLUMN_MIME_TYPE);
            final String displayName = extras.getString(Document.COLUMN_DISPLAY_NAME);
            final String newDocumentId = createDocument(documentId, mimeType, displayName);
            out.putParcelable(DocumentsContract.EXTRA_URI,
                    DocumentsContract.buildDocumentUriMaybeUsingTree(documentUri, newDocumentId));
        } else if (DocumentsContract.METHOD_CREATE_WEB_LINK_INTENT.equals(method)) {
            final Bundle options = extras.getBundle(DocumentsContract.EXTRA_OPTIONS);
            out.putParcelable(DocumentsContract.EXTRA_RESULT,
                    createWebLinkIntent(documentId, options));
        } else if (DocumentsContract.METHOD_RENAME_DOCUMENT.equals(method)) {
            final String displayName = extras.getString(Document.COLUMN_DISPLAY_NAME);
            final String newDocumentId = renameDocument(documentId, displayName);
            if (newDocumentId != null) {
                out.putParcelable(DocumentsContract.EXTRA_URI,
                        DocumentsContract.buildDocumentUriMaybeUsingTree(documentUri,
                                newDocumentId));
            }
        } else if (DocumentsContract.METHOD_DELETE_DOCUMENT.equals(method)) {
            deleteDocument(documentId);
        } else if (DocumentsContract.METHOD_COPY_DOCUMENT.equals(method)) {
            final String targetId = DocumentsContract.getDocumentId(extraTargetUri);
            final String newDocumentId = copyDocument(documentId, targetId);
            if (newDocumentId != null) {
                out.putParcelable(DocumentsContract.EXTRA_URI,
                        DocumentsContract.buildDocumentUriMaybeUsingTree(documentUri,
                                newDocumentId));
            }
        } else if (DocumentsContract.METHOD_MOVE_DOCUMENT.equals(method)) {
            final String parentSourceId = DocumentsContract.getDocumentId(extraParentUri);
            final String targetId = DocumentsContract.getDocumentId(extraTargetUri);
            final String newDocumentId = moveDocument(documentId, parentSourceId, targetId);
            if (newDocumentId != null) {
                out.putParcelable(DocumentsContract.EXTRA_URI,
                        DocumentsContract.buildDocumentUriMaybeUsingTree(documentUri,
                                newDocumentId));
            }
        } else if (DocumentsContract.METHOD_REMOVE_DOCUMENT.equals(method)) {
            final String parentSourceId = DocumentsContract.getDocumentId(extraParentUri);
            removeDocument(documentId, parentSourceId);
        } else if (DocumentsContract.METHOD_FIND_DOCUMENT_PATH.equals(method)) {
            final boolean isTreeUri = DocumentsContract.isTreeUri(documentUri);
            final String parentDocumentId = isTreeUri
                    ? DocumentsContract.getTreeDocumentId(documentUri) : null;
            Path path = findDocumentPath(parentDocumentId, documentId);
            // Never more than the tree, for a tree URI.
            if (isTreeUri) {
                if (!Objects.equals(path.getPath().get(0), parentDocumentId)) {
                    LinkedList<String> docs = new LinkedList<>(path.getPath());
                    while (docs.size() > 1 && !Objects.equals(docs.getFirst(), parentDocumentId)) {
                        docs.removeFirst();
                    }
                    path = new Path(null, docs);
                }
                if (path.getRootId() != null) {
                    path = new Path(null, path.getPath());
                }
            }
            out.putParcelable(DocumentsContract.EXTRA_RESULT, path);
        } else if (DocumentsContract.METHOD_GET_DOCUMENT_METADATA.equals(method)) {
            return getDocumentMetadata(documentId);
        } else {
            throw new UnsupportedOperationException("Method not supported " + method);
        }
        return out;
    }

    /** No-op: in one process there are no URI grants to revoke. */
    public final void revokeDocumentPermission(String documentId) {
    }

    @Override
    public final ParcelFileDescriptor openFile(Uri uri, String mode)
            throws FileNotFoundException {
        enforceTree(uri);
        return openDocument(DocumentsContract.getDocumentId(uri), mode, null);
    }

    @Override
    public final ParcelFileDescriptor openFile(Uri uri, String mode, CancellationSignal signal)
            throws FileNotFoundException {
        enforceTree(uri);
        return openDocument(DocumentsContract.getDocumentId(uri), mode, signal);
    }

    @Override
    public final AssetFileDescriptor openAssetFile(Uri uri, String mode)
            throws FileNotFoundException {
        enforceTree(uri);
        final ParcelFileDescriptor fd =
                openDocument(DocumentsContract.getDocumentId(uri), mode, null);
        return fd != null ? new AssetFileDescriptor(fd, 0, -1) : null;
    }

    @Override
    public final AssetFileDescriptor openAssetFile(Uri uri, String mode,
            CancellationSignal signal) throws FileNotFoundException {
        enforceTree(uri);
        final ParcelFileDescriptor fd =
                openDocument(DocumentsContract.getDocumentId(uri), mode, signal);
        return fd != null ? new AssetFileDescriptor(fd, 0, -1) : null;
    }

    @Override
    public final AssetFileDescriptor openTypedAssetFile(Uri uri, String mimeTypeFilter,
            Bundle opts) throws FileNotFoundException {
        return openTypedAssetFileImpl(uri, mimeTypeFilter, opts, null);
    }

    @Override
    public final AssetFileDescriptor openTypedAssetFile(Uri uri, String mimeTypeFilter,
            Bundle opts, CancellationSignal signal) throws FileNotFoundException {
        return openTypedAssetFileImpl(uri, mimeTypeFilter, opts, signal);
    }

    public String[] getDocumentStreamTypes(String documentId, String mimeTypeFilter) {
        try (Cursor cursor = queryDocument(documentId, null)) {
            if (cursor.moveToFirst()) {
                final String mimeType =
                        cursor.getString(cursor.getColumnIndexOrThrow(Document.COLUMN_MIME_TYPE));
                final long flags =
                        cursor.getLong(cursor.getColumnIndexOrThrow(Document.COLUMN_FLAGS));
                if ((flags & Document.FLAG_VIRTUAL_DOCUMENT) == 0 && mimeType != null
                        && ClipDescription.compareMimeTypes(mimeType, mimeTypeFilter)) {
                    return new String[] {mimeType};
                }
            }
        } catch (FileNotFoundException e) {
            return null;
        }
        // No streamable MIME types.
        return null;
    }

    @Override
    public String[] getStreamTypes(Uri uri, String mimeTypeFilter) {
        enforceTree(uri);
        return getDocumentStreamTypes(DocumentsContract.getDocumentId(uri), mimeTypeFilter);
    }

    private AssetFileDescriptor openTypedAssetFileImpl(Uri uri, String mimeTypeFilter,
            Bundle opts, CancellationSignal signal) throws FileNotFoundException {
        enforceTree(uri);
        final String documentId = DocumentsContract.getDocumentId(uri);
        if (opts != null && opts.containsKey(ContentResolver.EXTRA_SIZE)) {
            final Point sizeHint = opts.getParcelable(ContentResolver.EXTRA_SIZE, Point.class);
            return openDocumentThumbnail(documentId, sizeHint, signal);
        }
        if ("*/*".equals(mimeTypeFilter)) {
            // Anything goes: the untyped open is good enough.
            return openAssetFile(uri, "r");
        }
        final String baseType = getType(uri);
        if (baseType != null && ClipDescription.compareMimeTypes(baseType, mimeTypeFilter)) {
            return openAssetFile(uri, "r");
        }
        return openTypedDocument(documentId, mimeTypeFilter, opts, signal);
    }
}
