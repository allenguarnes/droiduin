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
 * Documents provider contract: the pure URI helpers (build, parse, classify). A URI belongs to a
 * documents provider when it names one of the app's own {@link DocumentsProvider}s, the only
 * providers in this process. The calls into a provider ({@code createDocument} and the like)
 * are not implemented yet.
 */
public final class DocumentsContract {
    private static final String PATH_ROOT = "root";
    private static final String PATH_RECENT = "recent";
    private static final String PATH_DOCUMENT = "document";
    private static final String PATH_CHILDREN = "children";
    private static final String PATH_SEARCH = "search";
    private static final String PATH_TREE = "tree";
    private static final String PARAM_QUERY = "query";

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
        throw new droiduin.NotImplemented("android.provider.DocumentsContract#copyDocument(android.content.ContentResolver,android.net.Uri,android.net.Uri)");
    }
    public static android.net.Uri createDocument(android.content.ContentResolver p0, android.net.Uri p1, String p2, String p3) throws java.io.FileNotFoundException {
        throw new droiduin.NotImplemented("android.provider.DocumentsContract#createDocument(android.content.ContentResolver,android.net.Uri,java.lang.String,java.lang.String)");
    }
    public static android.content.IntentSender createWebLinkIntent(android.content.ContentResolver p0, android.net.Uri p1, android.os.Bundle p2) throws java.io.FileNotFoundException {
        throw new droiduin.NotImplemented("android.provider.DocumentsContract#createWebLinkIntent(android.content.ContentResolver,android.net.Uri,android.os.Bundle)");
    }
    public static boolean deleteDocument(android.content.ContentResolver p0, android.net.Uri p1) throws java.io.FileNotFoundException {
        throw new droiduin.NotImplemented("android.provider.DocumentsContract#deleteDocument(android.content.ContentResolver,android.net.Uri)");
    }
    public static void ejectRoot(android.content.ContentResolver p0, android.net.Uri p1) {
        throw new droiduin.NotImplemented("android.provider.DocumentsContract#ejectRoot(android.content.ContentResolver,android.net.Uri)");
    }
    public static android.provider.DocumentsContract.Path findDocumentPath(android.content.ContentResolver p0, android.net.Uri p1) throws java.io.FileNotFoundException {
        throw new droiduin.NotImplemented("android.provider.DocumentsContract#findDocumentPath(android.content.ContentResolver,android.net.Uri)");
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
        throw new droiduin.NotImplemented("android.provider.DocumentsContract#getDocumentMetadata(android.content.ContentResolver,android.net.Uri)");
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
        throw new droiduin.NotImplemented("android.provider.DocumentsContract#isChildDocument(android.content.ContentResolver,android.net.Uri,android.net.Uri)");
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
        throw new droiduin.NotImplemented("android.provider.DocumentsContract#moveDocument(android.content.ContentResolver,android.net.Uri,android.net.Uri,android.net.Uri)");
    }
    public static boolean removeDocument(android.content.ContentResolver p0, android.net.Uri p1, android.net.Uri p2) throws java.io.FileNotFoundException {
        throw new droiduin.NotImplemented("android.provider.DocumentsContract#removeDocument(android.content.ContentResolver,android.net.Uri,android.net.Uri)");
    }
    public static android.net.Uri renameDocument(android.content.ContentResolver p0, android.net.Uri p1, String p2) throws java.io.FileNotFoundException {
        throw new droiduin.NotImplemented("android.provider.DocumentsContract#renameDocument(android.content.ContentResolver,android.net.Uri,java.lang.String)");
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
