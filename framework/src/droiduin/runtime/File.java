package droiduin.runtime;

import java.io.FileFilter;
import java.io.FilenameFilter;
import java.net.URI;
import java.nio.file.Path;

/**
 * {@code java.io.File} with Android libcore's empty path: the translator creates it where an
 * app creates a {@code java.io.File}, and where an app turns a {@code Path} into one.
 *
 * <p>Since JDK 24 the JDK runs every file system call on the empty path against the current
 * directory, so {@code new File("")} exists, is a directory and lists the working directory.
 * libcore hands the empty string to the system calls, which fail with {@code ENOENT}: the
 * file does not exist, has no attributes, lists as {@code null}, and every change to it
 * fails. An app that deletes "{@code new File(path)}" recursively when it exists would walk
 * the working directory ({@code /}) on the JDK.
 *
 * <p>The path-only methods ({@code getAbsolutePath}, {@code getCanonicalPath},
 * {@code toPath}, {@code toURI}, {@code equals}) and {@code createNewFile} (which throws
 * {@code IOException}) already match libcore, as do the streams and {@code java.nio.file},
 * where the empty path is the current directory on Android too.
 *
 * <p>{@code new File("", child)} is also libcore's: the child alone (the JDK resolves it
 * against {@code /}, so {@code new File("", "")} is the root).
 */
public class File extends java.io.File implements StandIns.StandIn {
    public File(String pathname) {
        super(pathname);
    }

    public File(String parent, String child) {
        super(parent == null || parent.isEmpty() ? null : parent, child);
    }

    public File(java.io.File parent, String child) {
        super(parent, child);
    }

    public File(URI uri) {
        super(uri);
    }

    /** Whether the path is empty (computed, so a deserialized file answers too). */
    private boolean empty() {
        return getPath().isEmpty();
    }

    /** {@code path.toFile()}, as one of these when its path is empty. */
    public static java.io.File toFile(Path path) {
        java.io.File file = path.toFile();
        return file.getPath().isEmpty() ? new File("") : file;
    }

    @Override
    public boolean canRead() {
        return !empty() && super.canRead();
    }

    @Override
    public boolean canWrite() {
        return !empty() && super.canWrite();
    }

    @Override
    public boolean canExecute() {
        return !empty() && super.canExecute();
    }

    @Override
    public boolean exists() {
        return !empty() && super.exists();
    }

    @Override
    public boolean isDirectory() {
        return !empty() && super.isDirectory();
    }

    @Override
    public boolean isFile() {
        return !empty() && super.isFile();
    }

    @Override
    public boolean isHidden() {
        return !empty() && super.isHidden();
    }

    @Override
    public long lastModified() {
        return empty() ? 0 : super.lastModified();
    }

    @Override
    public long length() {
        return empty() ? 0 : super.length();
    }

    @Override
    public boolean delete() {
        return !empty() && super.delete();
    }

    @Override
    public void deleteOnExit() {
        // The JDK's exit hook would delete the empty path's file as the current directory.
        if (!empty()) {
            super.deleteOnExit();
        }
    }

    @Override
    public String[] list() {
        return empty() ? null : super.list();
    }

    @Override
    public String[] list(FilenameFilter filter) {
        return empty() ? null : super.list(filter);
    }

    @Override
    public java.io.File[] listFiles() {
        return empty() ? null : super.listFiles();
    }

    @Override
    public java.io.File[] listFiles(FilenameFilter filter) {
        return empty() ? null : super.listFiles(filter);
    }

    @Override
    public java.io.File[] listFiles(FileFilter filter) {
        return empty() ? null : super.listFiles(filter);
    }

    @Override
    public boolean mkdir() {
        return !empty() && super.mkdir();
    }

    @Override
    public boolean mkdirs() {
        return !empty() && super.mkdirs();
    }

    @Override
    public boolean renameTo(java.io.File dest) {
        if (dest == null) {
            throw new NullPointerException();
        }
        return !empty() && !dest.getPath().isEmpty() && super.renameTo(dest);
    }

    @Override
    public boolean setLastModified(long time) {
        if (time < 0) {
            throw new IllegalArgumentException("Negative time");
        }
        return !empty() && super.setLastModified(time);
    }

    @Override
    public boolean setReadOnly() {
        return !empty() && super.setReadOnly();
    }

    @Override
    public boolean setWritable(boolean writable, boolean ownerOnly) {
        return !empty() && super.setWritable(writable, ownerOnly);
    }

    @Override
    public boolean setWritable(boolean writable) {
        return !empty() && super.setWritable(writable);
    }

    @Override
    public boolean setReadable(boolean readable, boolean ownerOnly) {
        return !empty() && super.setReadable(readable, ownerOnly);
    }

    @Override
    public boolean setReadable(boolean readable) {
        return !empty() && super.setReadable(readable);
    }

    @Override
    public boolean setExecutable(boolean executable, boolean ownerOnly) {
        return !empty() && super.setExecutable(executable, ownerOnly);
    }

    @Override
    public boolean setExecutable(boolean executable) {
        return !empty() && super.setExecutable(executable);
    }

    @Override
    public long getTotalSpace() {
        return empty() ? 0 : super.getTotalSpace();
    }

    @Override
    public long getFreeSpace() {
        return empty() ? 0 : super.getFreeSpace();
    }

    @Override
    public long getUsableSpace() {
        return empty() ? 0 : super.getUsableSpace();
    }
}
