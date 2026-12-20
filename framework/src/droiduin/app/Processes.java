package droiduin.app;

import android.content.Intent;
import android.content.pm.ComponentInfo;
import android.os.Handler;
import android.os.IBinder;
import android.os.Parcel;
import android.util.Log;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

/**
 * The app's processes. A process name ({@code android:process}) of an activity, a service or
 * a provider is a real process, with its own VM, Application and main thread, started by the
 * supervisor of {@code droiduin run} when something of it is first needed. Every declared name
 * is one, however many; the supervisor runs at most 16 of them at once, and refuses to start
 * another while that many run (what it was started for fails) rather than run its components
 * somewhere else. The launcher names them all ({@code -Ddroiduin.processes}, main first) and
 * this process's index ({@code -Ddroiduin.process}), which names a process everywhere.
 *
 * <p>A service or provider of another process is reached as another app's is, through
 * droiduin-system ({@link RemoteServices}, {@link RemoteProviders}): Binder calls, the
 * process started in the background when it does not run and gone again when idle
 * ({@link AppThread}). A receiver runs in its process: a broadcast reaches those of the
 * sending process in it, and goes through droiduin-system to those of the app's other
 * processes ({@link RemoteBroadcasts}): the receivers registered there, and the manifest
 * ones, whose process starts for it as for another app's.
 *
 * <p>Besides that, processes send each other one-way envelopes through the supervisor, which
 * starts the target process if it does not run: an activity start ({@link ActivityTask}), and
 * the request to attach to droiduin-system ({@link #attach}), which has work for the target.
 * Sending returns once the supervisor has the envelope, so the sender may exit right after
 * (crash screens, ProcessPhoenix). An envelope is the xdg-activation token (UTF-8, empty for none), a NUL, the
 * names of the parcel's binders (one per line, empty for an entry that is none), a NUL, then
 * a {@link Parcel}: the kind (its first byte, which the launcher reads to tell the new process
 * what it starts for), then the intents. Binders in the intents (an account
 * authenticator's response, a result receiver) are registered with droiduin-system under those
 * names ({@code <package>/xprocess.<n>}, kept for the process's life) and looked up by the
 * receiving process; file descriptors don't cross. Envelopes carry no activity results: a
 * start for a result of an activity of another process goes through droiduin-system instead,
 * as another app's ({@link RemoteActivities}), and its result comes back that way.
 *
 * <p>An {@code android:isolatedProcess} service runs in an isolated process per binding
 * instance, which droiduin-system starts with an isolated uid through the supervisor (the main
 * process passes the request on: {@link #startIsolated}); such a process
 * ({@code -Ddroiduin.process.isolated} names it) hosts that service alone, has no envelopes,
 * and reaches the app only through droiduin-system.
 *
 * <p>A process started for an envelope reads it first ({@link #receive}); later ones arrive on
 * the inbox thread ({@link #startInbox}) and run on the main thread. A process other than the
 * main one prefixes its output lines with its name: all of an app's processes share its log.
 */
public final class Processes {
    private static final String TAG = "Processes";
    static final int ACTIVITY = 1;
    static final int ATTACH = 2;

    private static String[] sNames = new String[0];
    private static int sIndex;
    /** This process's name when it is an isolated one, else null. */
    private static String sIsolated;
    /** The app's package: envelope binders are registered under it. */
    private static String sPackage;

    private Processes() {}

    /** Reads the process list and this process's place in it; returns this process's name. */
    static String init(String packageName) {
        sPackage = packageName;
        // The VM exits without end(): the app called System.exit (the explorer's own exits
        // keep their status, which tell its driver what happened).
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (!sEnding && !droiduin.explore.Explorer.ENABLED) {
                exiting(exitingStack(), -1);
            }
        }, "exiting"));
        String names = System.getProperty("droiduin.processes");
        sNames = names == null || names.isEmpty() ? new String[] {packageName}
                : names.split(",");
        int index = Integer.getInteger("droiduin.process", 0);
        sIsolated = System.getProperty("droiduin.process.isolated");
        if (sIsolated != null) {
            // A slot past the app's processes.
            sIndex = index;
            prefixOutput(sIsolated);
            return sIsolated;
        }
        sIndex = index >= 0 && index < sNames.length ? index : 0;
        if (sIndex != 0) {
            prefixOutput(sNames[sIndex]);
        }
        return sNames[sIndex];
    }

    /** Whether this is an isolated service's process. */
    static boolean isIsolated() {
        return sIsolated != null;
    }

    /** How many processes the app has. */
    static int count() {
        return sNames.length;
    }

    /** This process's index: 0 for the main process. */
    static int index() {
        return sIndex;
    }

    static boolean isMainProcess() {
        return sIndex == 0 && sIsolated == null;
    }

    /** This process's name. */
    static String name() {
        return sIsolated != null ? sIsolated : sNames[sIndex];
    }

    /**
     * The process that components of process {@code name} run in: its own, else (a name the
     * app does not declare) the main one.
     */
    static int indexOf(String name) {
        for (int i = 1; i < sNames.length; i++) {
            if (sNames[i].equals(name)) {
                return i;
            }
        }
        return 0;
    }

    /**
     * Whether component {@code info} runs in this process: an isolated service only in an
     * isolated process, which runs nothing else.
     */
    static boolean isLocal(ComponentInfo info) {
        boolean isolatedService = info instanceof android.content.pm.ServiceInfo s
                && (s.flags & android.content.pm.ServiceInfo.FLAG_ISOLATED_PROCESS) != 0;
        if (isolatedService || sIsolated != null) {
            return isolatedService && sIsolated != null;
        }
        return indexOf(info.processName) == sIndex;
    }

    /**
     * Main process: droiduin-system asks for isolated process {@code name} with isolated uid
     * {@code uid} (a launch message): the supervisor starts it.
     */
    static boolean startIsolated(int uid, String name) {
        return nStartIsolated(uid, name);
    }

    /**
     * The kind of the envelope this process was started for, which waits in its inbox
     * ({@code -Ddroiduin.process.envelope}); 0 when it was not started for one.
     */
    static int startKind() {
        return Integer.getInteger("droiduin.process.envelope", 0);
    }

    /** Starts {@code intents} (resolved to activities of process {@code index}) there. */
    static boolean startActivities(int index, Intent[] intents, String token) {
        Parcel p = Parcel.obtain();
        p.writeInt(ACTIVITY);
        p.writeTypedArray(intents, 0);
        return send(index, token, p);
    }

    /**
     * Has process {@code index} attach to droiduin-system ({@link AppThread#attach}), which
     * has work for it; the process is started for it if it does not run.
     */
    static boolean attach(int index) {
        Parcel p = Parcel.obtain();
        p.writeInt(ATTACH);
        p.writeTypedArray(new Intent[0], 0);
        return send(index, null, p);
    }

    private static boolean send(int header, String token, Parcel p) {
        byte[] body;
        StringBuilder names = new StringBuilder();
        try {
            java.util.List<Object> objects = p.envelopeObjects();
            for (int i = 0; i < objects.size(); i++) {
                if (i > 0) {
                    names.append('\n');
                }
                names.append(register(objects.get(i)));
            }
            body = p.marshallData();
        } finally {
            p.recycle();
        }
        byte[] t = (token == null ? "" : token).getBytes(StandardCharsets.UTF_8);
        byte[] n = names.toString().getBytes(StandardCharsets.UTF_8);
        byte[] envelope = new byte[t.length + 1 + n.length + 1 + body.length];
        System.arraycopy(t, 0, envelope, 0, t.length);
        System.arraycopy(n, 0, envelope, t.length + 1, n.length);
        System.arraycopy(body, 0, envelope, t.length + n.length + 2, body.length);
        if (Log.DIAGNOSTICS) {
            Log.i(TAG, "Envelope for " + sNames[header] + " (" + envelope.length
                    + " bytes)");
        }
        return nSend(header, envelope);
    }

    /**
     * {@code android.os.Process.sendSignal} to another process: only the app's own processes
     * get it (the supervisor refuses any other pid). False when there is no supervisor.
     */
    public static boolean signal(int pid, int signal) {
        return nSignal(pid, signal);
    }

    /**
     * Ends this process with {@code status} as Android ends an app's process, which it kills:
     * the writes the app queued ({@code SharedPreferences.apply}) are done and its output is
     * flushed, then the process is gone at once. No shutdown hooks or native exit handlers
     * run, and nothing waits for the app's threads or the VM's own exit (HotSpot's waits up to
     * 300 ms for any thread in native code: a Looper's poll, the display's reader). The
     * process that records the app's AOT cache halts the VM instead, which writes the
     * training data (still no shutdown hooks). Returns only where frame stats are written
     * ({@link droiduin.graphics.FrameStats}, from a shutdown hook): the caller then exits
     * through the VM.
     */
    @droiduin.Internal
    public static void end(int status) {
        sEnding = true;
        SharedPreferencesImpl.waitToFinish();
        System.out.flush();
        System.err.flush();
        if (!droiduin.graphics.FrameStats.ENABLED) {
            nEnd(status);
            Runtime.getRuntime().halt(status);
        }
    }

    /** Set once {@link #end} runs: the VM's exit is then not the app's own. */
    private static volatile boolean sEnding;

    /**
     * The app ends this process itself with {@code status} ({@code
     * Process.killProcess(myPid())}, its own {@code System.exit}): tells the supervisor first, so
     * the app's exit counts as clean, as Android shows no crash for it. Ended while restarting
     * at a new size ({@link #restarting}), the main process is started again, as Android
     * restarts an app's process for that change.
     */
    @droiduin.Internal
    public static void exiting(int status) {
        exiting(Thread.currentThread().getStackTrace(), status);
    }

    /**
     * {@link #exiting}, the app's call that ends the process found in {@code stack} (its
     * thread's): the log names it, with where it was called, as an error for a non-zero
     * status ({@code status}, or -1 when only the VM's exit knows it).
     */
    private static void exiting(StackTraceElement[] stack, int status) {
        // The outermost frame of an exit call: what the app called; its callers follow.
        int at = -1;
        String call = null;
        for (int i = 0; i < stack.length; i++) {
            String c = exitCall(stack[i]);
            if (c != null) {
                at = i;
                call = c;
            }
        }
        StringBuilder place = new StringBuilder();
        for (int i = at + 1; call != null && i < stack.length && i <= at + EXIT_FRAMES; i++) {
            StackTraceElement f = stack[i];
            place.append(f.getClassName()).append('.').append(f.getMethodName()).append('(')
                    .append(f.isNativeMethod() ? "Native Method"
                            : f.getFileName() == null ? "Unknown Source"
                            : f.getLineNumber() < 0 ? f.getFileName()
                            : f.getFileName() + ":" + f.getLineNumber())
                    .append(")\n");
        }
        nExiting(sRestarting, call, place.toString(), status);
    }

    /** How many of the frames that called an exit call the log shows. */
    private static final int EXIT_FRAMES = 12;

    /**
     * The call {@code frame} is, as the log names it, when it ends the process: the VM's exit
     * (the status follows from it) or a kill of this process; else null.
     */
    private static String exitCall(StackTraceElement frame) {
        String m = frame.getMethodName();
        return switch (frame.getClassName()) {
            case "java.lang.System" -> m.equals("exit") ? "System.exit" : null;
            case "java.lang.Runtime" -> m.equals("exit") ? "Runtime.exit" : null;
            case "android.os.Process" ->
                    m.equals("killProcess") ? "Process.killProcess(myPid())"
                    : m.equals("sendSignal") ? "Process.sendSignal(myPid(), SIGNAL_KILL)"
                    : null;
            default -> null;
        };
    }

    /** The stack of the thread whose {@code System.exit} runs the shutdown hooks, else empty. */
    private static StackTraceElement[] exitingStack() {
        for (StackTraceElement[] stack : Thread.getAllStackTraces().values()) {
            for (StackTraceElement f : stack) {
                if (f.getClassName().equals("java.lang.Shutdown")
                        && f.getMethodName().equals("exit")) {
                    return stack;
                }
            }
        }
        return new StackTraceElement[0];
    }

    /** {@link #exiting}: the main process restarts its Activity at a size the user chose. */
    private static volatile boolean sRestarting;

    /**
     * Says whether the main process is restarting an Activity at a size the user chose
     * ({@link Launcher#restartAtNewSize}): Unity's player ends its process as its Activity is
     * destroyed.
     */
    static void restarting(boolean restarting) {
        sRestarting = restarting && sIndex == 0;
    }

    /**
     * This process's activity task opened or ended ({@link ActivityTask}): tells the
     * supervisor, which counts a crash of a process that had one as the app's even when it
     * started in the background, and ends every process of an app whose background activity
     * the user restricted once none has a task (crates/droiduin/src/supervisor.rs).
     */
    static void task(boolean open) {
        nTask(open);
    }

    /**
     * Whether the user restricted the app's background activity now (the hub's "Background
     * activity" switch off: Android's app op {@code RUN_ANY_IN_BACKGROUND} denied), from the
     * process's live settings; false without natives.
     */
    @droiduin.Internal
    public static boolean backgroundRestricted() {
        try {
            return nBackgroundRestricted();
        } catch (UnsatisfiedLinkError e) {
            return false;
        }
    }

    private static int sRegistered;

    /** The name a binder in an envelope goes under ({@link #send}); "" for anything else. */
    private static String register(Object o) {
        if (!(o instanceof IBinder b)) {
            if (o != null) {
                Log.w(TAG, "A file descriptor does not cross to another process");
            }
            return "";
        }
        // A binder of another process goes through a local one that forwards to it.
        android.os.Binder local = b instanceof android.os.Binder own ? own : new Forward(b);
        String name;
        synchronized (Processes.class) {
            name = "xprocess." + sIndex + "." + ++sRegistered;
        }
        android.os.ServiceManager.addService(name, local);
        return name;
    }

    /** Forwards calls to a binder of another process. */
    private static final class Forward extends android.os.Binder {
        private final IBinder mTarget;

        Forward(IBinder target) {
            mTarget = target;
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws android.os.RemoteException {
            return mTarget.transact(code, data, reply, flags);
        }
    }

    /** One received envelope. */
    static final class Envelope {
        final int kind;
        /** The xdg-activation token, or null. */
        final String token;
        final Intent[] intents;

        Envelope(int kind, String token, Intent[] intents) {
            this.kind = kind;
            this.token = token;
            this.intents = intents;
        }
    }

    /** The next envelope, waiting for it; null once there will be none. */
    static Envelope receive(ClassLoader loader) {
        byte[] b = nReceive();
        if (b == null) {
            return null;
        }
        int nul = 0;
        while (nul < b.length && b[nul] != 0) {
            nul++;
        }
        String token = nul == 0 ? null : new String(b, 0, nul, StandardCharsets.UTF_8);
        int end = nul + 1;
        while (end < b.length && b[end] != 0) {
            end++;
        }
        String names = new String(b, nul + 1, end - nul - 1, StandardCharsets.UTF_8);
        Parcel p = Parcel.obtain();
        try {
            p.unmarshall(b, end + 1, b.length - end - 1);
            if (!names.isEmpty()) {
                java.util.ArrayList<Object> objects = new java.util.ArrayList<>();
                for (String name : names.split("\n", -1)) {
                    objects.add(name.isEmpty() ? null
                            : android.os.ServiceManager.getService(sPackage + "/" + name));
                }
                p.setEnvelopeObjects(objects);
            }
            p.setDataPosition(0);
            int kind = p.readInt();
            Intent[] intents = p.createTypedArray(Intent.CREATOR);
            for (Intent intent : intents) {
                intent.setExtrasClassLoader(loader);
            }
            return new Envelope(kind, token, intents);
        } finally {
            p.recycle();
        }
    }

    /**
     * Runs the envelopes that arrive later on the main thread, from a daemon thread; an
     * isolated process gets none.
     */
    static void startInbox(final Handler main, final ClassLoader loader) {
        if (sIsolated != null) {
            return;
        }
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                Envelope e;
                while ((e = receive(loader)) != null) {
                    final Envelope envelope = e;
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            deliver(envelope);
                        }
                    });
                }
            }
        }, "droiduin-inbox");
        t.setDaemon(true);
        t.start();
    }

    private static void deliver(Envelope e) {
        try {
            if (e.kind == ACTIVITY) {
                ActivityTask.offerActivationToken(e.token);
                ActivityTask.startActivities(null, e.intents, -1);
            } else if (e.kind == ATTACH) {
                AppThread.attach();
            }
        } catch (RuntimeException ex) {
            Log.w(TAG, "Envelope from another process failed", ex);
        }
    }

    /** Prefixes every line of standard output and error with {@code [name] }. */
    private static void prefixOutput(String name) {
        byte[] prefix = ("[" + name + "] ").getBytes(StandardCharsets.UTF_8);
        System.setOut(new PrintStream(new LinePrefix(System.out, prefix), true));
        System.setErr(new PrintStream(new LinePrefix(System.err, prefix), true));
    }

    /**
     * Writes each line as one write of the prefix and the line: the app's processes share
     * one pipe to the log writer, and a pipe write of up to {@code PIPE_BUF} is never split
     * by another process's, so a prefix can't end up on another process's line. A partial
     * line waits for its end or a flush.
     */
    private static final class LinePrefix extends FilterOutputStream {
        private final byte[] mPrefix;
        private final java.io.ByteArrayOutputStream mLine = new java.io.ByteArrayOutputStream();
        private boolean mLineStart = true;

        LinePrefix(OutputStream out, byte[] prefix) {
            super(out);
            mPrefix = prefix;
        }

        @Override
        public synchronized void write(int b) throws IOException {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public synchronized void write(byte[] b, int off, int len) throws IOException {
            int end = off + len;
            while (off < end) {
                if (mLineStart && mLine.size() == 0) {
                    mLine.write(mPrefix);
                }
                int nl = off;
                while (nl < end && b[nl] != '\n') {
                    nl++;
                }
                boolean complete = nl < end;
                if (complete) {
                    nl++;
                }
                mLine.write(b, off, nl - off);
                off = nl;
                if (complete) {
                    emit();
                    mLineStart = true;
                }
            }
        }

        @Override
        public synchronized void flush() throws IOException {
            if (mLine.size() > 0) {
                emit();
                mLineStart = false;
            }
            out.flush();
        }

        private void emit() throws IOException {
            out.write(mLine.toByteArray());
            out.flush();
            mLine.reset();
        }
    }

    private static native boolean nSend(int header, byte[] envelope);

    private static native byte[] nReceive();

    private static native boolean nSignal(int pid, int signal);

    private static native boolean nStartIsolated(int uid, String name);

    private static native void nExiting(boolean again, String call, String place, int status);

    private static native void nTask(boolean open);

    private static native boolean nBackgroundRestricted();

    private static native void nEnd(int status);
}
