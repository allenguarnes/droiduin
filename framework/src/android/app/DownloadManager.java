package android.app;

import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * {@code Context.DOWNLOAD_SERVICE}: downloads over HTTP(S) run on a thread of the app's own
 * process, following redirects, and finish with {@link #ACTION_DOWNLOAD_COMPLETE} to the app.
 * The table lives in memory: downloads and their entries end with the process (files stay).
 * Network type, charging and idle requirements are kept but not waited for (the host's
 * network is used as is); no download notifications are shown and nothing is media-scanned.
 * Without a destination a download lands in the app's cache directory; local URIs are
 * {@code file:} URIs, where AOSP gives some as {@code content://downloads/} ones.
 */
public class DownloadManager {
    public static final String ACTION_DOWNLOAD_COMPLETE = "android.intent.action.DOWNLOAD_COMPLETE";
    public static final String ACTION_NOTIFICATION_CLICKED = "android.intent.action.DOWNLOAD_NOTIFICATION_CLICKED";
    public static final String ACTION_VIEW_DOWNLOADS = "android.intent.action.VIEW_DOWNLOADS";
    public static final String COLUMN_BYTES_DOWNLOADED_SO_FAR = "bytes_so_far";
    public static final String COLUMN_DESCRIPTION = "description";
    public static final String COLUMN_ID = "_id";
    public static final String COLUMN_LAST_MODIFIED_TIMESTAMP = "last_modified_timestamp";
    @Deprecated public static final String COLUMN_LOCAL_FILENAME = "local_filename";
    public static final String COLUMN_LOCAL_URI = "local_uri";
    public static final String COLUMN_MEDIAPROVIDER_URI = "mediaprovider_uri";
    public static final String COLUMN_MEDIA_TYPE = "media_type";
    public static final String COLUMN_REASON = "reason";
    public static final String COLUMN_STATUS = "status";
    public static final String COLUMN_TITLE = "title";
    public static final String COLUMN_TOTAL_SIZE_BYTES = "total_size";
    public static final String COLUMN_URI = "uri";
    public static final int ERROR_CANNOT_RESUME = 1008;
    public static final int ERROR_DEVICE_NOT_FOUND = 1007;
    public static final int ERROR_FILE_ALREADY_EXISTS = 1009;
    public static final int ERROR_FILE_ERROR = 1001;
    public static final int ERROR_HTTP_DATA_ERROR = 1004;
    public static final int ERROR_INSUFFICIENT_SPACE = 1006;
    public static final int ERROR_TOO_MANY_REDIRECTS = 1005;
    public static final int ERROR_UNHANDLED_HTTP_CODE = 1002;
    public static final int ERROR_UNKNOWN = 1000;
    public static final String EXTRA_DOWNLOAD_ID = "extra_download_id";
    public static final String EXTRA_NOTIFICATION_CLICK_DOWNLOAD_IDS = "extra_click_download_ids";
    public static final String INTENT_EXTRAS_SORT_BY_SIZE = "android.app.DownloadManager.extra_sortBySize";
    public static final int PAUSED_QUEUED_FOR_WIFI = 3;
    public static final int PAUSED_UNKNOWN = 4;
    public static final int PAUSED_WAITING_FOR_NETWORK = 2;
    public static final int PAUSED_WAITING_TO_RETRY = 1;
    public static final int STATUS_FAILED = 16;
    public static final int STATUS_PAUSED = 4;
    public static final int STATUS_PENDING = 1;
    public static final int STATUS_RUNNING = 2;
    public static final int STATUS_SUCCESSFUL = 8;

    /** Columns of {@link #query}'s cursor, as AOSP's. */
    private static final String[] COLUMNS = {COLUMN_ID, COLUMN_LOCAL_FILENAME,
            COLUMN_MEDIAPROVIDER_URI, "destination", COLUMN_TITLE, COLUMN_DESCRIPTION, COLUMN_URI,
            COLUMN_STATUS, "hint", COLUMN_MEDIA_TYPE, COLUMN_TOTAL_SIZE_BYTES,
            COLUMN_LAST_MODIFIED_TIMESTAMP, COLUMN_BYTES_DOWNLOADED_SO_FAR, "allow_write",
            COLUMN_LOCAL_URI, COLUMN_REASON};
    private static final int MAX_REDIRECTS = 5;

    /** The process's downloads by id, oldest first. */
    private static final LinkedHashMap<Long, Download> sDownloads = new LinkedHashMap<>();
    private static long sNextId = 1;

    private final Context mContext;

    DownloadManager() {
        throw new UnsupportedOperationException();
    }

    private DownloadManager(Context context) {
        mContext = context;
    }

    /** The manager behind {@code Context.DOWNLOAD_SERVICE} for the app of {@code context}. */
    @droiduin.Internal
    public static DownloadManager create(Context context) {
        return new DownloadManager(context.getApplicationContext() != null
                ? context.getApplicationContext() : context);
    }

    /** One row; fields guarded by {@code sDownloads}. */
    private static final class Download {
        final long id;
        final Uri uri;
        String title;
        String description;
        String mediaType;
        File file;
        int status = STATUS_PENDING;
        int reason;
        long total = -1;
        long soFar;
        long modified = System.currentTimeMillis();
        volatile boolean removed;

        Download(long id, Uri uri) {
            this.id = id;
            this.uri = uri;
        }
    }

    public long enqueue(DownloadManager.Request p0) {
        Download d;
        synchronized (sDownloads) {
            d = new Download(sNextId++, p0.mUri);
            d.title = p0.mTitle != null ? p0.mTitle.toString() : null;
            d.description = p0.mDescription != null ? p0.mDescription.toString() : "";
            d.mediaType = p0.mMimeType;
            sDownloads.put(d.id, d);
        }
        final Download download = d;
        Thread t = new Thread(() -> run(download, p0), "Download-" + d.id);
        t.setDaemon(true);
        t.start();
        return d.id;
    }

    private void run(Download d, Request request) {
        int status;
        int reason = 0;
        try {
            URL url = new URL(d.uri.toString());
            HttpURLConnection c = null;
            for (int redirects = 0; ; redirects++) {
                c = (HttpURLConnection) url.openConnection();
                c.setInstanceFollowRedirects(false);
                for (String[] h : request.mHeaders) {
                    c.addRequestProperty(h[0], h[1]);
                }
                int code = c.getResponseCode();
                if (code / 100 != 3) {
                    break;
                }
                String location = c.getHeaderField("Location");
                c.disconnect();
                if (location == null || redirects == MAX_REDIRECTS) {
                    throw new HttpFailure(redirects == MAX_REDIRECTS ? ERROR_TOO_MANY_REDIRECTS
                            : ERROR_UNHANDLED_HTTP_CODE);
                }
                url = new URL(url, location);
            }
            int code = c.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                c.disconnect();
                // As AOSP: an error status is the reason; others are unhandled.
                throw new HttpFailure(code >= 400 && code < 600 ? code : ERROR_UNHANDLED_HTTP_CODE);
            }
            File file = destination(request, url, c);
            synchronized (sDownloads) {
                d.file = file;
                d.status = STATUS_RUNNING;
                d.total = c.getContentLengthLong();
                if (d.mediaType == null && c.getContentType() != null) {
                    d.mediaType = c.getContentType().split(";")[0].trim();
                }
                if (d.title == null) {
                    d.title = file.getName();
                }
            }
            try (InputStream in = c.getInputStream();
                    OutputStream out = new FileOutputStream(file)) {
                byte[] buf = new byte[64 * 1024];
                for (int n; (n = in.read(buf)) > 0; ) {
                    if (d.removed) {
                        break;
                    }
                    out.write(buf, 0, n);
                    synchronized (sDownloads) {
                        d.soFar += n;
                        d.modified = System.currentTimeMillis();
                    }
                }
            } catch (IOException e) {
                throw new HttpFailure(ERROR_HTTP_DATA_ERROR);
            } finally {
                c.disconnect();
            }
            if (d.removed) {
                file.delete();
                return;
            }
            status = STATUS_SUCCESSFUL;
        } catch (HttpFailure e) {
            status = STATUS_FAILED;
            reason = e.reason;
        } catch (IOException | RuntimeException e) {
            status = STATUS_FAILED;
            reason = e instanceof FileNotFoundException ? ERROR_FILE_ERROR : ERROR_UNKNOWN;
        }
        synchronized (sDownloads) {
            if (d.removed) {
                return;
            }
            d.status = status;
            d.reason = reason;
            if (status == STATUS_SUCCESSFUL) {
                d.total = d.soFar;
            }
            d.modified = System.currentTimeMillis();
        }
        mContext.sendBroadcast(new android.content.Intent(ACTION_DOWNLOAD_COMPLETE)
                .setPackage(mContext.getPackageName()).putExtra(EXTRA_DOWNLOAD_ID, d.id));
    }

    /** A failed download's reason. */
    private static final class HttpFailure extends IOException {
        final int reason;

        HttpFailure(int reason) {
            this.reason = reason;
        }
    }

    /**
     * The file to write: the requested one, else one in the cache directory named after the
     * URL; made unique with "-1", "-2"... as AOSP's DownloadProvider does.
     */
    private File destination(Request request, URL url, HttpURLConnection c) throws IOException {
        File file;
        if (request.mDestinationUri != null) {
            file = new File(request.mDestinationUri.getPath());
        } else {
            String name = new File(url.getPath()).getName();
            file = new File(new File(mContext.getCacheDir(), "downloads"),
                    name.isEmpty() ? "downloadfile" : name);
        }
        File dir = file.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
            throw new FileNotFoundException("Unable to create directory: " + dir);
        }
        synchronized (sDownloads) {
            String name = file.getName();
            int dot = name.lastIndexOf('.');
            String base = dot > 0 ? name.substring(0, dot) : name;
            String ext = dot > 0 ? name.substring(dot) : "";
            for (int i = 1; file.exists() || claimed(file); i++) {
                file = new File(dir, base + "-" + i + ext);
            }
            return file;
        }
    }

    /** Whether a download not finished yet writes {@code file}. */
    private static boolean claimed(File file) {
        for (Download d : sDownloads.values()) {
            if (file.equals(d.file)) {
                return true;
            }
        }
        return false;
    }

    public Cursor query(DownloadManager.Query p0) {
        MatrixCursor cursor = new MatrixCursor(COLUMNS);
        synchronized (sDownloads) {
            List<Download> rows = new ArrayList<>(sDownloads.values());
            // AOSP's default order: last modified first.
            rows.sort((a, b) -> Long.compare(b.modified, a.modified));
            for (Download d : rows) {
                if (p0.mIds != null && java.util.Arrays.stream(p0.mIds).noneMatch(i -> i == d.id)) {
                    continue;
                }
                if (p0.mStatus != null && (p0.mStatus & d.status) == 0) {
                    continue;
                }
                String local = d.file != null ? Uri.fromFile(d.file).toString() : null;
                cursor.addRow(new Object[] {d.id, d.file != null ? d.file.getPath() : null,
                        null, 4, d.title, d.description, d.uri.toString(), d.status, local,
                        d.mediaType, d.total, d.modified, d.soFar, 0, local, d.reason});
            }
        }
        return cursor;
    }

    /** As AOSP: cancels and deletes the downloads, their files too; how many there were. */
    public int remove(long... p0) {
        if (p0 == null || p0.length == 0) {
            throw new IllegalArgumentException("input param 'ids' can't be null");
        }
        int n = 0;
        synchronized (sDownloads) {
            for (long id : p0) {
                Download d = sDownloads.remove(id);
                if (d == null) {
                    continue;
                }
                n++;
                d.removed = true;
                if (d.file != null && d.status != STATUS_RUNNING) {
                    d.file.delete();
                }
            }
        }
        return n;
    }

    private Download successful(long id) {
        synchronized (sDownloads) {
            Download d = sDownloads.get(id);
            return d != null && d.status == STATUS_SUCCESSFUL ? d : null;
        }
    }

    public android.net.Uri getUriForDownloadedFile(long p0) {
        Download d = successful(p0);
        return d != null ? Uri.fromFile(d.file) : null;
    }

    public String getMimeTypeForDownloadedFile(long p0) {
        synchronized (sDownloads) {
            Download d = sDownloads.get(p0);
            return d != null ? d.mediaType : null;
        }
    }

    public android.os.ParcelFileDescriptor openDownloadedFile(long p0) throws java.io.FileNotFoundException {
        Download d = successful(p0);
        if (d == null) {
            throw new FileNotFoundException("No file found for download " + p0);
        }
        return ParcelFileDescriptor.open(d.file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Deprecated public long addCompletedDownload(String p0, String p1, boolean p2, String p3, String p4, long p5, boolean p6) {
        return addCompletedDownload(p0, p1, p2, p3, p4, p5, p6, null, null);
    }

    /** As AOSP: a finished download of the file at {@code path}, listed for {@link #query}. */
    @Deprecated public long addCompletedDownload(String p0, String p1, boolean p2, String p3, String p4, long p5, boolean p6, android.net.Uri p7, android.net.Uri p8) {
        if (p0 == null || p0.isEmpty() || p1 == null || p4 == null || p4.isEmpty()
                || p3 == null || p3.isEmpty() || p5 < 0) {
            throw new IllegalArgumentException("invalid completed download");
        }
        synchronized (sDownloads) {
            Download d = new Download(sNextId++, p7 != null ? p7 : Uri.EMPTY);
            d.title = p0;
            d.description = p1;
            d.mediaType = p3;
            d.file = new File(p4);
            d.status = STATUS_SUCCESSFUL;
            d.total = d.soFar = p5;
            sDownloads.put(d.id, d);
            return d.id;
        }
    }

    /** No mobile data limits on the desktop. */
    public static Long getMaxBytesOverMobile(android.content.Context p0) {
        return null;
    }

    public static Long getRecommendedMaxBytesOverMobile(android.content.Context p0) {
        return null;
    }

    public static class Query {
        long[] mIds;
        Integer mStatus;

        public Query() {
        }
        public android.app.DownloadManager.Query setFilterById(long... p0) {
            mIds = p0;
            return this;
        }
        public android.app.DownloadManager.Query setFilterByStatus(int p0) {
            mStatus = p0;
            return this;
        }
    }

    public static class Request {
        public static final int NETWORK_MOBILE = 1;
        public static final int NETWORK_WIFI = 2;
        public static final int VISIBILITY_HIDDEN = 2;
        public static final int VISIBILITY_VISIBLE = 0;
        public static final int VISIBILITY_VISIBLE_NOTIFY_COMPLETED = 1;
        public static final int VISIBILITY_VISIBLE_NOTIFY_ONLY_COMPLETION = 3;

        final Uri mUri;
        Uri mDestinationUri;
        final ArrayList<String[]> mHeaders = new ArrayList<>();
        CharSequence mTitle;
        CharSequence mDescription;
        String mMimeType;
        int mNotificationVisibility = VISIBILITY_VISIBLE;
        int mAllowedNetworkTypes = ~0;
        boolean mAllowedOverMetered = true;
        boolean mAllowedOverRoaming = true;
        boolean mRequiresCharging;
        boolean mRequiresDeviceIdle;

        public Request(android.net.Uri p0) {
            if (p0 == null) {
                throw new NullPointerException();
            }
            String scheme = p0.getScheme();
            if (scheme == null || (!scheme.equals("http") && !scheme.equals("https"))) {
                throw new IllegalArgumentException("Can only download HTTP/HTTPS URIs: " + p0);
            }
            mUri = p0;
        }
        public android.app.DownloadManager.Request addRequestHeader(String p0, String p1) {
            if (p0 == null) {
                throw new NullPointerException("header cannot be null");
            }
            if (p0.contains(":")) {
                throw new IllegalArgumentException("header may not contain ':'");
            }
            mHeaders.add(new String[] {p0, p1 == null ? "" : p1});
            return this;
        }
        /** No media scanner runs here. */
        @Deprecated public void allowScanningByMediaScanner() {
        }
        public android.app.DownloadManager.Request setAllowedNetworkTypes(int p0) {
            mAllowedNetworkTypes = p0;
            return this;
        }
        public android.app.DownloadManager.Request setAllowedOverMetered(boolean p0) {
            mAllowedOverMetered = p0;
            return this;
        }
        public android.app.DownloadManager.Request setAllowedOverRoaming(boolean p0) {
            mAllowedOverRoaming = p0;
            return this;
        }
        public android.app.DownloadManager.Request setDescription(CharSequence p0) {
            mDescription = p0;
            return this;
        }
        public android.app.DownloadManager.Request setDestinationInExternalFilesDir(android.content.Context p0, String p1, String p2) {
            final File file = p0.getExternalFilesDir(p1);
            if (file == null) {
                throw new IllegalStateException("Failed to get external storage files directory");
            } else if (file.exists()) {
                if (!file.isDirectory()) {
                    throw new IllegalStateException(file.getAbsolutePath()
                            + " already exists and is not a directory");
                }
            } else if (!file.mkdirs()) {
                throw new IllegalStateException("Unable to create directory: "
                        + file.getAbsolutePath());
            }
            setDestinationFromBase(file, p2);
            return this;
        }
        public android.app.DownloadManager.Request setDestinationInExternalPublicDir(String p0, String p1) {
            File file = Environment.getExternalStoragePublicDirectory(p0);
            if (file == null) {
                throw new IllegalStateException("Failed to get external storage public directory");
            }
            // AOSP's download provider creates the directory for apps targeting Q and later.
            if (file.exists() && !file.isDirectory()) {
                throw new IllegalStateException(file.getAbsolutePath()
                        + " already exists and is not a directory");
            } else if (!file.exists() && !file.mkdirs()) {
                throw new IllegalStateException("Unable to create directory: "
                        + file.getAbsolutePath());
            }
            setDestinationFromBase(file, p1);
            return this;
        }
        private void setDestinationFromBase(File base, String subPath) {
            if (subPath == null) {
                throw new NullPointerException("subPath cannot be null");
            }
            mDestinationUri = Uri.withAppendedPath(Uri.fromFile(base), subPath);
        }
        public android.app.DownloadManager.Request setDestinationUri(android.net.Uri p0) {
            if (p0 != null && !"file".equals(p0.getScheme())) {
                throw new IllegalArgumentException("Not a file URI: " + p0);
            }
            mDestinationUri = p0;
            return this;
        }
        public android.app.DownloadManager.Request setMimeType(String p0) {
            mMimeType = p0;
            return this;
        }
        /** Kept: no download notifications are shown. */
        public android.app.DownloadManager.Request setNotificationVisibility(int p0) {
            mNotificationVisibility = p0;
            return this;
        }
        public android.app.DownloadManager.Request setRequiresCharging(boolean p0) {
            mRequiresCharging = p0;
            return this;
        }
        public android.app.DownloadManager.Request setRequiresDeviceIdle(boolean p0) {
            mRequiresDeviceIdle = p0;
            return this;
        }
        @Deprecated public android.app.DownloadManager.Request setShowRunningNotification(boolean p0) {
            return setNotificationVisibility(p0 ? VISIBILITY_VISIBLE : VISIBILITY_HIDDEN);
        }
        public android.app.DownloadManager.Request setTitle(CharSequence p0) {
            mTitle = p0;
            return this;
        }
        /** No downloads UI here. */
        @Deprecated public android.app.DownloadManager.Request setVisibleInDownloadsUi(boolean p0) {
            return this;
        }
    }
}
