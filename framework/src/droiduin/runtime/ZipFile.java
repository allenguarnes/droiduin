package droiduin.runtime;

import dalvik.system.ZipPathValidator;

import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.util.Enumeration;
import java.util.zip.ZipEntry;

/**
 * {@code java.util.zip.ZipFile} that checks every entry's name with {@link ZipPathValidator}'s
 * callback when it opens, as Android libcore's constructors do while reading the central
 * directory (only when a callback is set); the translator creates it where an app creates a
 * {@code java.util.zip.ZipFile}. With the callback apps targeting Android 14 or later get, a
 * name that starts with "/" or has a ".." element makes the constructor throw
 * {@code ZipException}.
 */
public class ZipFile extends java.util.zip.ZipFile implements StandIns.StandIn {
    public ZipFile(String name) throws IOException {
        super(name);
        validate();
    }

    public ZipFile(File file, int mode) throws IOException {
        super(file, mode);
        validate();
    }

    public ZipFile(File file) throws IOException {
        super(file);
        validate();
    }

    public ZipFile(File file, int mode, Charset charset) throws IOException {
        super(file, mode, charset);
        validate();
    }

    public ZipFile(String name, Charset charset) throws IOException {
        super(name, charset);
        validate();
    }

    public ZipFile(File file, Charset charset) throws IOException {
        super(file, charset);
        validate();
    }

    private void validate() throws IOException {
        if (ZipPathValidator.isClear()) {
            return;
        }
        ZipPathValidator.Callback callback = ZipPathValidator.getInstance();
        try {
            for (Enumeration<? extends ZipEntry> e = entries(); e.hasMoreElements(); ) {
                callback.onZipEntryAccess(e.nextElement().getName());
            }
        } catch (IOException | RuntimeException e) {
            close();
            throw e;
        }
    }
}
