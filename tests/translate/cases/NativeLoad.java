// Native library loads: the translator turns System.loadLibrary/load and
// Runtime.loadLibrary/load into calls of droiduin.runtime.NativeLoader (the framework's,
// absent here), the Runtime ones with the receiver as first argument. Both halves end in
// a LinkageError (UnsatisfiedLinkError on the JVM, NoClassDefFoundError translated), so
// this checks the rewritten calls verify and keep their stack shape; tests/framework/ndk.sh
// checks what they do.
public class NativeLoad {
    static void report(String what, Runnable r) {
        try {
            r.run();
            System.out.println(what + ": loaded?");
        } catch (LinkageError e) {
            System.out.println(what + ": linkage error");
        }
    }

    public static void main(String[] args) {
        report("System.loadLibrary", () -> System.loadLibrary("droiduin_no_such_lib"));
        report("System.load", () -> System.load("/nonexistent/libdroiduin_no_such_lib.so"));
        Runtime rt = Runtime.getRuntime();
        report("Runtime.loadLibrary", () -> rt.loadLibrary("droiduin_no_such_lib"));
        report("Runtime.load", () -> rt.load("/nonexistent/libdroiduin_no_such_lib.so"));
        // A same-named method elsewhere is left alone.
        System.out.println(load("kept"));
    }

    static String load(String s) {
        return s + " as is";
    }
}
