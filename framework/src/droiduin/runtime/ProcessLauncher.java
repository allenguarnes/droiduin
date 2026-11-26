package droiduin.runtime;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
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
 * <p>Android's {@code logcat} has no host counterpart; an app sees only its own lines in it,
 * and droiduin keeps none (they go to stderr). It runs as a process with no output that
 * exits 0, so crash reporters that attach {@code logcat -d} to their reports get an empty
 * log instead of an {@code IOException}.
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
        if (isLogcat(command)) {
            return new EmptyProcess();
        }
        List<String> exec = execNative(command, pb.directory());
        if (exec == null) {
            return pb.start();
        }
        pb.command(exec);
        try {
            return pb.start();
        } finally {
            pb.command(command);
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
            if (isLogcat(words)) {
                return new EmptyProcess();
            }
            List<String> exec = execNative(words, dir);
            if (exec != null) {
                return runtime.exec(exec.toArray(new String[0]), envp, dir);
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
        if (cmdarray != null && isLogcat(Arrays.asList(cmdarray))) {
            return new EmptyProcess();
        }
        List<String> exec = cmdarray == null ? null : execNative(Arrays.asList(cmdarray), dir);
        return runtime.exec(exec == null ? cmdarray : exec.toArray(new String[0]), envp, dir);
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

    /** Whether {@code command} runs Android's {@code logcat}, by name or system path. */
    private static boolean isLogcat(List<String> command) {
        if (command.isEmpty()) {
            return false;
        }
        String program = command.get(0);
        return "logcat".equals(program) || "/system/bin/logcat".equals(program);
    }

    /** A process that has already exited 0 with no output and ignores its input. */
    private static final class EmptyProcess extends Process {
        private final InputStream mOut = InputStream.nullInputStream();
        private final InputStream mErr = InputStream.nullInputStream();
        private final java.io.OutputStream mIn = java.io.OutputStream.nullOutputStream();

        @Override
        public java.io.OutputStream getOutputStream() {
            return mIn;
        }

        @Override
        public InputStream getInputStream() {
            return mOut;
        }

        @Override
        public InputStream getErrorStream() {
            return mErr;
        }

        @Override
        public int waitFor() {
            return 0;
        }

        @Override
        public int exitValue() {
            return 0;
        }

        @Override
        public void destroy() {
        }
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
