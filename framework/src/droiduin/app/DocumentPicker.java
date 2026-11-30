package droiduin.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.Log;

import java.util.ArrayList;

/**
 * Android's document picker (DocumentsUI) as the desktop's file chooser:
 * {@code ACTION_OPEN_DOCUMENT} and {@code ACTION_GET_CONTENT} (one file, or several with
 * {@code EXTRA_ALLOW_MULTIPLE}; the intent's type and {@code EXTRA_MIME_TYPES} as filters),
 * {@code ACTION_CREATE_DOCUMENT} (save as, {@code EXTRA_TITLE} as the suggested name) and
 * {@code ACTION_OPEN_DOCUMENT_TREE} (a folder). It opens in {@code EXTRA_INITIAL_URI} when
 * the app holds a grant for that document, else in a folder the app already sees (the natives
 * choose). The chooser runs on a thread of its own while
 * the app goes on; the caller then gets {@code onActivityResult}: RESULT_OK with the
 * picked document's URI ({@link HostDocumentsProvider}; a tree URI for a folder; several as
 * {@code ClipData}), or RESULT_CANCELED.
 *
 * <p>The app may write what it picks, except from {@code ACTION_GET_CONTENT} without
 * {@code FLAG_GRANT_WRITE_URI_PERMISSION}, as DocumentsUI grants. Headless runs
 * ({@code droiduin.headless}) show no chooser and answer RESULT_CANCELED, unless tests name a
 * fake portal's bus ({@code DROIDUIN_PORTAL_BUS}).
 *
 * <p>The chooser stands in for DocumentsUI, a full-screen activity over the caller
 * ({@link ActivityTask#startOutside}): the caller pauses and stops while it is up, then gets
 * {@code onRestart}/{@code onStart}, its result and {@code onResume}.
 */
final class DocumentPicker {
    private static final String TAG = "DocumentPicker";

    private DocumentPicker() {}

    /** Whether {@code intent} asks for the document picker. */
    static boolean handles(Intent intent) {
        if (intent.getComponent() != null) {
            return false;
        }
        String action = intent.getAction();
        return Intent.ACTION_OPEN_DOCUMENT.equals(action)
                || Intent.ACTION_GET_CONTENT.equals(action)
                || Intent.ACTION_CREATE_DOCUMENT.equals(action)
                || Intent.ACTION_OPEN_DOCUMENT_TREE.equals(action);
    }

    /**
     * Whether the picker takes {@code intent} before the app's own activities: implicit and
     * for no package. On Android, DocumentsUI's {@code GET_CONTENT} filter has priority 100
     * and the other picker actions are the system's, so an app whose own picker declares
     * them (Google Drive's {@code GetContentActivity}) still gets DocumentsUI, which never
     * lists the calling app.
     */
    static boolean overridesApp(Intent intent) {
        return handles(intent) && intent.getPackage() == null;
    }

    /** Shows the chooser for {@code intent}; {@code caller} gets the result. */
    static void start(Intent intent, Activity caller, int requestCode) {
        String action = intent.getAction();
        String kind = switch (action) {
            case Intent.ACTION_CREATE_DOCUMENT -> "save";
            case Intent.ACTION_OPEN_DOCUMENT_TREE -> "tree";
            default -> "open";
        };
        boolean getContent = Intent.ACTION_GET_CONTENT.equals(action);
        boolean multiple = kind.equals("open")
                && intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false);
        boolean write = !getContent
                || (intent.getFlags() & Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0;
        String[] mimeTypes = mimeTypes(intent, kind);
        String name = intent.getStringExtra(Intent.EXTRA_TITLE);
        if (name == null || name.isEmpty()) {
            name = "untitled";
        }
        String title = intent.getStringExtra(DocumentsContract.EXTRA_PROMPT);
        if (title == null || title.isEmpty()) {
            title = switch (kind) {
                case "save" -> "Save file";
                case "tree" -> "Choose folder";
                default -> multiple ? "Open files" : "Open file";
            };
        }
        if ("1".equals(System.getProperty("droiduin.headless"))
                && System.getenv("DROIDUIN_PORTAL_BUS") == null) {
            Log.i(TAG, "Headless: no file chooser for " + action);
            ActivityTask.postResult(caller, requestCode, Activity.RESULT_CANCELED, null);
            return;
        }
        Log.i(TAG, "Asking the desktop's file chooser for " + action);
        final String fName = name;
        final String fTitle = title;
        final String initial = HostDocuments.hostPath(
                intent.getParcelableExtra(DocumentsContract.EXTRA_INITIAL_URI, Uri.class));
        ActivityTask.Outside documents = ActivityTask.startOutside(caller, requestCode, true);
        Thread t = new Thread(() -> {
            String[] picked = HostDocuments.pick(kind, multiple, write, fTitle, fName, initial,
                    mimeTypes);
            Intent data = result(picked, kind, write, getContent, mimeTypes);
            Log.i(TAG, data != null ? "Picked " + (data.getData() != null ? data.getData()
                    : data.getClipData().getItemCount() + " documents") : "Cancelled");
            documents.finish(data != null ? Activity.RESULT_OK : Activity.RESULT_CANCELED, data);
        }, "DocumentPicker");
        t.setDaemon(true);
        t.start();
    }

    /** The filters: the intent's type, else its {@code EXTRA_MIME_TYPES}; none for a folder. */
    private static String[] mimeTypes(Intent intent, String kind) {
        if (kind.equals("tree")) {
            return new String[0];
        }
        ArrayList<String> out = new ArrayList<>();
        String[] extra = intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES);
        if (extra != null && !kind.equals("save")) {
            for (String m : extra) {
                if (m != null && !m.isEmpty()) {
                    out.add(m);
                }
            }
        }
        String type = intent.getType();
        if (out.isEmpty() && type != null && !type.isEmpty()) {
            out.add(type);
        }
        return out.toArray(new String[0]);
    }

    /** The result intent for what was picked; null when nothing was. */
    private static Intent result(String[] picked, String kind, boolean write, boolean getContent,
            String[] mimeTypes) {
        if (picked == null || picked.length < 2) {
            return null;
        }
        ArrayList<Uri> uris = new ArrayList<>();
        for (int i = 0; i + 1 < picked.length; i += 2) {
            uris.add(HostDocuments.add(picked[i], picked[i + 1], kind.equals("tree"), write));
        }
        Intent data = new Intent();
        int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION;
        if (write) {
            flags |= Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        }
        if (!getContent) {
            flags |= Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION;
        }
        if (kind.equals("tree")) {
            flags |= Intent.FLAG_GRANT_PREFIX_URI_PERMISSION;
        }
        data.addFlags(flags);
        if (uris.size() == 1) {
            data.setData(uris.get(0));
        } else {
            ClipData clip = new ClipData(null,
                    mimeTypes.length > 0 ? mimeTypes : new String[] {"*/*"},
                    new ClipData.Item(uris.get(0)));
            for (int i = 1; i < uris.size(); i++) {
                clip.addItem(new ClipData.Item(uris.get(i)));
            }
            data.setClipData(clip);
        }
        return data;
    }
}
