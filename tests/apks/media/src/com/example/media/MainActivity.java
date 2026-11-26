package com.example.media;

import android.app.Activity;
import android.app.PendingIntent;
import android.app.RecoverableSecurityException;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Intent;
import android.database.ContentObserver;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.provider.MediaStore;
import android.util.Log;
import android.util.Size;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Exercises MediaStore for tests/framework/media.sh: the {@code step} extra says what to do,
 * each result is logged as one line (tag Media), then it finishes.
 * <ul>
 * <li>{@code all}: query each collection with projection, selection and sort; open a file;
 * load thumbnails; insert an image through IS_PENDING and publish it; see a file written
 * outside MediaStore appear (observer); scan a file; requests and deletes, own and not;
 * insertImage; version and generation;
 * <li>{@code list}: the names in each collection, and the ids of all files;
 * <li>{@code bench}: the time of the first images query and its count.
 * </ul>
 */
public class MainActivity extends Activity {
    static final String TAG = "Media";
    static final int DELETE_OTHER = 1;
    static final int FAVORITE_OWN = 2;

    private Uri mOther;
    private long mOtherSize;
    private Uri mOwn;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String step = getIntent().getStringExtra("step");
        if ("list".equals(step)) {
            list();
            finish();
        } else if ("bench".equals(step)) {
            long start = System.nanoTime();
            Cursor c = getContentResolver().query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    new String[] {"_id", "_display_name", "width"}, null, null,
                    "date_modified DESC");
            int n = c.getCount();
            c.close();
            log("bench images=" + n + " ms=" + (System.nanoTime() - start) / 1000000);
            start = System.nanoTime();
            c = getContentResolver().query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    new String[] {"_id", "_display_name", "width"}, null, null,
                    "date_modified DESC");
            n = c.getCount();
            c.close();
            log("bench again images=" + n + " ms=" + (System.nanoTime() - start) / 1000000);
            finish();
        } else {
            final ContentResolver cr = getContentResolver();
            new Thread(() -> {
                try {
                    all(cr);
                } catch (Exception e) {
                    log("error " + e);
                    Log.e(TAG, "failed", e);
                    runOnUiThread(this::finish);
                    return;
                }
                runOnUiThread(this::requests);
            }).start();
        }
    }

    static void log(String s) {
        Log.d(TAG, s);
    }

    private void list() {
        ContentResolver cr = getContentResolver();
        log("images " + names(cr, MediaStore.Images.Media.EXTERNAL_CONTENT_URI));
        log("ids " + join(cr.query(MediaStore.Files.getContentUri("external"),
                new String[] {"_id"}, null, null, "_display_name"), 0));
        log("video " + names(cr, MediaStore.Video.Media.EXTERNAL_CONTENT_URI));
        log("audio " + names(cr, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI));
        log("downloads " + names(cr, MediaStore.Downloads.EXTERNAL_CONTENT_URI));
        log("files " + names(cr, MediaStore.Files.getContentUri("external")));
    }

    /** slow.png's row: its size and whether it is {@code size}. */
    private static String slowRow(ContentResolver cr, Uri images, int size) {
        try (Cursor c = cr.query(images, new String[] {"width", "height", "_size"},
                "_display_name = ?", new String[] {"slow.png"}, null)) {
            return !c.moveToFirst() ? "-" : c.getInt(0) + "x" + c.getInt(1) + " size="
                    + (c.getLong(2) == size ? "ok" : c.getLong(2));
        }
    }

    private static String names(ContentResolver cr, Uri uri) {
        return join(cr.query(uri, new String[] {"_display_name"}, null, null,
                "_display_name"), 0);
    }

    /** Column {@code column} of every row, comma-separated; closes the cursor. */
    private static String join(Cursor c, int column) {
        StringBuilder sb = new StringBuilder();
        while (c.moveToNext()) {
            sb.append(sb.length() > 0 ? "," : "").append(c.getString(column));
        }
        c.close();
        return sb.length() > 0 ? sb.toString() : "-";
    }

    private void all(ContentResolver cr) throws Exception {
        Uri images = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        Cursor c = cr.query(images, new String[] {"_id", "_display_name", "mime_type", "width",
                "height", "orientation", "relative_path", "bucket_display_name", "_data",
                "_size", "datetaken", "volume_name", "is_pending"},
                "mime_type IN (?, ?)", new String[] {"image/png", "image/jpeg"},
                "_display_name ASC");
        log("images n=" + c.getCount());
        while (c.moveToNext()) {
            log("image " + c.getString(1) + " " + c.getString(2) + " " + c.getInt(3) + "x"
                    + c.getInt(4) + " o=" + c.getInt(5) + " rel=" + c.getString(6) + " bucket="
                    + c.getString(7) + " data=" + c.getString(8) + " size="
                    + (c.getLong(9) == new File(c.getString(8)).length() ? "ok" : c.getLong(9))
                    + " volume=" + c.getString(11) + " pending=" + c.getInt(12)
                    + (c.getString(1).equals("b.jpg") ? " taken=" + c.getLong(10) : ""));
            if (c.getString(1).equals("a.png")) {
                mOther = ContentUris.withAppendedId(images, c.getLong(0));
                mOtherSize = c.getLong(9);
            }
        }
        c.close();
        log("select " + join(cr.query(images, new String[] {"_display_name"},
                "width > ? AND (_display_name LIKE ? OR bucket_display_name = ?)",
                new String[] {"30", "b%", "Sub"}, "_display_name DESC"), 0));
        // SQLite's ICU REGEXP, as on Android: the pattern must match the whole value.
        log("regexp " + join(cr.query(images, new String[] {"_display_name"},
                "_data REGEXP '.*/Pictures/[^/]+\\.(png|jpg)$' AND _data NOT REGEXP '/[^/]+$'"
                        + " AND _display_name NOT REGEXP ?",
                new String[] {"(?i)A\\..*"}, "_display_name"), 0));
        Bundle args = new Bundle();
        args.putInt(ContentResolver.QUERY_ARG_LIMIT, 1);
        args.putInt(ContentResolver.QUERY_ARG_OFFSET, 1);
        args.putStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS,
                new String[] {"_display_name"});
        args.putInt(ContentResolver.QUERY_ARG_SORT_DIRECTION,
                ContentResolver.QUERY_SORT_DIRECTION_ASCENDING);
        c = cr.query(images, new String[] {"_display_name"}, args, null);
        String[] honored = c.getExtras().getStringArray(ContentResolver.EXTRA_HONORED_ARGS);
        log("limit " + join(c, 0) + " honored=" + (honored != null ? honored.length : 0));
        log("albums by group " + join(cr.query(images, new String[] {"bucket_display_name",
                "COUNT(*)"}, "1) GROUP BY (bucket_display_name", null, "bucket_display_name"), 0));

        c = cr.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, new String[] {"_id",
                "_display_name", "mime_type", "width", "height", "duration"}, null, null, null);
        Uri video = null;
        while (c.moveToNext()) {
            video = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    c.getLong(0));
            log("video " + c.getString(1) + " " + c.getString(2) + " " + c.getInt(3) + "x"
                    + c.getInt(4) + " duration=" + (c.getLong(5) / 100 * 100));
        }
        c.close();
        c = cr.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, new String[] {"_display_name",
                "title", "artist", "album", "duration", "is_music"}, "is_music != 0", null, null);
        while (c.moveToNext()) {
            log("audio " + c.getString(0) + " title=" + c.getString(1) + " artist="
                    + c.getString(2) + " album=" + c.getString(3) + " duration="
                    + (c.getLong(4) / 100 * 100) + " music=" + c.getInt(5));
        }
        c.close();
        c = cr.query(MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI, new String[] {"album",
                "artist", "numsongs"}, null, null, null);
        while (c.moveToNext()) {
            log("album " + c.getString(0) + " artist=" + c.getString(1) + " songs="
                    + c.getInt(2));
        }
        c.close();
        log("downloads " + names(cr, MediaStore.Downloads.EXTERNAL_CONTENT_URI));
        log("files " + names(cr, MediaStore.Files.getContentUri("external")));

        log("type " + cr.getType(mOther) + " dir=" + cr.getType(images));
        long size;
        try (InputStream in = cr.openInputStream(mOther)) {
            byte[] buf = new byte[8192];
            size = 0;
            for (int n; (n = in.read(buf)) > 0; ) {
                size += n;
            }
        }
        log("open read=" + (size == mOtherSize ? "all" : size));
        Bitmap thumb = cr.loadThumbnail(mOther, new Size(20, 20), null);
        log("thumbnail image " + thumb.getWidth() + "x" + thumb.getHeight());
        thumb = cr.loadThumbnail(video, new Size(64, 64), null);
        log("thumbnail video " + (thumb != null && thumb.getWidth() > 0));

        // Observers, then the save-to-gallery flow.
        HandlerThread thread = new HandlerThread("observer");
        thread.start();
        final AtomicInteger changes = new AtomicInteger();
        final AtomicReference<CountDownLatch> latch =
                new AtomicReference<>(new CountDownLatch(1));
        cr.registerContentObserver(images, true, new ContentObserver(new Handler(
                thread.getLooper())) {
            @Override
            public void onChange(boolean self, Uri uri) {
                changes.incrementAndGet();
                latch.get().countDown();
            }
        });
        long generation = MediaStore.getGeneration(this, MediaStore.VOLUME_EXTERNAL_PRIMARY);
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, "saved");
        values.put(MediaStore.MediaColumns.MIME_TYPE, "image/png");
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/Saved");
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        mOwn = cr.insert(images, values);
        log("insert " + (mOwn != null && mOwn.toString().startsWith(images + "/")));
        log("pending hidden=" + names(cr, images).contains("saved"));
        c = cr.query(mOwn, new String[] {"_display_name", "is_pending", "_data"}, null, null,
                null);
        c.moveToFirst();
        log("pending item " + c.getString(0) + " pending=" + c.getInt(1) + " file="
                + new File(c.getString(2)).getName().replaceAll("-[0-9]+-", "-N-"));
        c.close();
        Bitmap bitmap = Bitmap.createBitmap(20, 10, Bitmap.Config.ARGB_8888);
        try (OutputStream out = cr.openOutputStream(mOwn)) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
        values.clear();
        values.put(MediaStore.MediaColumns.IS_PENDING, 0);
        log("publish " + cr.update(mOwn, values, null, null));
        c = cr.query(mOwn, new String[] {"_display_name", "is_pending", "_data", "width",
                "height", "relative_path", "owner_package_name"}, null, null, null);
        c.moveToFirst();
        log("published " + c.getString(0) + " pending=" + c.getInt(1) + " data="
                + c.getString(2) + " " + c.getInt(3) + "x" + c.getInt(4) + " rel="
                + c.getString(5) + " owner=" + c.getString(6));
        c.close();
        log("observer " + (changes.get() > 0));
        log("generation " + (MediaStore.getGeneration(this, "external_primary") > generation)
                + " version=" + !MediaStore.getVersion(this).isEmpty());

        // A file written outside MediaStore shows up (inotify), and observers hear it. First
        // the notifications already posted (the publish's) reach the observer, so only a later
        // one counts.
        final Handler observerHandler = new Handler(thread.getLooper());
        final CountDownLatch drained = new CountDownLatch(1);
        observerHandler.post(drained::countDown);
        drained.await(5, TimeUnit.SECONDS);
        latch.set(new CountDownLatch(1));
        File pictures = Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_PICTURES);
        try (FileOutputStream out = new FileOutputStream(new File(pictures, "outside.png"))) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
        boolean heard = latch.get().await(5, TimeUnit.SECONDS);
        log("outside heard=" + heard + " listed=" + names(cr, images).contains("outside.png"));

        // A file still being written is listed as it is (here a folder moved in, which is
        // walked, holds it), and read again when its writer closes it, even at the same size
        // and time.
        java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, png);
        File staging = new File(pictures, ".slow");
        File slowDir = new File(pictures, "Slow");
        staging.mkdir();
        try (java.io.RandomAccessFile out = new java.io.RandomAccessFile(
                new File(staging, "slow.png"), "rw")) {
            out.write(new byte[png.size()]);
            staging.renameTo(slowDir);
            log("slow open " + slowRow(cr, images, png.size()));
            out.seek(0);
            out.write(png.toByteArray());
        }
        log("slow closed " + slowRow(cr, images, png.size()));
        new File(slowDir, "slow.png").delete();
        slowDir.delete();

        // scanFile indexes a new file at once.
        File download = Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS);
        try (FileOutputStream out = new FileOutputStream(new File(download, "scanned.png"))) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
        final CountDownLatch scanned = new CountDownLatch(1);
        final AtomicReference<Uri> scannedUri = new AtomicReference<>();
        MediaScannerConnection.scanFile(this, new String[] {
            new File(download, "scanned.png").getPath()}, null, (path, uri) -> {
                scannedUri.set(uri);
                scanned.countDown();
            });
        scanned.await(5, TimeUnit.SECONDS);
        log("scan " + (scannedUri.get() != null) + " downloads="
                + names(cr, MediaStore.Downloads.EXTERNAL_CONTENT_URI));

        try {
            cr.delete(mOther, null, null);
            log("delete other=deleted");
        } catch (RecoverableSecurityException e) {
            log("delete other=" + e.getClass().getSimpleName() + " action="
                    + (e.getUserAction().getActionIntent() != null));
        }
        log("delete other by selection=" + cr.delete(images, "_display_name = ?",
                new String[] {"a.png"}));
        values.clear();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, "renamed.png");
        log("rename own=" + cr.update(mOwn, values, null, null) + " " + names(cr, images));

        String legacy = MediaStore.Images.Media.insertImage(cr, bitmap, "legacy", "made here");
        c = cr.query(Uri.parse(legacy), new String[] {"_display_name", "relative_path",
                "description", "mime_type"}, null, null, null);
        c.moveToFirst();
        log("insertImage " + c.getString(0) + " rel=" + c.getString(1) + " description="
                + c.getString(2) + " " + c.getString(3));
        c.close();
    }

    /** Requests: another's item is cancelled, the app's own carried out. */
    private void requests() {
        PendingIntent pi = MediaStore.createDeleteRequest(getContentResolver(),
                Collections.singletonList(mOther));
        try {
            startIntentSenderForResult(pi.getIntentSender(), DELETE_OTHER, null, 0, 0, 0);
        } catch (Exception e) {
            log("request error " + e);
            finish();
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        ContentResolver cr = getContentResolver();
        if (request == DELETE_OTHER) {
            log("delete request result=" + result + " kept="
                    + names(cr, MediaStore.Images.Media.EXTERNAL_CONTENT_URI).contains("a.png"));
            PendingIntent pi = MediaStore.createFavoriteRequest(cr,
                    Collections.singletonList(mOwn), true);
            try {
                startIntentSenderForResult(pi.getIntentSender(), FAVORITE_OWN, null, 0, 0, 0);
            } catch (Exception e) {
                log("request error " + e);
                finish();
            }
        } else if (request == FAVORITE_OWN) {
            Cursor c = cr.query(mOwn, new String[] {"is_favorite"}, null, null, null);
            c.moveToFirst();
            log("favorite request result=" + result + " favorite=" + c.getInt(0));
            c.close();
            log("delete own=" + cr.delete(mOwn, null, null) + " "
                    + names(cr, MediaStore.Images.Media.EXTERNAL_CONTENT_URI));
            finish();
        }
    }
}
