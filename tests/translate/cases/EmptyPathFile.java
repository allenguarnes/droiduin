// java.io.File with an empty path as Android's: the translator creates droiduin.runtime.File
// (a subclass) where the app creates a File or turns a Path into one. On Android the empty path
// does not exist (its system calls fail with ENOENT); since JDK 24 the JDK runs them against
// the current directory, so new File("") exists, is a directory and lists it. new File("", c)
// is c alone on Android (the JDK resolves it against /, so new File("", "") is the root).
// The expected half runs on the JDK, so it prints Android's outcome where they differ; the
// translated half has the stand-in on its class path. Calls that change files run only once
// the empty path is known not to exist, so a translation without the stand-in never touches
// the working directory.
//@runtime File
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.concurrent.Callable;

public class EmptyPathFile {
    static final boolean TRANSLATED = translated();

    static boolean translated() {
        try {
            Class.forName("droiduin.runtime.File");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    /** Prints what {@code c} gives; on the JDK half, Android's outcome {@code android}. */
    static void show(String what, Callable<Object> c, String android) {
        String out;
        if (!TRANSLATED) {
            out = android;
        } else {
            try {
                Object r = c.call();
                out = r instanceof Object[] ? ((Object[]) r).length + " entries" : String.valueOf(r);
            } catch (Exception e) {
                out = e.getClass().getSimpleName();
            }
        }
        System.out.println(what + ": " + out);
    }

    /** Prints what {@code c} gives, the same on both. */
    static void same(String what, Callable<Object> c) {
        String out;
        try {
            out = String.valueOf(c.call());
        } catch (Exception e) {
            out = e.getClass().getSimpleName();
        }
        System.out.println(what + ": " + out);
    }

    /** The files a recursive delete of {@code f} would visit first (it deletes nothing). */
    static int walk(File f) {
        File[] children = f.isDirectory() ? f.listFiles() : null;
        return children == null ? 0 : children.length;
    }

    public static void main(String[] args) throws Exception {
        final File e = new File("");
        same("getPath", () -> "'" + e.getPath() + "'");
        same("getName", () -> "'" + e.getName() + "'");
        same("getParent", e::getParent);
        same("getParentFile", e::getParentFile);
        same("isAbsolute", e::isAbsolute);
        same("toPath", () -> "'" + e.toPath() + "'");
        same("equals", () -> e.equals(new File("")) + " " + new File("").equals(e));
        same("absolute is cwd", () -> e.getAbsolutePath().equals(System.getProperty("user.dir")));
        same("canonical is cwd", () -> e.getCanonicalFile().equals(
                new File(System.getProperty("user.dir")).getCanonicalFile()));
        show("exists", e::exists, "false");
        show("isDirectory", e::isDirectory, "false");
        show("isFile", e::isFile, "false");
        show("isHidden", e::isHidden, "false");
        show("canRead", e::canRead, "false");
        show("canWrite", e::canWrite, "false");
        show("canExecute", e::canExecute, "false");
        show("length", e::length, "0");
        show("lastModified", e::lastModified, "0");
        show("getTotalSpace", e::getTotalSpace, "0");
        show("getFreeSpace", e::getFreeSpace, "0");
        show("getUsableSpace", e::getUsableSpace, "0");
        show("list", e::list, "null");
        show("list(filter)", () -> e.list((d, n) -> true), "null");
        show("listFiles", e::listFiles, "null");
        show("listFiles(FilenameFilter)", () -> e.listFiles((d, n) -> true), "null");
        show("listFiles(FileFilter)", () -> e.listFiles(f -> true), "null");
        show("recursive delete visits", () -> walk(e), "0");
        show("new File(\"\", \"x\")", () -> new File("", "x").getPath(), "x");
        show("new File(\"\", \"\")", () -> "'" + new File("", "").getPath() + "'", "''");
        show("new File(\"\", \"\").exists", () -> new File("", "").exists(), "false");
        same("new File(null, \"\")", () -> "'" + new File((String) null, "").getPath() + "'");
        same("new File(\"/a\", \"\")", () -> new File("/a", "").getPath());
        same("new File(empty, \"x\")", () -> new File(e, "x").getPath());
        same("new File(empty, \"\")", () -> new File(e, "").getPath());
        same("new File((File) null, \"\")", () -> "'" + new File((File) null, "").getPath() + "'");
        show("Paths.get(\"\").toFile().exists", () -> Paths.get("").toFile().exists(), "false");
        same("Files.isDirectory(Paths.get(\"\"))", () -> Files.isDirectory(Paths.get("")));
        same("createNewFile", e::createNewFile);
        same("FileInputStream", () -> new FileInputStream(""));
        same("FileInputStream(File)", () -> new FileInputStream(e));
        same("FileOutputStream", () -> new FileOutputStream(""));
        same("FileOutputStream(File, append)", () -> new FileOutputStream(e, true));
        same("RandomAccessFile", () -> new RandomAccessFile(e, "rw"));
        same("FileReader", () -> new FileReader(""));
        same("FileWriter", () -> new FileWriter(e));
        same("setLastModified(-1)", () -> e.setLastModified(-1));

        if (TRANSLATED && e.exists()) {
            System.out.println("changes skipped: the empty path exists");
            return;
        }
        show("delete", e::delete, "false");
        show("mkdir", e::mkdir, "false");
        show("mkdirs", e::mkdirs, "false");
        show("setLastModified", () -> e.setLastModified(1000), "false");
        show("setReadOnly", e::setReadOnly, "false");
        show("setWritable", () -> e.setWritable(true), "false");
        show("setWritable(owner)", () -> e.setWritable(true, true), "false");
        show("setReadable", () -> e.setReadable(true), "false");
        show("setExecutable", () -> e.setExecutable(true, false), "false");
        show("renameTo", () -> e.renameTo(new File("empty-path-renamed")), "false");
        if (TRANSLATED) {
            e.deleteOnExit();
        }
        System.out.println("done");
    }
}
