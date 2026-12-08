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
 * {@code ACTION_OPEN_DOCUMENT_TREE} (a folder), and {@code ACTION_PICK} of pictures or videos
 * (their type, or a MediaStore images or video collection as data), which it answers as
 * {@code ACTION_GET_CONTENT} with that filter. It opens in {@code EXTRA_INITIAL_URI} when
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
 *
 * <p>The user may choose an installed app to pick instead (in Droiduin Hub; the settings
 * store's {@code droiduin.picker_app}): an {@code ACTION_PICK} of pictures or videos or an
 * {@code ACTION_GET_CONTENT} that one of its activities takes then goes to that app, through
 * droiduin-system ({@link RemoteActivities}, which resolves it among that app's filters and
 * grants the result's URIs to the caller). What its activities don't take, a chosen app no
 * longer installed, and the other picker actions (the system's alone on Android) stay with
 * the desktop's chooser. The calling app's own picker is never chosen for it.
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
                || Intent.ACTION_OPEN_DOCUMENT_TREE.equals(action)
                || intent.getPackage() == null && pickedMedia(intent) != null;
    }

    /**
     * Whether the picker takes {@code intent} before the app's own activities, and before
     * any other app's: implicit and for no package. This is where who picks is decided. On
     * Android, DocumentsUI's {@code GET_CONTENT} filter has priority 100 and the other picker
     * actions are the system's, so an app whose own picker declares them (Google Drive's
     * {@code GetContentActivity}) still gets DocumentsUI, which never lists the calling app.
     * An {@code ACTION_PICK} of pictures or videos goes to the desktop's chooser too, rather
     * than to an installed gallery (Google Photos): the desktop holds the user's files. The
     * user may choose an app to pick instead ({@link #start} hands it on). Either way the app
     * is told, and starts, the system's picker, never its own activities.
     */
    static boolean overridesApp(Intent intent) {
        return handles(intent) && intent.getPackage() == null;
    }

    /**
     * For an {@code ACTION_PICK} of pictures or videos, the chooser's filter
     * ({@code image/*} or {@code video/*}): by its type, else by its data, a MediaStore
     * images or video collection. Null for any other intent (a contact pick).
     */
    private static String pickedMedia(Intent intent) {
        if (!Intent.ACTION_PICK.equals(intent.getAction())) {
            return null;
        }
        String type = intent.getType();
        if (type == null) {
            // content://media/<volume>/images/media or .../video/media
            Uri data = intent.getData();
            java.util.List<String> path = data != null && "media".equals(data.getAuthority())
                    ? data.getPathSegments() : java.util.List.of();
            if (path.size() == 3 && path.get(2).equals("media")) {
                type = path.get(1).equals("images") ? "image/*" : path.get(1) + "/*";
            } else {
                return null;
            }
        }
        if (type.startsWith("image/") || type.equals("vnd.android.cursor.dir/image")) {
            return "image/*";
        }
        if (type.startsWith("video/") || type.equals("vnd.android.cursor.dir/video")) {
            return "video/*";
        }
        return null;
    }

    /**
     * The package the user chose to pick for the other apps (in the Hub) when {@code intent}
     * is one it may take: an implicit {@code ACTION_PICK} of pictures or videos or
     * {@code ACTION_GET_CONTENT}, from another app than the chosen one. Null otherwise, and
     * when the desktop's chooser picks (the default).
     */
    private static String chosenApp(Intent intent) {
        if (intent.getComponent() != null || intent.getPackage() != null
                || !Intent.ACTION_GET_CONTENT.equals(intent.getAction())
                        && pickedMedia(intent) == null) {
            return null;
        }
        String app = droiduin.settings.SystemSettings.get(
                droiduin.settings.SystemSettings.DROIDUIN, "picker_app");
        app = app != null ? app.trim() : "";
        android.app.Application own = Services.application();
        return app.isEmpty() || own != null && app.equals(own.getPackageName()) ? null : app;
    }

    /**
     * Starts {@code intent} in {@code app}, the chosen picker, for the caller's result:
     * whether one of its activities took it.
     */
    private static boolean startIn(String app, Intent intent, Activity caller,
            int requestCode) {
        try {
            if (RemoteActivities.start(caller, new Intent(intent).setPackage(app),
                    requestCode)) {
                Log.i(TAG, app + " picks for " + intent.getAction());
                return true;
            }
        } catch (SecurityException e) {
            Log.w(TAG, app + " may not be started for " + intent.getAction() + ": " + e);
        }
        Log.i(TAG, app + " takes no " + intent + "; the desktop's chooser picks");
        return false;
    }

    /**
     * Shows the chooser for {@code intent}, or starts the app the user chose to pick;
     * {@code caller} gets the result.
     */
    static void start(Intent intent, Activity caller, int requestCode) {
        String app = chosenApp(intent);
        if (app != null && startIn(app, intent, caller, requestCode)) {
            return;
        }
        String action = intent.getAction();
        String kind = switch (action) {
            case Intent.ACTION_CREATE_DOCUMENT -> "save";
            case Intent.ACTION_OPEN_DOCUMENT_TREE -> "tree";
            default -> "open";
        };
        String media = pickedMedia(intent);
        boolean getContent = Intent.ACTION_GET_CONTENT.equals(action) || media != null;
        boolean multiple = kind.equals("open")
                && intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false);
        boolean write = !getContent
                || (intent.getFlags() & Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0;
        String[] mimeTypes = media != null ? new String[] {media} : mimeTypes(intent, kind);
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
