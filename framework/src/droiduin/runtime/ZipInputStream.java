package droiduin.runtime;

import dalvik.system.ZipPathValidator;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.zip.ZipEntry;

/**
 * {@code java.util.zip.ZipInputStream} that checks each entry's name with
 * {@link ZipPathValidator}'s callback, as Android libcore's {@code getNextEntry} does; the
 * translator creates it where an app creates a {@code java.util.zip.ZipInputStream}. With the
 * callback apps targeting Android 14 or later get, a name that starts with "/" or has a ".."
 * element throws {@code ZipException}.
 */
public class ZipInputStream extends java.util.zip.ZipInputStream
        implements StandIns.StandIn {
    public ZipInputStream(InputStream in) {
        super(in);
    }

    public ZipInputStream(InputStream in, Charset charset) {
        super(in, charset);
    }

    @Override
    public ZipEntry getNextEntry() throws IOException {
        ZipEntry entry = super.getNextEntry();
        if (entry != null) {
            ZipPathValidator.getInstance().onZipEntryAccess(entry.getName());
        }
        return entry;
    }

    /** {@code Object}'s, under the name an app knows the class by. */
    @Override
    public String toString() {
        return "java.util.zip.ZipInputStream@" + Integer.toHexString(hashCode());
    }
}
