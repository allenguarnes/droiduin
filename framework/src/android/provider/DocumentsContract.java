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

// Derived from AOSP frameworks/base/core/java/android/provider/DocumentsContract.java @ android-15.0.0_r36

package android.provider;

/**
 * Documents provider contract: the URI helpers (build, parse, classify), and the calls into a
 * provider ({@code createDocument}, {@code renameDocument}, ...), which go through
 * {@link android.content.ContentResolver#call} as on Android. A URI belongs to a documents
 * provider when it names one of the app's own {@link DocumentsProvider}s or the built-in one
 * for files and folders picked from the desktop ({@code com.android.externalstorage.documents},
 * {@code droiduin.app.HostDocumentsProvider}). Thumbnails and web links are not implemented.
 */
public final class DocumentsContract {
    private static final String PATH_ROOT = "root";
    private static final String PATH_RECENT = "recent";
    private static final String PATH_DOCUMENT = "document";
    private static final String PATH_CHILDREN = "children";
    private static final String PATH_SEARCH = "search";
    private static final String PATH_TREE = "tree";
    private static final String PARAM_QUERY = "query";
    private static final String TAG = "DocumentsContract";

    // Provider calls and their extras (hidden on Android).
    static final String EXTRA_RESULT = "result";
    static final String METHOD_CREATE_DOCUMENT = "android:createDocument";
    static final String METHOD_RENAME_DOCUMENT = "android:renameDocument";
    static final String METHOD_DELETE_DOCUMENT = "android:deleteDocument";
    static final String METHOD_COPY_DOCUMENT = "android:copyDocument";
    static final String METHOD_MOVE_DOCUMENT = "android:moveDocument";
    static final String METHOD_IS_CHILD_DOCUMENT = "android:isChildDocument";
    static final String METHOD_REMOVE_DOCUMENT = "android:removeDocument";
    static final String METHOD_EJECT_ROOT = "android:ejectRoot";
    static final String METHOD_FIND_DOCUMENT_PATH = "android:findDocumentPath";
    static final String METHOD_CREATE_WEB_LINK_INTENT = "android:createWebLinkIntent";
    static final String METHOD_GET_DOCUMENT_METADATA = "android:getDocumentMetadata";
    static final String EXTRA_PARENT_URI = "parentUri";
    static final String EXTRA_URI = "uri";
    static final String EXTRA_TARGET_URI = "android.content.extra.TARGET_URI";
    static final String EXTRA_OPTIONS = "options";

    static android.net.Uri buildDocumentUriMaybeUsingTree(android.net.Uri baseUri,
            String documentId) {
        return isTreeUri(baseUri) ? buildDocumentUriUsingTree(baseUri, documentId)
                : buildDocumentUri(baseUri.getAuthority(), documentId);
    }

    /** Calls {@code method} of the provider of {@code uri} with {@code in}. */
    private static android.os.Bundle call(android.content.ContentResolver content,
            android.net.Uri uri, String method, android.os.Bundle in) {
        return content.call(uri.getAuthority(), method, null, in);
    }

    /** A provider's failure as Android reports it to apps targeting O or later. */
    private static void rethrowIfNecessary(Exception e) throws java.io.FileNotFoundException {
        if (e instanceof DocumentsProvider.NotFound
                && e.getCause() instanceof java.io.FileNotFoundException) {
            throw (java.io.FileNotFoundException) e.getCause();
        }
        if (e instanceof RuntimeException) {
            throw (RuntimeException) e;
        }
    }

    private static android.os.Bundle uriBundle(android.net.Uri uri) {
        android.os.Bundle in = new android.os.Bundle();
        in.putParcelable(EXTRA_URI, uri);
        return in;
    }

    private static android.net.Uri.Builder base(String authority) {
        return new android.net.Uri.Builder().scheme(android.content.ContentResolver.SCHEME_CONTENT)
                .authority(authority);
    }

    private static boolean isDocumentsProvider(android.net.Uri uri) {
        return uri != null && android.content.ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())
                && droiduin.app.Providers.get(uri.getAuthority()) instanceof DocumentsProvider;
    }

    private static boolean isRootUri(android.net.Uri uri, int pathSize) {
        if (isDocumentsProvider(uri)) {
            java.util.List<String> paths = uri.getPathSegments();
            return paths.size() == pathSize && PATH_ROOT.equals(paths.get(0));
        }
        return false;
    }

    public static final String ACTION_DOCUMENT_SETTINGS = "android.provider.action.DOCUMENT_SETTINGS";
    public static final String EXTRA_ERROR = "error";
    public static final String EXTRA_EXCLUDE_SELF = "android.provider.extra.EXCLUDE_SELF";
    public static final String EXTRA_INFO = "info";
    public static final String EXTRA_INITIAL_URI = "android.provider.extra.INITIAL_URI";
    public static final String EXTRA_LOADING = "loading";
    public static final String EXTRA_ORIENTATION = "android.provider.extra.ORIENTATION";
    public static final String EXTRA_PROMPT = "android.provider.extra.PROMPT";
    public static final String METADATA_EXIF = "android:documentExif";
    public static final String METADATA_TREE_COUNT = "android:metadataTreeCount";
    public static final String METADATA_TREE_SIZE = "android:metadataTreeSize";
    public static final String METADATA_TYPES = "android:documentMetadataTypes";
    public static final String PROVIDER_INTERFACE = "android.content.action.DOCUMENTS_PROVIDER";
    public static final String QUERY_ARG_DISPLAY_NAME = "android:query-arg-display-name";
    public static final String QUERY_ARG_EXCLUDE_MEDIA = "android:query-arg-exclude-media";
    public static final String QUERY_ARG_FILE_SIZE_OVER = "android:query-arg-file-size-over";
    public static final String QUERY_ARG_LAST_MODIFIED_AFTER = "android:query-arg-last-modified-after";
    public static final String QUERY_ARG_MIME_TYPES = "android:query-arg-mime-types";
    DocumentsContract() {
    }
    public static android.net.Uri buildChildDocumentsUri(String p0, String p1) {
        return base(p0).appendPath(PATH_DOCUMENT).appendPath(p1).appendPath(PATH_CHILDREN).build();
    }
    public static android.net.Uri buildChildDocumentsUriUsingTree(android.net.Uri p0, String p1) {
        return base(p0.getAuthority()).appendPath(PATH_TREE).appendPath(getTreeDocumentId(p0))
                .appendPath(PATH_DOCUMENT).appendPath(p1).appendPath(PATH_CHILDREN).build();
    }
    public static android.net.Uri buildDocumentUri(String p0, String p1) {
        return base(p0).appendPath(PATH_DOCUMENT).appendPath(p1).build();
    }
    public static android.net.Uri buildDocumentUriUsingTree(android.net.Uri p0, String p1) {
        return base(p0.getAuthority()).appendPath(PATH_TREE).appendPath(getTreeDocumentId(p0))
                .appendPath(PATH_DOCUMENT).appendPath(p1).build();
    }
    public static android.net.Uri buildRecentDocumentsUri(String p0, String p1) {
        return base(p0).appendPath(PATH_ROOT).appendPath(p1).appendPath(PATH_RECENT).build();
    }
    public static android.net.Uri buildRootUri(String p0, String p1) {
        return base(p0).appendPath(PATH_ROOT).appendPath(p1).build();
    }
    public static android.net.Uri buildRootsUri(String p0) {
        return base(p0).appendPath(PATH_ROOT).build();
    }
    public static android.net.Uri buildSearchDocumentsUri(String p0, String p1, String p2) {
        return base(p0).appendPath(PATH_ROOT).appendPath(p1).appendPath(PATH_SEARCH)
                .appendQueryParameter(PARAM_QUERY, p2).build();
    }
    public static android.net.Uri buildTreeDocumentUri(String p0, String p1) {
        return base(p0).appendPath(PATH_TREE).appendPath(p1).build();
    }
    public static android.net.Uri copyDocument(android.content.ContentResolver p0, android.net.Uri p1, android.net.Uri p2) throws java.io.FileNotFoundException {
        try {
            android.os.Bundle in = uriBundle(p1);
            in.putParcelable(EXTRA_TARGET_URI, p2);
            return call(p0, p1, METHOD_COPY_DOCUMENT, in).getParcelable(EXTRA_URI,
                    android.net.Uri.class);
        } catch (Exception e) {
            android.util.Log.w(TAG, "Failed to copy document: " + e);
            rethrowIfNecessary(e);
            return null;
        }
    }
    public static android.net.Uri createDocument(android.content.ContentResolver p0, android.net.Uri p1, String p2, String p3) throws java.io.FileNotFoundException {
        try {
            android.os.Bundle in = uriBundle(p1);
            in.putString(Document.COLUMN_MIME_TYPE, p2);
            in.putString(Document.COLUMN_DISPLAY_NAME, p3);
            return call(p0, p1, METHOD_CREATE_DOCUMENT, in).getParcelable(EXTRA_URI,
                    android.net.Uri.class);
        } catch (Exception e) {
            android.util.Log.w(TAG, "Failed to create document: " + e);
            rethrowIfNecessary(e);
            return null;
        }
    }
    public static android.content.IntentSender createWebLinkIntent(android.content.ContentResolver p0, android.net.Uri p1, android.os.Bundle p2) throws java.io.FileNotFoundException {
        throw new droiduin.NotImplemented("android.provider.DocumentsContract#createWebLinkIntent(android.content.ContentResolver,android.net.Uri,android.os.Bundle)");
    }
    public static boolean deleteDocument(android.content.ContentResolver p0, android.net.Uri p1) throws java.io.FileNotFoundException {
        try {
            call(p0, p1, METHOD_DELETE_DOCUMENT, uriBundle(p1));
            return true;
        } catch (Exception e) {
            android.util.Log.w(TAG, "Failed to delete document: " + e);
            rethrowIfNecessary(e);
            return false;
        }
    }
    public static void ejectRoot(android.content.ContentResolver p0, android.net.Uri p1) {
        try {
            call(p0, p1, METHOD_EJECT_ROOT, uriBundle(p1));
        } catch (Exception e) {
            android.util.Log.w(TAG, "Failed to eject: " + e);
        }
    }
    public static android.provider.DocumentsContract.Path findDocumentPath(android.content.ContentResolver p0, android.net.Uri p1) throws java.io.FileNotFoundException {
        try {
            return call(p0, p1, METHOD_FIND_DOCUMENT_PATH, uriBundle(p1)).getParcelable(
                    EXTRA_RESULT, Path.class);
        } catch (Exception e) {
            android.util.Log.w(TAG, "Failed to find path: " + e);
            rethrowIfNecessary(e);
            return null;
        }
    }
    public static String getDocumentId(android.net.Uri p0) {
        java.util.List<String> paths = p0.getPathSegments();
        if (paths.size() >= 2 && PATH_DOCUMENT.equals(paths.get(0))) {
            return paths.get(1);
        }
        if (paths.size() >= 4 && PATH_TREE.equals(paths.get(0))
                && PATH_DOCUMENT.equals(paths.get(2))) {
            return paths.get(3);
        }
        throw new IllegalArgumentException("Invalid URI: " + p0);
    }
    public static android.os.Bundle getDocumentMetadata(android.content.ContentResolver p0, android.net.Uri p1) throws java.io.FileNotFoundException {
        java.util.Objects.requireNonNull(p0, "content can not be null");
        java.util.Objects.requireNonNull(p1, "documentUri can not be null");
        try {
            return call(p0, p1, METHOD_GET_DOCUMENT_METADATA, uriBundle(p1));
        } catch (Exception e) {
            android.util.Log.w(TAG, "Failed to get document metadata");
            rethrowIfNecessary(e);
            return null;
        }
    }
    public static android.graphics.Bitmap getDocumentThumbnail(android.content.ContentResolver p0, android.net.Uri p1, android.graphics.Point p2, android.os.CancellationSignal p3) throws java.io.FileNotFoundException {
        throw new droiduin.NotImplemented("android.provider.DocumentsContract#getDocumentThumbnail(android.content.ContentResolver,android.net.Uri,android.graphics.Point,android.os.CancellationSignal)");
    }
    public static String getRootId(android.net.Uri p0) {
        java.util.List<String> paths = p0.getPathSegments();
        if (paths.size() >= 2 && PATH_ROOT.equals(paths.get(0))) {
            return paths.get(1);
        }
        throw new IllegalArgumentException("Invalid URI: " + p0);
    }
    public static String getSearchDocumentsQuery(android.net.Uri p0) {
        return p0.getQueryParameter(PARAM_QUERY);
    }
    public static String getTreeDocumentId(android.net.Uri p0) {
        java.util.List<String> paths = p0.getPathSegments();
        if (paths.size() >= 2 && PATH_TREE.equals(paths.get(0))) {
            return paths.get(1);
        }
        throw new IllegalArgumentException("Invalid URI: " + p0);
    }
    public static boolean isChildDocument(android.content.ContentResolver p0, android.net.Uri p1, android.net.Uri p2) throws java.io.FileNotFoundException {
        java.util.Objects.requireNonNull(p0, "content can not be null");
        java.util.Objects.requireNonNull(p1, "parentDocumentUri can not be null");
        java.util.Objects.requireNonNull(p2, "childDocumentUri can not be null");
        try {
            android.os.Bundle in = uriBundle(p1);
            in.putParcelable(EXTRA_TARGET_URI, p2);
            android.os.Bundle out = call(p0, p1, METHOD_IS_CHILD_DOCUMENT, in);
            if (out == null || !out.containsKey(EXTRA_RESULT)) {
                throw new IllegalStateException("No result from isChildDocument");
            }
            return out.getBoolean(EXTRA_RESULT);
        } catch (Exception e) {
            android.util.Log.w(TAG, "Failed to check child document: " + e);
            rethrowIfNecessary(e);
            return false;
        }
    }
    public static boolean isDocumentUri(android.content.Context p0, android.net.Uri p1) {
        if (isDocumentsProvider(p1)) {
            java.util.List<String> paths = p1.getPathSegments();
            if (paths.size() == 2) {
                return PATH_DOCUMENT.equals(paths.get(0));
            } else if (paths.size() == 4) {
                return PATH_TREE.equals(paths.get(0)) && PATH_DOCUMENT.equals(paths.get(2));
            }
        }
        return false;
    }
    public static boolean isRootUri(android.content.Context p0, android.net.Uri p1) {
        java.util.Objects.requireNonNull(p0, "context can not be null");
        return isRootUri(p1, 2);
    }
    public static boolean isRootsUri(android.content.Context p0, android.net.Uri p1) {
        java.util.Objects.requireNonNull(p0, "context can not be null");
        return isRootUri(p1, 1);
    }
    public static boolean isTreeUri(android.net.Uri p0) {
        java.util.List<String> paths = p0.getPathSegments();
        return paths.size() >= 2 && PATH_TREE.equals(paths.get(0));
    }
    public static android.net.Uri moveDocument(android.content.ContentResolver p0, android.net.Uri p1, android.net.Uri p2, android.net.Uri p3) throws java.io.FileNotFoundException {
        try {
            android.os.Bundle in = uriBundle(p1);
            in.putParcelable(EXTRA_PARENT_URI, p2);
            in.putParcelable(EXTRA_TARGET_URI, p3);
            return call(p0, p1, METHOD_MOVE_DOCUMENT, in).getParcelable(EXTRA_URI,
                    android.net.Uri.class);
        } catch (Exception e) {
            android.util.Log.w(TAG, "Failed to move document: " + e);
            rethrowIfNecessary(e);
            return null;
        }
    }
    public static boolean removeDocument(android.content.ContentResolver p0, android.net.Uri p1, android.net.Uri p2) throws java.io.FileNotFoundException {
        try {
            android.os.Bundle in = uriBundle(p1);
            in.putParcelable(EXTRA_PARENT_URI, p2);
            call(p0, p1, METHOD_REMOVE_DOCUMENT, in);
            return true;
        } catch (Exception e) {
            android.util.Log.w(TAG, "Failed to remove document: " + e);
            rethrowIfNecessary(e);
            return false;
        }
    }
    public static android.net.Uri renameDocument(android.content.ContentResolver p0, android.net.Uri p1, String p2) throws java.io.FileNotFoundException {
        try {
            android.os.Bundle in = uriBundle(p1);
            in.putString(Document.COLUMN_DISPLAY_NAME, p2);
            android.net.Uri out = call(p0, p1, METHOD_RENAME_DOCUMENT, in).getParcelable(
                    EXTRA_URI, android.net.Uri.class);
            return out != null ? out : p1;
        } catch (Exception e) {
            android.util.Log.w(TAG, "Failed to rename document: " + e);
            rethrowIfNecessary(e);
            return null;
        }
    }
    public static final class Document {
        public static final String COLUMN_DISPLAY_NAME = "_display_name";
        public static final String COLUMN_DOCUMENT_ID = "document_id";
        public static final String COLUMN_FLAGS = "flags";
        public static final String COLUMN_ICON = "icon";
        public static final String COLUMN_LAST_MODIFIED = "last_modified";
        public static final String COLUMN_MIME_TYPE = "mime_type";
        public static final String COLUMN_SIZE = "_size";
        public static final String COLUMN_SUMMARY = "summary";
        public static final int FLAG_DIR_BLOCKS_OPEN_DOCUMENT_TREE = 32768;
        public static final int FLAG_DIR_PREFERS_GRID = 16;
        public static final int FLAG_DIR_PREFERS_LAST_MODIFIED = 32;
        public static final int FLAG_DIR_SUPPORTS_CREATE = 8;
        public static final int FLAG_PARTIAL = 8192;
        public static final int FLAG_SUPPORTS_COPY = 128;
        public static final int FLAG_SUPPORTS_DELETE = 4;
        public static final int FLAG_SUPPORTS_METADATA = 16384;
        public static final int FLAG_SUPPORTS_MOVE = 256;
        public static final int FLAG_SUPPORTS_REMOVE = 1024;
        public static final int FLAG_SUPPORTS_RENAME = 64;
        public static final int FLAG_SUPPORTS_SETTINGS = 2048;
        public static final int FLAG_SUPPORTS_THUMBNAIL = 1;
        public static final int FLAG_SUPPORTS_WRITE = 2;
        public static final int FLAG_VIRTUAL_DOCUMENT = 512;
        public static final int FLAG_WEB_LINKABLE = 4096;
        public static final String MIME_TYPE_DIR = "vnd.android.document/directory";
        Document() {
        }
    }
    public static final class Path implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.provider.DocumentsContract.Path> CREATOR = null;
        private final String mRootId;
        private final java.util.List<String> mPath;

        public Path(String p0, java.util.List<java.lang.String> p1) {
            mRootId = p0;
            mPath = java.util.Objects.requireNonNull(p1, "path");
            if (p1.isEmpty()) {
                throw new IllegalArgumentException("path can't be empty");
            }
        }
        public int describeContents() {
            return 0;
        }
        public java.util.List<java.lang.String> getPath() {
            return mPath;
        }
        public String getRootId() {
            return mRootId;
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.provider.DocumentsContract.Path#writeToParcel(android.os.Parcel,int)");
        }
    }
    public static final class Root {
        public static final String COLUMN_AVAILABLE_BYTES = "available_bytes";
        public static final String COLUMN_CAPACITY_BYTES = "capacity_bytes";
        public static final String COLUMN_DOCUMENT_ID = "document_id";
        public static final String COLUMN_FLAGS = "flags";
        public static final String COLUMN_ICON = "icon";
        public static final String COLUMN_MIME_TYPES = "mime_types";
        public static final String COLUMN_QUERY_ARGS = "query_args";
        public static final String COLUMN_ROOT_ID = "root_id";
        public static final String COLUMN_SUMMARY = "summary";
        public static final String COLUMN_TITLE = "title";
        public static final int FLAG_EMPTY = 64;
        public static final int FLAG_LOCAL_ONLY = 2;
        public static final int FLAG_SUPPORTS_CREATE = 1;
        public static final int FLAG_SUPPORTS_EJECT = 32;
        public static final int FLAG_SUPPORTS_IS_CHILD = 16;
        public static final int FLAG_SUPPORTS_RECENTS = 4;
        public static final int FLAG_SUPPORTS_SEARCH = 8;
        public static final String MIME_TYPE_ITEM = "vnd.android.document/root";
        Root() {
        }
    }
}
