package com.example.documents;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.UriPermission;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.util.Log;
import androidx.documentfile.provider.DocumentFile;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Exercises the document picker for tests/framework/documents.sh: the {@code step} extra
 * says what to do, each result is logged as one line (tag Documents), then it finishes.
 * <ul>
 * <li>{@code open}, {@code multiple}, {@code create}, {@code tree}, {@code cancel}: start the
 * picker intent and report the result (reading, writing, DocumentFile operations and refused
 * paths outside the grant; {@code secret} names a host file outside it); the app's own
 * picker ({@link OwnPicker}) also takes {@code open} and {@code multiple}, as Google Drive's;
 * <li>{@code own}: {@code GET_CONTENT} for the app's own package, which its picker takes;
 * <li>{@code kept}: no picker; list a kept tree with DocumentFile ({@code release=1}: then
 * release it);
 * <li>{@code released}: the kept grants, and listing the {@code tree} URI.
 * <li>{@code initial}: {@code OPEN_DOCUMENT} with the {@code initial} URI as
 * {@code EXTRA_INITIAL_URI}, cancelled (the test checks where the chooser opened);
 * <li>{@code legacy}: list the {@code tree} URI (an id of the earlier form) and read
 * {@code sub/renamed.txt} in it.
 * </ul>
 * Each tree's display path is computed as UniFile's {@code getFilePath} does (Mihon shows it
 * for its storage folder; see {@link #filePath}). Its own lifecycle, and where the result
 * comes in it, are logged under tag {@link #LIFE}.
 */
public class MainActivity extends Activity {
    static final String TAG = "Documents";
    static final int REQUEST = 7;
    static final String LIFE = "DocumentsLife";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String step = getIntent().getStringExtra("step");
        Intent pick;
        switch (step) {
            case "open":
                pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("*/*")
                        .putExtra(Intent.EXTRA_MIME_TYPES, new String[] {"text/plain", "image/png"});
                break;
            case "multiple":
                pick = new Intent(Intent.ACTION_GET_CONTENT).setType("text/plain")
                        .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                break;
            case "create":
                pick = new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/plain")
                        .putExtra(Intent.EXTRA_TITLE, "saved.txt");
                break;
            case "own":
                pick = new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("*/*").setPackage(getPackageName());
                break;
            case "tree":
            case "cancel":
                pick = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                break;
            case "initial":
                pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").putExtra(
                        DocumentsContract.EXTRA_INITIAL_URI,
                        Uri.parse(getIntent().getStringExtra("initial")));
                break;
            case "legacy":
                legacy();
                finish();
                return;
            case "kept":
                kept();
                finish();
                return;
            case "released":
                released();
                finish();
                return;
            default:
                Log.d(TAG, "unknown step " + step);
                finish();
                return;
        }
        android.content.ComponentName resolved = pick.resolveActivity(getPackageManager());
        Log.d(TAG, "resolves=" + (resolved != null ? resolved.getPackageName() : null));
        startActivityForResult(pick, REQUEST);
    }

    @Override
    protected void onRestart() {
        super.onRestart();
        Log.d(LIFE, "restart");
    }

    @Override
    protected void onStart() {
        super.onStart();
        Log.d(LIFE, "start");
    }

    @Override
    protected void onResume() {
        super.onResume();
        Log.d(LIFE, "resume");
    }

    @Override
    protected void onPause() {
        super.onPause();
        Log.d(LIFE, "pause");
    }

    @Override
    protected void onStop() {
        super.onStop();
        Log.d(LIFE, "stop");
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        Log.d(LIFE, "result " + resultCode);
        String step = getIntent().getStringExtra("step");
        try {
            if (resultCode != RESULT_OK) {
                Log.d(TAG, step + " code=" + resultCode + " data=" + data);
            } else if (step.equals("open")) {
                Uri uri = data.getData();
                Log.d(TAG, "open code=" + resultCode + " name=" + displayName(uri) + " size="
                        + size(uri) + " type=" + getContentResolver().getType(uri) + " text="
                        + read(uri));
            } else if (step.equals("multiple")) {
                ClipData clip = data.getClipData();
                ArrayList<String> texts = new ArrayList<>();
                for (int i = 0; i < clip.getItemCount(); i++) {
                    texts.add(read(clip.getItemAt(i).getUri()));
                }
                String write;
                try {
                    write(clip.getItemAt(0).getUri(), "changed");
                    write = "ok";
                } catch (Exception e) {
                    write = "refused";
                }
                Log.d(TAG, "multiple code=" + resultCode + " data=" + data.getData() + " clip="
                        + clip.getItemCount() + " texts=" + String.join(",", texts) + " write="
                        + write);
            } else if (step.equals("create")) {
                Uri uri = data.getData();
                write(uri, "written");
                Log.d(TAG, "create code=" + resultCode + " name=" + displayName(uri)
                        + " text=" + read(uri));
            } else if (step.equals("tree")) {
                tree(data.getData(), data.getFlags());
            }
        } catch (Exception e) {
            Log.d(TAG, step + " failed: " + e);
        }
        finish();
    }

    private void tree(Uri tree, int flags) throws Exception {
        String treeId = DocumentsContract.getTreeDocumentId(tree);
        Log.d(TAG, "tree uri=" + tree);
        Log.d(TAG, "tree isTree=" + DocumentsContract.isTreeUri(tree) + " persistable="
                + ((flags & Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) != 0));
        getContentResolver().takePersistableUriPermission(tree,
                Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        Log.d(TAG, "tree kept=" + getContentResolver().getPersistedUriPermissions().size());

        DocumentFile root = DocumentFile.fromTreeUri(this, tree);
        Log.d(TAG, "tree root dir=" + root.isDirectory() + " canWrite=" + root.canWrite()
                + " list=" + names(root));
        Log.d(TAG, "tree name=" + root.getName() + " path=" + filePath(root.getUri()));
        DocumentFile sub = root.createDirectory("sub");
        DocumentFile note = sub.createFile("text/plain", "note");
        write(note.getUri(), "hello");
        Log.d(TAG, "tree create dir=" + sub.isDirectory() + " file=" + note.getName() + " len="
                + note.length() + " modified=" + (note.lastModified() > 0) + " canWrite="
                + note.canWrite() + " exists=" + note.exists());
        boolean renamed = note.renameTo("renamed.txt");
        DocumentFile old = root.findFile("old.txt");
        boolean deleted = old != null && old.delete();
        Log.d(TAG, "tree rename=" + renamed + " name=" + note.getName() + " delete=" + deleted
                + " oldExists=" + (old != null && old.exists()) + " list=" + names(root) + " sub="
                + names(sub));

        String secret = getIntent().getStringExtra("secret");
        String parent = treeId.substring(0, treeId.lastIndexOf('/'));
        Log.d(TAG, "tree outside parent="
                + refused(DocumentsContract.buildDocumentUriUsingTree(tree, parent))
                + " secret=" + refused(DocumentsContract.buildDocumentUri(tree.getAuthority(),
                        ":" + secret.substring(1)))
                + " dotdot=" + refused(DocumentsContract.buildDocumentUriUsingTree(tree,
                        treeId + "/../secret.txt"))
                + " link=" + refused(DocumentsContract.buildDocumentUriUsingTree(tree,
                        treeId + "/escape")));
    }

    private void kept() {
        List<UriPermission> kept = getContentResolver().getPersistedUriPermissions();
        Log.d(TAG, "kept n=" + kept.size());
        for (UriPermission p : kept) {
            DocumentFile root = DocumentFile.fromTreeUri(this, p.getUri());
            DocumentFile sub = root.findFile("sub");
            DocumentFile renamed = sub != null ? sub.findFile("renamed.txt") : null;
            String text;
            try {
                text = renamed != null ? read(renamed.getUri()) : "none";
            } catch (Exception e) {
                text = e.toString();
            }
            Log.d(TAG, "kept read=" + p.isReadPermission() + " write=" + p.isWritePermission()
                    + " list=" + names(root) + " text=" + text);
            if ("1".equals(getIntent().getStringExtra("release"))) {
                getContentResolver().releasePersistableUriPermission(p.getUri(),
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                Log.d(TAG, "released now=" + getContentResolver().getPersistedUriPermissions()
                        .size());
            }
        }
    }

    private void released() {
        Uri tree = Uri.parse(getIntent().getStringExtra("tree"));
        Log.d(TAG, "released n=" + getContentResolver().getPersistedUriPermissions().size()
                + " list=" + refused(DocumentsContract.buildChildDocumentsUriUsingTree(tree,
                        DocumentsContract.getTreeDocumentId(tree))));
    }

    private void legacy() {
        Uri tree = Uri.parse(getIntent().getStringExtra("tree"));
        DocumentFile root = DocumentFile.fromTreeUri(this, tree);
        DocumentFile sub = root.findFile("sub");
        String text;
        try {
            text = read(sub.findFile("renamed.txt").getUri());
        } catch (Exception e) {
            text = e.toString();
        }
        Log.d(TAG, "legacy name=" + root.getName() + " list=" + names(root) + " text=" + text);
    }

    /**
     * The file path of an ExternalStorageProvider document, as UniFile
     * ({@code DocumentsContractApi19.getFilePath}) and many apps copying it compute it: the id
     * is {@code <volume>:<path>}; {@code primary} is the external storage directory, another
     * volume is found by name in the external cache dirs' paths; else null.
     */
    private String filePath(Uri uri) {
        String[] split = DocumentsContract.getDocumentId(uri).split(":");
        String type = split[0];
        String path = split[1];
        if ("primary".equalsIgnoreCase(type)) {
            return android.os.Environment.getExternalStorageDirectory() + "/" + path;
        }
        String volume = null;
        for (java.io.File dir : getExternalCacheDirs()) {
            String p = dir.getPath();
            int i = p.indexOf(type);
            if (i >= 0) {
                volume = p.substring(0, i + type.length());
            }
        }
        return volume != null ? volume + "/" + path : null;
    }

    /** "refused" when querying and opening {@code uri} both fail, else what worked. */
    private String refused(Uri uri) {
        String got = "refused";
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null) {
                got = "query";
            }
        } catch (Exception e) {
            // refused
        }
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            got = "open:" + new String(readAll(in), StandardCharsets.UTF_8);
        } catch (Exception e) {
            // refused
        }
        return got;
    }

    private static String names(DocumentFile dir) {
        ArrayList<String> names = new ArrayList<>();
        for (DocumentFile f : dir.listFiles()) {
            names.add(f.getName());
        }
        Collections.sort(names);
        return String.join(",", names);
    }

    private String displayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri,
                new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            return c != null && c.moveToFirst() ? c.getString(0) : null;
        }
    }

    private long size(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, new String[] {OpenableColumns.SIZE},
                null, null, null)) {
            return c != null && c.moveToFirst() ? c.getLong(0) : -1;
        }
    }

    private String read(Uri uri) throws Exception {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            return new String(readAll(in), StandardCharsets.UTF_8);
        }
    }

    private void write(Uri uri, String text) throws Exception {
        try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static byte[] readAll(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        for (int n; (n = in.read(buf)) > 0; ) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }
}
