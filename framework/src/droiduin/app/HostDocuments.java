package droiduin.app;

import android.content.Intent;
import android.content.UriPermission;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * The files and folders the app was given from the desktop's file chooser: the grants behind
 * {@link HostDocumentsProvider}'s URIs, and what {@code takePersistableUriPermission} keeps.
 *
 * <p>A grant is a host path (a folder, with everything below it, or one file), whether the app
 * may write it, and the path the app reaches it at: the same path outside the sandbox; in it,
 * where the sandbox bound it ({@code <runtime>/droiduin/<run id>/docs/<n>/<name>}). Grants
 * last for the process, as on Android; kept ones ({@code permissions.toml}, through the
 * natives and, in the sandbox, its host process) come back at the next launches, bound in
 * again, until the app releases them or the user removes them in the hub. Releasing takes
 * effect at the next launch.
 *
 * <p>Document ids keep AOSP ExternalStorageProvider's {@code <root>:<path>} form, with an
 * empty root and the host path without its leading slash ({@code :home/me/Manga}), so they
 * stay the same across launches and say nothing about where the sandbox bound them. Apps that
 * turn such ids into file paths the common way (UniFile, and the helper many apps copied from
 * it: the root names a volume found in the external cache dirs' paths, else nothing) then show
 * the host path itself ({@code /home/me/Manga}) rather than the URI. Ids with the earlier
 * root {@code host} ({@code host:home/me/Manga}, still in apps' saved URIs) name the same
 * documents. An id with an empty, {@code .} or {@code ..} segment is refused, but for a
 * trailing slash, which earlier picks could leave.
 */
public final class HostDocuments {
    static {
        droiduin.Native.bind(HostDocuments.class);
    }

    private static final String TAG = "HostDocuments";
    /** AOSP ExternalStorageProvider's authority. */
    public static final String AUTHORITY = "com.android.externalstorage.documents";
    /** The package its provider reports, AOSP's. */
    static final String PACKAGE = "com.android.externalstorage";
    /** The root of document ids. */
    static final String ROOT = "";
    /** The earlier root, still accepted. */
    private static final String LEGACY_ROOT = "host";

    /** One file or folder the app was given. */
    static final class Grant {
        /** Host path. */
        final String host;
        /** Where the app reaches it. */
        final String inside;
        final boolean tree;
        boolean write;
        /** Kept for later launches; its time, ms since the epoch. */
        boolean persisted;
        long time;

        Grant(String host, String inside, boolean tree, boolean write) {
            this.host = host;
            this.inside = inside;
            this.tree = tree;
            this.write = write;
        }

        /** Whether {@code path} is this grant's or below it (a tree's). */
        boolean covers(String path) {
            return path.equals(host) || (tree && path.startsWith(host.equals("/") ? "/" : host + "/"));
        }

        /** Where the app reaches host {@code path}, which this grant covers. */
        java.io.File file(String path) {
            return new java.io.File(inside + path.substring(host.length()));
        }

        Uri uri() {
            String id = documentId(host);
            return tree ? DocumentsContract.buildTreeDocumentUri(AUTHORITY, id)
                    : DocumentsContract.buildDocumentUri(AUTHORITY, id);
        }
    }

    private static final ArrayList<Grant> sGrants = new ArrayList<>();
    private static boolean sLoaded;

    private HostDocuments() {}

    /** The kept grants from the store, once. */
    private static void load() {
        if (sLoaded) {
            return;
        }
        sLoaded = true;
        String[] kept;
        try {
            kept = nativeKept();
        } catch (UnsatisfiedLinkError e) {
            return; // plain JVM
        }
        for (int i = 0; kept != null && i + 3 < kept.length; i += 4) {
            if (kept[i + 1].isEmpty()) {
                Log.w(TAG, kept[i] + " is kept but missing; not available");
                continue;
            }
            Grant g = new Grant(kept[i], kept[i + 1], kept[i + 2].startsWith("tree"),
                    kept[i + 2].endsWith("write"));
            g.persisted = true;
            try {
                g.time = Long.parseLong(kept[i + 3]);
            } catch (NumberFormatException e) {
                g.time = 0;
            }
            sGrants.add(g);
        }
    }

    /** Adds what the user just picked; its content URI. */
    static synchronized Uri add(String host, String inside, boolean tree, boolean write) {
        load();
        Grant g = new Grant(host, inside, tree, write);
        // A new pick of a kept path: the new binding wins, the kept state stays.
        for (int i = sGrants.size() - 1; i >= 0; i--) {
            Grant old = sGrants.get(i);
            if (old.host.equals(host) && old.tree == tree) {
                g.persisted = old.persisted;
                g.time = old.time;
                g.write |= old.write && old.inside.equals(inside);
                sGrants.remove(i);
            }
        }
        sGrants.add(g);
        return g.uri();
    }

    /** The grant covering host {@code path} (the latest one), or null. */
    static synchronized Grant grantFor(String path) {
        load();
        for (int i = sGrants.size() - 1; i >= 0; i--) {
            if (sGrants.get(i).covers(path)) {
                return sGrants.get(i);
            }
        }
        return null;
    }

    /** The document id of host {@code path}. */
    static String documentId(String path) {
        return ROOT + ":" + path.substring(1);
    }

    /** The host path a document id names; FileNotFoundException for a malformed one. */
    static String hostPath(String documentId) throws java.io.FileNotFoundException {
        int colon = documentId == null ? -1 : documentId.indexOf(':');
        String root = colon < 0 ? null : documentId.substring(0, colon);
        if (!ROOT.equals(root) && !LEGACY_ROOT.equals(root)) {
            throw new java.io.FileNotFoundException("No such document " + documentId);
        }
        String rest = documentId.substring(colon + 1);
        while (rest.endsWith("/")) {
            rest = rest.substring(0, rest.length() - 1);
        }
        if (!rest.isEmpty()) {
            for (String segment : rest.split("/", -1)) {
                if (segment.isEmpty() || segment.equals(".") || segment.equals("..")
                        || segment.indexOf('\0') >= 0) {
                    throw new java.io.FileNotFoundException("Invalid document " + documentId);
                }
            }
        }
        return "/" + rest;
    }

    /** The host path a content URI of this provider names, or null. */
    static String hostPath(Uri uri) {
        if (uri == null || !AUTHORITY.equals(uri.getAuthority())) {
            return null;
        }
        try {
            List<String> segments = uri.getPathSegments();
            String id = segments.size() == 2 && segments.get(0).equals("tree")
                    ? DocumentsContract.getTreeDocumentId(uri)
                    : DocumentsContract.getDocumentId(uri);
            return hostPath(id);
        } catch (IllegalArgumentException | java.io.FileNotFoundException e) {
            return null;
        }
    }

    /**
     * {@code Context.checkUriPermission}: for this provider's URIs, whether the app holds a
     * grant covering it (writable for a write check); anything else is the app's own.
     */
    public static boolean allowed(Uri uri, int modeFlags) {
        if (uri == null || !AUTHORITY.equals(uri.getAuthority())) {
            return true;
        }
        String path = hostPath(uri);
        Grant g = path != null ? grantFor(path) : null;
        return g != null && ((modeFlags & Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == 0 || g.write);
    }

    /** {@code ContentResolver.takePersistableUriPermission} for this provider's URIs. */
    public static void persist(Uri uri, int modeFlags) {
        String path = hostPath(uri);
        if (path == null) {
            if (uri != null && AUTHORITY.equals(uri.getAuthority())) {
                throw noGrant(uri);
            }
            return; // another provider's: nothing is checked in one process
        }
        boolean write = (modeFlags & Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0;
        Grant g;
        synchronized (HostDocuments.class) {
            load();
            g = null;
            for (Grant c : sGrants) {
                if (c.host.equals(path) && (c.write || !write)) {
                    g = c;
                }
            }
        }
        if (g == null) {
            throw noGrant(uri);
        }
        boolean saved;
        try {
            saved = nativePersist(path, g.tree, write);
        } catch (UnsatisfiedLinkError e) {
            saved = true; // plain JVM: kept for the process
        }
        if (!saved) {
            throw noGrant(uri);
        }
        synchronized (HostDocuments.class) {
            g.persisted = true;
            g.time = System.currentTimeMillis();
        }
    }

    private static SecurityException noGrant(Uri uri) {
        return new SecurityException("No persistable permission grants found for "
                + "this app and Uri " + uri);
    }

    /** {@code ContentResolver.releasePersistableUriPermission}: from the next launch on. */
    public static void release(Uri uri) {
        String path = hostPath(uri);
        if (path == null) {
            return;
        }
        try {
            nativeRelease(path);
        } catch (UnsatisfiedLinkError e) {
            // plain JVM
        }
        synchronized (HostDocuments.class) {
            for (Grant g : sGrants) {
                if (g.host.equals(path)) {
                    g.persisted = false;
                }
            }
        }
    }

    /** {@code ContentResolver.getPersistedUriPermissions}. */
    public static synchronized List<UriPermission> persisted() {
        load();
        ArrayList<UriPermission> out = new ArrayList<>();
        ArrayList<String> seen = new ArrayList<>();
        for (int i = sGrants.size() - 1; i >= 0; i--) {
            Grant g = sGrants.get(i);
            if (g.persisted && !seen.contains(g.host)) {
                seen.add(g.host);
                int mode = Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | (g.write ? Intent.FLAG_GRANT_WRITE_URI_PERMISSION : 0);
                out.add(new UriPermission(g.uri(), mode, g.time));
            }
        }
        return out;
    }

    /**
     * Shows the desktop's file chooser and waits (never on the main thread), opening in
     * {@code initial} (a host path; null for the natives' choice) when the app holds a grant
     * for it. Each pick's host path and the path the app reaches it at; empty when cancelled;
     * null when no chooser could be shown.
     */
    static String[] pick(String kind, boolean multiple, boolean write, String title, String name,
            String initial, String[] mimeTypes) {
        if (initial != null && grantFor(initial) == null) {
            initial = null;
        }
        try {
            return nativePick(kind, multiple, write, title, name, initial != null ? initial : "",
                    mimeTypes);
        } catch (UnsatisfiedLinkError e) {
            return null;
        }
    }

    private static native String[] nativePick(String kind, boolean multiple, boolean write,
            String title, String name, String initial, String[] mimeTypes);
    private static native String[] nativeKept();
    private static native boolean nativePersist(String path, boolean tree, boolean write);
    private static native boolean nativeRelease(String path);
}
