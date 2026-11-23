package droiduin.app;

import android.database.Cursor;
import android.database.MatrixCursor;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract.Document;
import android.provider.DocumentsContract.Path;
import android.provider.DocumentsContract.Root;
import android.provider.DocumentsProvider;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Built-in documents provider for the files and folders picked from the desktop
 * ({@link HostDocuments}), in the role of AOSP's ExternalStorageProvider (same authority,
 * {@code com.android.externalstorage.documents}), with behavior after AOSP's
 * FileSystemProvider: the standard columns, flags from the grant and the file's own
 * permissions, MIME types from the extension, unique names on create ({@code name (1).ext})
 * with the extension the MIME type asks for, and recursive copy, move and delete.
 *
 * <p>Every id resolves through a grant that covers it, and a path whose real location (after
 * symbolic links) leaves the granted file or folder is refused, as is writing through a
 * read-only grant or deleting, renaming or moving a granted file or folder itself (it is what
 * the app was given; the sandbox binds it in).
 */
final class HostDocumentsProvider extends DocumentsProvider {
    private static final String[] DEFAULT_DOCUMENT_PROJECTION = {
        Document.COLUMN_DOCUMENT_ID, Document.COLUMN_MIME_TYPE, Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS, Document.COLUMN_SIZE,
    };
    private static final String[] DEFAULT_ROOT_PROJECTION = {
        Root.COLUMN_ROOT_ID, Root.COLUMN_FLAGS, Root.COLUMN_ICON, Root.COLUMN_TITLE,
        Root.COLUMN_DOCUMENT_ID, Root.COLUMN_AVAILABLE_BYTES,
    };
    private static final String MIME_TYPE_DEFAULT = "application/octet-stream";

    @Override
    public boolean onCreate() {
        return true;
    }

    /** A document: its host path, its grant and where the app reaches it. */
    private record Doc(String path, HostDocuments.Grant grant, File file) {
        String id() {
            return HostDocuments.documentId(path);
        }

        boolean isGrantRoot() {
            return path.equals(grant.host);
        }
    }

    /** The document {@code id} names, checked against its grant. */
    private static Doc doc(String id) throws FileNotFoundException {
        String path = HostDocuments.hostPath(id);
        HostDocuments.Grant g = HostDocuments.grantFor(path);
        if (g == null) {
            throw new SecurityException("No grant for document " + id);
        }
        File file = g.file(path);
        checkInside(g, file);
        return new Doc(path, g, file);
    }

    /**
     * Refuses {@code file} when its real location leaves its grant's file or folder, or it is
     * a link to nothing (whose target can't be checked).
     */
    private static void checkInside(HostDocuments.Grant g, File file)
            throws FileNotFoundException {
        java.nio.file.Path root;
        try {
            root = new File(g.inside).toPath().toRealPath();
        } catch (IOException e) {
            throw new FileNotFoundException("The granted " + (g.tree ? "folder" : "file")
                    + " is gone: " + e.getMessage());
        }
        // A missing file: its nearest existing folder must be inside.
        java.nio.file.Path existing = file.toPath();
        while (!Files.exists(existing, LinkOption.NOFOLLOW_LINKS) && existing.getParent() != null
                && !existing.toString().equals(g.inside)) {
            existing = existing.getParent();
        }
        java.nio.file.Path real;
        try {
            real = existing.toRealPath();
        } catch (IOException e) {
            throw new SecurityException(file.getName() + " leads nowhere");
        }
        if (!real.equals(root) && !(g.tree && real.startsWith(root))) {
            throw new SecurityException(file.getName() + " leads outside the granted "
                    + (g.tree ? "folder" : "file"));
        }
    }

    private static void requireWrite(Doc d) {
        if (!d.grant.write) {
            throw new SecurityException("The app may only read " + d.id());
        }
    }

    private static Doc child(Doc parent, String name) throws FileNotFoundException {
        String path = parent.path.equals("/") ? "/" + name : parent.path + "/" + name;
        return doc(HostDocuments.documentId(path));
    }

    // ---- queries ----

    @Override
    public Cursor queryRoots(String[] projection) {
        return new MatrixCursor(projection != null ? projection : DEFAULT_ROOT_PROJECTION);
    }

    @Override
    public Cursor queryDocument(String documentId, String[] projection)
            throws FileNotFoundException {
        Doc d = doc(documentId);
        if (!d.file.exists()) {
            throw new FileNotFoundException("Missing file for " + documentId);
        }
        MatrixCursor c = new MatrixCursor(projection != null ? projection
                : DEFAULT_DOCUMENT_PROJECTION);
        addRow(c, d);
        return c;
    }

    @Override
    public Cursor queryChildDocuments(String parentDocumentId, String[] projection,
            String sortOrder) throws FileNotFoundException {
        Doc parent = doc(parentDocumentId);
        if (!parent.file.isDirectory()) {
            throw new FileNotFoundException(parentDocumentId + " is not a directory");
        }
        MatrixCursor c = new MatrixCursor(projection != null ? projection
                : DEFAULT_DOCUMENT_PROJECTION);
        String[] names = parent.file.list();
        if (names != null) {
            Arrays.sort(names);
            for (String name : names) {
                try {
                    addRow(c, child(parent, name));
                } catch (SecurityException | FileNotFoundException e) {
                    // A link out of the grant: not shown.
                }
            }
        }
        return c;
    }

    @Override
    public Cursor querySearchDocuments(String rootId, String query, String[] projection) {
        return new MatrixCursor(projection != null ? projection : DEFAULT_DOCUMENT_PROJECTION);
    }

    @Override
    public String getDocumentType(String documentId) throws FileNotFoundException {
        return mimeType(doc(documentId).file);
    }

    private static void addRow(MatrixCursor c, Doc d) {
        File f = d.file;
        boolean dir = f.isDirectory();
        boolean writable = d.grant.write && f.canWrite();
        int flags = Document.FLAG_SUPPORTS_COPY;
        if (writable) {
            flags |= dir ? Document.FLAG_DIR_SUPPORTS_CREATE : Document.FLAG_SUPPORTS_WRITE;
            if (!d.isGrantRoot() && f.getParentFile() != null && f.getParentFile().canWrite()) {
                flags |= Document.FLAG_SUPPORTS_DELETE | Document.FLAG_SUPPORTS_RENAME
                        | Document.FLAG_SUPPORTS_MOVE | Document.FLAG_SUPPORTS_REMOVE;
            }
        }
        MatrixCursor.RowBuilder row = c.newRow();
        row.add(Document.COLUMN_DOCUMENT_ID, d.id());
        row.add(Document.COLUMN_DISPLAY_NAME, displayName(d));
        row.add(Document.COLUMN_SIZE, dir ? null : f.length());
        row.add(Document.COLUMN_MIME_TYPE, mimeType(f));
        row.add(Document.COLUMN_FLAGS, flags);
        long modified = f.lastModified();
        row.add(Document.COLUMN_LAST_MODIFIED, modified > 0 ? modified : null);
    }

    /** The host name: a grant's file or folder keeps its own, not its mount point's. */
    private static String displayName(Doc d) {
        int slash = d.path.lastIndexOf('/');
        return d.path.length() > 1 ? d.path.substring(slash + 1) : "/";
    }

    private static String mimeType(File f) {
        if (f.isDirectory()) {
            return Document.MIME_TYPE_DIR;
        }
        String name = f.getName();
        int dot = name.lastIndexOf('.');
        if (dot >= 0) {
            String mime = MimeTypeMap.getSingleton()
                    .getMimeTypeFromExtension(name.substring(dot + 1).toLowerCase(
                            java.util.Locale.ROOT));
            if (mime != null) {
                return mime;
            }
        }
        return MIME_TYPE_DEFAULT;
    }

    // ---- files ----

    @Override
    public ParcelFileDescriptor openDocument(String documentId, String mode,
            CancellationSignal signal) throws FileNotFoundException {
        Doc d = doc(documentId);
        int flags = ParcelFileDescriptor.parseMode(mode);
        if ((flags & ParcelFileDescriptor.MODE_READ_ONLY) != flags) {
            requireWrite(d);
        }
        if (d.file.isDirectory()) {
            throw new FileNotFoundException(documentId + " is a directory");
        }
        return ParcelFileDescriptor.open(d.file, flags);
    }

    @Override
    public boolean isChildDocument(String parentDocumentId, String documentId) {
        try {
            // As AOSP's FileSystemProvider: a document counts as its own child (an id of the
            // earlier form and its current one name the same document).
            String parent = HostDocuments.hostPath(parentDocumentId);
            String child = HostDocuments.hostPath(documentId);
            return child.equals(parent)
                    || child.startsWith(parent.equals("/") ? "/" : parent + "/");
        } catch (FileNotFoundException e) {
            return false;
        }
    }

    @Override
    public Path findDocumentPath(String parentDocumentId, String childDocumentId)
            throws FileNotFoundException {
        Doc child = doc(childDocumentId);
        String top = parentDocumentId != null ? HostDocuments.hostPath(parentDocumentId)
                : child.grant.host;
        if (!child.path.equals(top) && !isChildDocument(HostDocuments.documentId(top),
                childDocumentId)) {
            throw new FileNotFoundException(childDocumentId + " is not under " + top);
        }
        ArrayList<String> ids = new ArrayList<>();
        for (String p = child.path; ; p = p.substring(0, Math.max(1, p.lastIndexOf('/')))) {
            ids.add(HostDocuments.documentId(p));
            if (p.equals(top)) {
                break;
            }
        }
        Collections.reverse(ids);
        return new Path(parentDocumentId != null ? null : HostDocuments.ROOT, ids);
    }

    @Override
    public String createDocument(String parentDocumentId, String mimeType, String displayName)
            throws FileNotFoundException {
        Doc parent = doc(parentDocumentId);
        requireWrite(parent);
        if (!parent.file.isDirectory()) {
            throw new IllegalArgumentException("Parent document isn't a directory");
        }
        String[] nameExt = splitName(Objects.requireNonNullElse(mimeType, MIME_TYPE_DEFAULT),
                validName(displayName));
        File made = null;
        String name = null;
        for (int n = 0; n <= 32 && made == null; n++) {
            name = (n == 0 ? nameExt[0] : nameExt[0] + " (" + n + ")")
                    + (nameExt[1].isEmpty() ? "" : "." + nameExt[1]);
            File f = new File(parent.file, name);
            try {
                boolean created = Document.MIME_TYPE_DIR.equals(mimeType) ? f.mkdir()
                        : f.createNewFile();
                if (created) {
                    made = f;
                }
            } catch (IOException e) {
                throw new IllegalStateException("Failed to create " + name + ": " + e);
            }
        }
        if (made == null) {
            throw new FileNotFoundException("Failed to create unique file");
        }
        return child(parent, name).id();
    }

    @Override
    public String renameDocument(String documentId, String displayName)
            throws FileNotFoundException {
        Doc d = doc(documentId);
        requireWrite(d);
        requireNotGrantRoot(d);
        String name = validName(displayName);
        if (name.equals(d.file.getName())) {
            return null;
        }
        File parent = d.file.getParentFile();
        File after = new File(parent, name);
        if (after.exists()) {
            throw new IllegalStateException("Already exists " + name);
        }
        if (!d.file.renameTo(after)) {
            throw new IllegalStateException("Failed to rename to " + after.getName());
        }
        return HostDocuments.documentId(d.path.substring(0, d.path.lastIndexOf('/') + 1) + name);
    }

    @Override
    public void deleteDocument(String documentId) throws FileNotFoundException {
        Doc d = doc(documentId);
        requireWrite(d);
        requireNotGrantRoot(d);
        try {
            deleteRecursively(d.file.toPath());
        } catch (IOException e) {
            throw new IllegalStateException("Failed to delete " + d.file.getName() + ": " + e);
        }
    }

    @Override
    public void removeDocument(String documentId, String parentDocumentId)
            throws FileNotFoundException {
        if (!isChildDocument(parentDocumentId, documentId)) {
            throw new FileNotFoundException(documentId + " is not in " + parentDocumentId);
        }
        deleteDocument(documentId);
    }

    @Override
    public String copyDocument(String sourceDocumentId, String targetParentDocumentId)
            throws FileNotFoundException {
        Doc source = doc(sourceDocumentId);
        Doc target = doc(targetParentDocumentId);
        requireWrite(target);
        String name = uniqueName(target.file, source.file.getName());
        try {
            copyRecursively(source.file.toPath(), new File(target.file, name).toPath());
        } catch (IOException e) {
            throw new IllegalStateException("Failed to copy " + source.file.getName() + ": " + e);
        }
        return child(target, name).id();
    }

    @Override
    public String moveDocument(String sourceDocumentId, String sourceParentDocumentId,
            String targetParentDocumentId) throws FileNotFoundException {
        Doc source = doc(sourceDocumentId);
        Doc target = doc(targetParentDocumentId);
        requireWrite(source);
        requireNotGrantRoot(source);
        requireWrite(target);
        String name = source.file.getName();
        java.nio.file.Path to = new File(target.file, name).toPath();
        if (Files.exists(to, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalStateException("Already exists " + name);
        }
        try {
            try {
                Files.move(source.file.toPath(), to, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                // Another mount (two grants in the sandbox): copy, then delete.
                copyRecursively(source.file.toPath(), to);
                deleteRecursively(source.file.toPath());
            }
        } catch (IOException e) {
            throw new IllegalStateException("Failed to move " + name + ": " + e);
        }
        return child(target, name).id();
    }

    private static void requireNotGrantRoot(Doc d) {
        if (d.isGrantRoot()) {
            throw new SecurityException("The picked " + (d.grant.tree ? "folder" : "file")
                    + " itself can't be removed or renamed");
        }
    }

    /** A file name: no slashes or NULs, never {@code .} or {@code ..}. */
    private static String validName(String name) {
        String n = name == null ? "" : name.replace('/', '_').replace('\0', '_');
        if (n.isEmpty() || n.equals(".") || n.equals("..")) {
            n = "_" + n;
        }
        return n;
    }

    /**
     * The base name and extension to create {@code displayName} as (AOSP FileUtils
     * {@code splitFileName}): an extension the MIME type doesn't map back to is replaced by
     * the MIME type's own.
     */
    private static String[] splitName(String mimeType, String displayName) {
        if (Document.MIME_TYPE_DIR.equals(mimeType)) {
            return new String[] {displayName, ""};
        }
        String name = displayName;
        String ext = null;
        String mimeFromExt = null;
        int dot = displayName.lastIndexOf('.');
        if (dot >= 0) {
            name = displayName.substring(0, dot);
            ext = displayName.substring(dot + 1);
            mimeFromExt = MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                    ext.toLowerCase(java.util.Locale.ROOT));
        }
        if (mimeFromExt == null) {
            mimeFromExt = MIME_TYPE_DEFAULT;
        }
        String extFromMime = MIME_TYPE_DEFAULT.equals(mimeType) ? null
                : MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType);
        if (!Objects.equals(mimeType, mimeFromExt) && !Objects.equals(ext, extFromMime)) {
            name = displayName;
            ext = extFromMime;
        }
        return new String[] {name, ext == null ? "" : ext};
    }

    /** {@code name}, or {@code name (n)} with its extension, free in {@code dir}. */
    private static String uniqueName(File dir, String name) throws FileNotFoundException {
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int n = 0; n <= 32; n++) {
            String candidate = n == 0 ? name : base + " (" + n + ")" + ext;
            if (!new File(dir, candidate).exists()) {
                return candidate;
            }
        }
        throw new FileNotFoundException("Failed to create unique file");
    }

    /** Deletes {@code path}, and a directory's contents, without following links. */
    private static void deleteRecursively(java.nio.file.Path path) throws IOException {
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            try (java.util.stream.Stream<java.nio.file.Path> children = Files.list(path)) {
                for (java.nio.file.Path child : (Iterable<java.nio.file.Path>) children::iterator) {
                    deleteRecursively(child);
                }
            }
        }
        Files.delete(path);
    }

    /** Copies {@code from} to the new {@code to}, a directory with its contents. */
    private static void copyRecursively(java.nio.file.Path from, java.nio.file.Path to)
            throws IOException {
        Files.copy(from, to, LinkOption.NOFOLLOW_LINKS);
        if (Files.isDirectory(from, LinkOption.NOFOLLOW_LINKS)) {
            try (java.util.stream.Stream<java.nio.file.Path> children = Files.list(from)) {
                List<java.nio.file.Path> all = children.toList();
                for (java.nio.file.Path child : all) {
                    copyRecursively(child, to.resolve(child.getFileName()));
                }
            }
        }
    }
}
