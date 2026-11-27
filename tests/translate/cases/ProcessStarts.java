// Process starts: the translator turns ProcessBuilder.start() and every Runtime.exec
// overload into calls of droiduin.runtime.ProcessLauncher (Runtime's with the receiver
// first), which runs a bionic executable from the app's native library directory through
// `droiduin exec-native`. Programs that are not ELF files there, here PATH lookups and a
// shell script inside the library directory (absolute and relative to the working
// directory), run unchanged, as do the errors; tests/framework/ndk.sh runs an executable.
//@runtime ProcessLauncher Logcat
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;

public class ProcessStarts {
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
        } finally {
            script.delete();
            lib.delete();
        }
    }
}
