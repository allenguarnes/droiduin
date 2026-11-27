// dalvik.system.ZipPathValidator: the translator creates droiduin.runtime's ZipInputStream and
// ZipFile where the app creates java.util.zip's, and they pass each entry name to the
// validator's callback as libcore's do. With SafeZipPathValidatorCallback (what apps
// targeting Android 14 get), names starting with "/" or with a ".." element throw
// ZipException; after clearCallback every name passes, as with plain JDK classes.
// The expected half runs on the JDK, so it prints Android's outcome where they differ.
//@runtime ZipInputStream ZipFile droiduin/Internal dalvik/system/ZipPathValidator com/android/internal/os/SafeZipPathValidatorCallback
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

public class ZipPathValidation {
    static final boolean TRANSLATED = translated();

    static boolean translated() {
        try {
            Class.forName("dalvik.system.ZipPathValidator");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    static byte[] zip(String... names) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            for (String name : names) {
                out.putNextEntry(new ZipEntry(name));
                out.write(name.length());
                out.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    /** Sets SafeZipPathValidatorCallback (safe) or clears the callback, on the translated half. */
    static void validate(boolean safe) throws Exception {
        if (!TRANSLATED) {
            return;
        }
        Class<?> validator = Class.forName("dalvik.system.ZipPathValidator");
        if (safe) {
            Object callback = Class.forName("com.android.internal.os.SafeZipPathValidatorCallback")
                    .getDeclaredConstructor().newInstance();
            validator.getMethod("setCallback",
                    Class.forName("dalvik.system.ZipPathValidator$Callback")).invoke(null, callback);
        } else {
            validator.getMethod("clearCallback").invoke(null);
        }
    }

    /** Android's outcome for {@code name}: whether the safe callback refuses it. */
    static boolean refused(boolean safe, String name) {
        return safe && (name.startsWith("/") || ("/" + name + "/").contains("/../"));
    }

    static void stream(boolean safe, byte[] zip) throws IOException {
        StringBuilder out = new StringBuilder("stream:");
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                if (!TRANSLATED && refused(safe, e.getName())) {
                    throw new ZipException("Invalid zip entry path: " + e.getName());
                }
                out.append(' ').append(e.getName()).append('=').append(in.read());
            }
        } catch (ZipException e) {
            out.append(" ZipException ").append(e.getMessage());
        }
        System.out.println(out);
    }

    static void file(boolean safe, byte[] zip, String... names) throws IOException {
        File f = File.createTempFile("zippath", ".zip");
        try {
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(zip);
            }
            String expected = null;
            for (String name : names) {
                if (!TRANSLATED && expected == null && refused(safe, name)) {
                    expected = "ZipException Invalid zip entry path: " + name;
                }
            }
            String result;
            try (ZipFile z = new ZipFile(f)) {
                result = "entries " + z.size();
            } catch (ZipException e) {
                result = "ZipException " + e.getMessage();
            }
            System.out.println("file: " + (expected != null ? expected : result));
        } finally {
            f.delete();
        }
    }

    public static void main(String[] args) throws Exception {
        String[] good = {"a.txt", "dir/b..txt", "c../d"};
        String[] parent = {"a.txt", "x/../../evil", "z"};
        String[] absolute = {"/etc/passwd"};
        for (boolean safe : new boolean[] {false, true}) {
            validate(safe);
            System.out.println("safe=" + safe);
            for (String[] names : new String[][] {good, parent, absolute}) {
                byte[] zip = zip(names);
                stream(safe, zip);
                file(safe, zip, names);
            }
        }
        validate(false);
    }
}
