// Process starts: the translator turns ProcessBuilder.start() and every Runtime.exec
// overload into calls of droiduin.runtime.ProcessLauncher (Runtime's with the receiver
// first), which runs a bionic executable from the app's native library directory through
// `droiduin exec-native`. Programs that are not ELF files there, here PATH lookups and a
// shell script inside the library directory (absolute and relative to the working
// directory), run unchanged, as do the errors; tests/framework/ndk.sh runs an executable.
// `su` fails to start as on Android without root (the host's would wait for a password):
// the expected half runs on the JDK, so it prints Android's outcome without starting it.
// `getprop` (which the host lacks) prints the property, DEFAULT when unset, in the app's VM,
// and plain `getprop` lists them all; without the framework every property is unset and the
// list empty (tests/framework/sandbox.sh checks it with the framework), and the JDK half
// prints Android's output. `pm` runs in the app's VM too: without the framework it sees no
// package (`pm path` exits 1, the list is empty), an unknown option of `pm list packages`
// prints its error, and any other command, which needs the shell's permissions, exits 255.
// A shell whose script is one such command of plain words runs it in the VM as well (the
// real shell would not find it); other scripts ($X above) run in the real shell.
//@runtime ProcessLauncher Logcat Getprop Pm FinishedProcess
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;

public class ProcessStarts {
    static final boolean TRANSLATED = translated();

    static boolean translated() {
        try {
            Class.forName("droiduin.runtime.ProcessLauncher");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    interface Start {
        Process run() throws Exception;
    }

    /** Starts {@code su}; on the JDK half, prints Android's failure without starting it. */
    static void su(String what, String program, File dir, Start start) throws Exception {
        String message;
        if (TRANSLATED) {
            try {
                message = "started " + out(start.run());
            } catch (java.io.IOException e) {
                message = "IOException " + e.getMessage();
            }
        } else {
            message = "IOException Cannot run program \"" + program + "\""
                    + (dir == null ? "" : " (in directory \"" + dir + "\")")
                    + ": error=2, No such file or directory";
        }
        if (dir != null) {
            message = message.replace(dir.getPath(), "<lib>");
        }
        System.out.println(what + ": " + message);
    }

    /**
     * Runs an Android tool the host lacks ({@code getprop}, {@code pm}); on the JDK half,
     * prints {@code android}: Android's output.
     */
    static void tool(String what, String android, Start start) throws Exception {
        System.out.println(what + ": " + (TRANSLATED ? out(start.run()) : android));
    }

    static String out(Process p) throws Exception {
        BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
        StringBuilder sb = new StringBuilder();
        for (String line; (line = r.readLine()) != null; ) {
            sb.append(line).append(';');
        }
        return sb + " exit " + p.waitFor();
    }

    public static void main(String[] args) throws Exception {
        File lib = File.createTempFile("droiduin-libdir", "");
        lib.delete();
        lib.mkdir();
        System.setProperty("droiduin.native_lib_dir", lib.getPath());
        File script = new File(lib, "libtool.so");
        try (FileOutputStream f = new FileOutputStream(script)) {
            f.write("#!/bin/sh\necho script \"$@\"\nexit 3\n".getBytes("UTF-8"));
        }
        script.setExecutable(true);
        try {
            Runtime rt = Runtime.getRuntime();
            System.out.println("pb " + out(new ProcessBuilder("echo", "from", "pb").start()));
            ProcessBuilder pb = new ProcessBuilder(script.getPath(), "abs");
            System.out.println("pb script " + out(pb.start()) + " " + pb.command().size());
            System.out.println("exec " + out(rt.exec("echo  exec   string")));
            System.out.println("exec env " + out(rt.exec("/usr/bin/printenv X", new String[] {"X=1"})));
            System.out.println("exec dir " + out(rt.exec("./libtool.so rel", null, lib)));
            System.out.println("array " + out(rt.exec(new String[] {"echo", "a b", "c"})));
            System.out.println("array env " + out(rt.exec(
                    new String[] {"/bin/sh", "-c", "echo $X"}, new String[] {"X=env"})));
            System.out.println("array dir " + out(rt.exec(
                    new String[] {"./libtool.so", "rel2"}, null, lib)));
            try {
                rt.exec("");
            } catch (IllegalArgumentException e) {
                System.out.println("empty: " + e.getMessage());
            }
            try {
                rt.exec((String[]) null);
            } catch (NullPointerException e) {
                System.out.println("null array: NPE");
            }
            try {
                new ProcessBuilder(new File(lib, "missing").getPath()).start();
            } catch (java.io.IOException e) {
                System.out.println("missing: IOException");
            }
            su("su string", "su", null, () -> rt.exec("su"));
            su("su array", "su", null, () -> rt.exec(new String[] {"su", "-c", "id"}));
            su("su dir", "su", lib, () -> rt.exec("su -c id", null, lib));
            su("su pb", "/usr/bin/su", null, () -> new ProcessBuilder("/usr/bin/su").start());
            su("su system", "/system/xbin/su", null,
                    () -> new ProcessBuilder("/system/xbin/su").start());
            tool("getprop unset", "; exit 0", () -> rt.exec("getprop ro.droiduin.unset"));
            tool("getprop default", "dflt; exit 0", () -> rt.exec(
                    new String[] {"/system/bin/getprop", "ro.droiduin.unset", "dflt"}));
            tool("getprop all", " exit 0", () -> new ProcessBuilder("getprop").start());
            tool("pm path", " exit 1", () -> rt.exec("pm path com.example.none"));
            tool("pm list", " exit 0", () -> rt.exec(
                    new String[] {"/system/bin/pm", "list", "packages", "-3", "-f"}));
            tool("pm option", "Error: Unknown option: -x; exit 255",
                    () -> rt.exec("pm list packages -x"));
            tool("sh getprop", "dflt; exit 0", () -> rt.exec(
                    new String[] {"sh", "-c", "getprop ro.droiduin.unset dflt"}));
            tool("sh pm", " exit 1", () -> new ProcessBuilder("/system/bin/sh", "-c",
                    "pm path 'com.example.none'").start());
            tool("pm install", " exit 255", () -> new ProcessBuilder("pm", "install", "a.apk")
                    .start());
        } finally {
            script.delete();
            lib.delete();
        }
    }
}
