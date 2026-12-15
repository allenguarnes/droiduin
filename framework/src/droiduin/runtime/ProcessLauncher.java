package droiduin.runtime;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.StringTokenizer;

/**
 * Starts processes for apps. The translator (dex2class) turns the apps'
 * {@code ProcessBuilder.start()} and every {@code Runtime.exec} overload into calls of the
 * methods here, the {@code Runtime} ones with the receiver first.
 *
 * <p>Apps ship helper programs as bionic executables in their native library directory
 * ({@code ApplicationInfo.nativeLibraryDir}) and start them by path. The host kernel would
 * run them with bionic's linker, which does not exist here, so such a command becomes
 * {@code [<droiduin>, exec-native, <exe>, args...]}: the runtime's own ELF loader runs it in
 * a fresh process. Every other command runs unchanged.
 *
 * <p>Android's {@code logcat} has no host counterpart: it runs as {@link Logcat}, a process in
 * the app's VM that prints the app process's own log, as Android shows an app only its own
 * lines (crash reporters attach {@code logcat -d} to their reports). Nor has {@code pm}: its
 * read-only commands run as {@link Pm}, which answers from the app's own
 * {@code PackageManager}. {@code getprop} runs as {@link Getprop}, which prints the property
 * from the app's own view of them; the sandbox's {@code /system/bin/getprop}, for shells and
 * native code, lacks the ones only the running VM knows (time zone, locale). A shell started
 * to run one of them ({@code sh -c "getprop NAME"}, as apps and SDKs do) runs it the same way
 * when its script is one command of plain words: the shell would not find {@code logcat} or
 * {@code pm} in {@code PATH}, nor {@code getprop} outside the sandbox. Any other script
 * (pipes, redirections, variables, globs, several commands) goes to the real shell.
 *
 * <p>Apps that unzip their programs' libraries at run time (Seal's Python and FFmpeg) name
 * those folders in {@code LD_LIBRARY_PATH}. For an exec-native command, an app's value (one
 * that differs from the variable the runtime was started with) goes to the loader as
 * {@code DROIDUIN_LD_LIBRARY_PATH} instead: under its own name the host's loader would search
 * those folders for the droiduin binary's own libraries, where Android builds of
 * {@code libz.so.1} and others would break it.
 *
 * <p>Android without root has no {@code su}: starting it fails at once with
 * {@code IOException} (error=2), which is how root libraries such as libsu detect a phone
 * without root. The host's {@code su} would instead start and wait for a password that never
 * comes, hanging the app's root probe, so a command running {@code su} (by name, or by a
 * path ending in {@code /su}) fails as on Android.
 *
 * <p>The launcher names the library directory in the {@code droiduin.native_lib_dir} system
 * property; the droiduin binary is the process's own executable, since the app's VM runs in
 * it. Pure JDK: the translator tests run it without the framework.
 */
public final class ProcessLauncher {
    private static volatile String droiduin;

    private ProcessLauncher() {}

    public static Process start(ProcessBuilder pb) throws IOException {
        List<String> command = pb.command();
        refuseSu(command, pb.directory());
        Process inVm = inVm(command);
        if (inVm != null) {
            return inVm;
        }
        List<String> exec = execNative(command, pb.directory());
        if (exec == null) {
            return pb.start();
        }
        pb.command(exec);
        Map<String, String> env = pb.environment();
        String appPath = env.get(LIBRARY_PATH);
        boolean moved = isAppLibraryPath(appPath);
        if (moved) {
            setHostLibraryPath(env);
            env.put(NATIVE_LIBRARY_PATH, appPath);
        }
        try {
            return pb.start();
        } finally {
            pb.command(command);
            if (moved) {
                env.remove(NATIVE_LIBRARY_PATH);
                env.put(LIBRARY_PATH, appPath);
            }
        }
    }

    public static Process exec(Runtime runtime, String command) throws IOException {
        return exec(runtime, command, null, null);
    }

    public static Process exec(Runtime runtime, String command, String[] envp)
            throws IOException {
        return exec(runtime, command, envp, null);
    }

    /** As {@code Runtime.exec(String, String[], File)}, which splits at whitespace. */
    @SuppressWarnings("deprecation")
    public static Process exec(Runtime runtime, String command, String[] envp, File dir)
            throws IOException {
        if (command != null) {
            StringTokenizer st = new StringTokenizer(command);
            List<String> words = new ArrayList<>();
            while (st.hasMoreTokens()) {
                words.add(st.nextToken());
            }
            refuseSu(words, dir);
            Process inVm = inVm(words);
            if (inVm != null) {
                return inVm;
            }
            List<String> exec = execNative(words, dir);
            if (exec != null) {
                return runtime.exec(exec.toArray(new String[0]), nativeEnv(envp), dir);
            }
        }
        return runtime.exec(command, envp, dir);
    }

    public static Process exec(Runtime runtime, String[] cmdarray) throws IOException {
        return exec(runtime, cmdarray, null, null);
    }

    public static Process exec(Runtime runtime, String[] cmdarray, String[] envp)
            throws IOException {
        return exec(runtime, cmdarray, envp, null);
    }

    public static Process exec(Runtime runtime, String[] cmdarray, String[] envp, File dir)
            throws IOException {
        if (cmdarray != null) {
            refuseSu(Arrays.asList(cmdarray), dir);
        }
        Process inVm = cmdarray == null ? null : inVm(Arrays.asList(cmdarray));
        if (inVm != null) {
            return inVm;
        }
        List<String> exec = cmdarray == null ? null : execNative(Arrays.asList(cmdarray), dir);
        if (exec == null) {
            return runtime.exec(cmdarray, envp, dir);
        }
        return runtime.exec(exec.toArray(new String[0]), nativeEnv(envp), dir);
    }

    private static final String LIBRARY_PATH = "LD_LIBRARY_PATH";
    private static final String NATIVE_LIBRARY_PATH = "DROIDUIN_LD_LIBRARY_PATH";

    /** Whether {@code value} of {@code LD_LIBRARY_PATH} is the app's, not the runtime's. */
    private static boolean isAppLibraryPath(String value) {
        return value != null && !value.equals(System.getenv(LIBRARY_PATH));
    }

    /** Sets {@code env}'s {@code LD_LIBRARY_PATH} to the runtime's own (none: removed). */
    private static void setHostLibraryPath(Map<String, String> env) {
        String host = System.getenv(LIBRARY_PATH);
        if (host == null) {
            env.remove(LIBRARY_PATH);
        } else {
            env.put(LIBRARY_PATH, host);
        }
    }

    /**
     * {@code envp} (a {@code Runtime.exec} environment, null to inherit) for an exec-native
     * command: an app's {@code LD_LIBRARY_PATH} renamed for the loader.
     */
    private static String[] nativeEnv(String[] envp) {
        if (envp == null) {
            return null;
        }
        String prefix = LIBRARY_PATH + "=";
        List<String> out = new ArrayList<>(envp.length + 1);
        for (String e : envp) {
            if (e != null && e.startsWith(prefix)
                    && isAppLibraryPath(e.substring(prefix.length()))) {
                out.add(NATIVE_LIBRARY_PATH + "=" + e.substring(prefix.length()));
                String host = System.getenv(LIBRARY_PATH);
                if (host != null) {
                    out.add(prefix + host);
                }
            } else {
                out.add(e);
            }
        }
        return out.toArray(new String[0]);
    }

    /**
     * {@code command} through {@code droiduin exec-native} when its program is an ELF file
     * in the app's native library directory (a relative path with a slash resolved against
     * {@code dir}, as the kernel would), else {@code null}.
     */
    private static List<String> execNative(List<String> command, File dir) {
        String libDir = System.getProperty("droiduin.native_lib_dir");
        if (libDir == null || command.isEmpty() || command.get(0) == null) {
            return null;
        }
        String program = command.get(0);
        File file = new File(program);
        if (!file.isAbsolute()) {
            if (program.indexOf('/') < 0) {
                return null; // looked up in PATH
            }
            file = new File(dir != null ? dir.getAbsoluteFile() : new File("").getAbsoluteFile(),
                    program);
        }
        try {
            Path exe = file.toPath().toRealPath();
            if (!exe.startsWith(Path.of(libDir).toRealPath()) || !isElf(exe)) {
                return null;
            }
            List<String> out = new ArrayList<>(command.size() + 2);
            out.add(droiduin());
            out.add("exec-native");
            out.add(file.getPath());
            out.addAll(command.subList(1, command.size()));
            return out;
        } catch (IOException e) {
            return null; // missing or unreadable: the start reports it
        }
    }

    /**
     * Throws what starting a missing program throws (libcore's and the JDK's
     * {@code ProcessBuilder.start} message) when {@code command} runs {@code su}.
     */
    private static void refuseSu(List<String> command, File dir) throws IOException {
        if (command.isEmpty()) {
            return;
        }
        String program = command.get(0);
        if (program == null || !(program.equals("su") || program.endsWith("/su"))) {
            return;
        }
        throw new IOException("Cannot run program \"" + program + "\""
                + (dir == null ? "" : " (in directory \"" + dir + "\")")
                + ": error=2, No such file or directory",
                new IOException("error=2, No such file or directory"));
    }

    /**
     * {@code command} started as a process in the app's VM when it runs an Android tool
     * answered there ({@link Logcat}, {@link Getprop}, {@link Pm}), directly or as a shell's
     * one-command script ({@link #script}), else null.
     */
    private static Process inVm(List<String> command) {
        List<String> script = script(command);
        return tool(script != null ? script : command);
    }

    /** {@code command} started in the app's VM when it runs one of its tools, else null. */
    private static Process tool(List<String> command) {
        List<String> args = command.isEmpty() ? command : command.subList(1, command.size());
        if (runs(command, "logcat")) {
            return Logcat.start(args);
        }
        if (runs(command, "getprop") && args.size() <= 2) { // NAME DEFAULT at most
            return Getprop.start(args);
        }
        if (runs(command, "pm")) {
            return Pm.start(args);
        }
        return null;
    }

    /**
     * The words of the script when {@code command} is {@code sh -c SCRIPT [NAME ARGS...]} (by
     * name or system path) and SCRIPT is one simple command: words of letters, digits and
     * {@code -_.,:/@+=%}, or quoted ({@code '...'}, or {@code "..."} without {@code $},
     * {@code `} or {@code \}), separated by spaces or tabs. Null for any other command or
     * script, which only the real shell runs right. The arguments after SCRIPT are its
     * {@code $0}, {@code $1}...: unused by a script without variables.
     */
    private static List<String> script(List<String> command) {
        if (command.size() < 3 || !runs(command, "sh") || !"-c".equals(command.get(1))
                || command.get(2) == null) {
            return null;
        }
        String script = command.get(2);
        List<String> words = new ArrayList<>();
        StringBuilder word = null;
        for (int i = 0; i < script.length(); i++) {
            char c = script.charAt(i);
            if (c == ' ' || c == '\t') {
                if (word != null) {
                    words.add(word.toString());
                    word = null;
                }
                continue;
            }
            if (word == null) {
                word = new StringBuilder();
            }
            if (c == '\'' || c == '"') {
                int end = script.indexOf(c, i + 1);
                if (end < 0) {
                    return null;
                }
                String quoted = script.substring(i + 1, end);
                if (c == '"' && (quoted.indexOf('$') >= 0 || quoted.indexOf('`') >= 0
                        || quoted.indexOf('\\') >= 0)) {
                    return null;
                }
                word.append(quoted);
                i = end;
            } else if ((c < 0x80 && Character.isLetterOrDigit(c))
                    || "-_.,:/@+=%".indexOf(c) >= 0) {
                word.append(c);
            } else {
                return null;
            }
        }
        if (word != null) {
            words.add(word.toString());
        }
        return words.isEmpty() ? null : words;
    }

    /** Whether {@code command} runs Android's {@code tool}, by name or system path. */
    private static boolean runs(List<String> command, String tool) {
        if (command.isEmpty()) {
            return false;
        }
        String program = command.get(0);
        return tool.equals(program) || ("/system/bin/" + tool).equals(program);
    }

    private static boolean isElf(Path p) throws IOException {
        byte[] magic = new byte[4];
        try (InputStream in = Files.newInputStream(p)) {
            return in.readNBytes(magic, 0, 4) == 4 && magic[0] == 0x7f && magic[1] == 'E'
                    && magic[2] == 'L' && magic[3] == 'F';
        }
    }

    /** The droiduin binary: this process's executable. */
    /** This process's {@code droiduin} executable, the rebuilt one when it was replaced. */
    public static String droiduin() throws IOException {
        String path = droiduin;
        if (path == null) {
            path = Files.readSymbolicLink(Path.of("/proc/self/exe")).toString();
            // A binary rebuilt while the app runs: the new one is at the same path.
            if (path.endsWith(" (deleted)")) {
                path = path.substring(0, path.length() - " (deleted)".length());
            }
            droiduin = path;
        }
        return path;
    }
}
