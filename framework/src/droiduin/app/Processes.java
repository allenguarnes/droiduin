package droiduin.app;

import android.content.Intent;
import android.content.pm.ComponentInfo;
import android.os.Handler;
import android.os.Parcel;
import android.util.Log;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

/**
 * The app's processes. A process name ({@code android:process}) that declares an activity is a
 * real process, with its own VM, Application and main thread, started by the supervisor of
 * {@code droiduin run} (no system server); components of any other process name run in the
 * main process. The launcher names them all ({@code -Ddroiduin.processes}, main first) and
 * this process's index ({@code -Ddroiduin.process}).
 *
 * <p>Processes reach each other only through one-way envelopes: an activity start
 * ({@link ActivityTask}), which starts the target process if it does not run, and a service
 * start ({@link Services}), dropped when the target does not run. Sending returns once the
 * supervisor has the envelope, so the sender may exit right after (crash screens,
 * ProcessPhoenix). An envelope is the xdg-activation token (UTF-8, empty for none), a NUL, then
 * a {@link Parcel}: the kind, then the intents. There are no results, bindings or broadcasts
 * across processes.
 *
 * <p>A process started for an envelope reads it first ({@link #receive}); later ones arrive on
 * the inbox thread ({@link #startInbox}) and run on the main thread. A process other than the
 * main one prefixes its output lines with its name: all of an app's processes share its log.
 */
public final class Processes {
    private static final String TAG = "Processes";
    static final int ACTIVITY = 1;
    static final int SERVICE = 2;
    /** Request header bit: deliver only to a running process. */
    private static final int IF_RUNNING = 0x8000;

    private static String[] sNames = new String[0];
    private static int sIndex;

    private Processes() {}

    /** Reads the process list and this process's place in it; returns this process's name. */
    static String init(String packageName) {
        String names = System.getProperty("droiduin.processes");
        sNames = names == null || names.isEmpty() ? new String[] {packageName}
                : names.split(",");
        int index = Integer.getInteger("droiduin.process", 0);
        sIndex = index >= 0 && index < sNames.length ? index : 0;
        if (sIndex != 0) {
            prefixOutput(sNames[sIndex]);
        }
        return sNames[sIndex];
    }

    /** This process's index: 0 for the main process. */
    static int index() {
        return sIndex;
    }

    static boolean isMainProcess() {
        return sIndex == 0;
    }

    /** The process that components of process {@code name} run in: its own, else the main one. */
    static int indexOf(String name) {
        for (int i = 1; i < sNames.length; i++) {
            if (sNames[i].equals(name)) {
                return i;
            }
        }
        return 0;
    }

    /** Whether component {@code info} runs in this process. */
    static boolean isLocal(ComponentInfo info) {
        return indexOf(info.processName) == sIndex;
    }

    /** Whether this process was started for an envelope, which waits in its inbox. */
    static boolean startedByEnvelope() {
        return "1".equals(System.getProperty("droiduin.process.envelope"));
    }

    /** Starts {@code intents} (resolved to activities of process {@code index}) there. */
    static boolean startActivities(int index, Intent[] intents, String token) {
        Parcel p = Parcel.obtain();
        p.writeInt(ACTIVITY);
        p.writeTypedArray(intents, 0);
        return send(index, token, p);
    }

    /** Starts service {@code intent} in process {@code index}, if that process runs. */
    static boolean startService(int index, Intent intent) {
        Parcel p = Parcel.obtain();
        p.writeInt(SERVICE);
        p.writeTypedArray(new Intent[] {intent}, 0);
        return send(index | IF_RUNNING, null, p);
    }

    private static boolean send(int header, String token, Parcel p) {
        byte[] body;
        try {
            body = p.marshall();
        } finally {
            p.recycle();
        }
        byte[] t = (token == null ? "" : token).getBytes(StandardCharsets.UTF_8);
        byte[] envelope = new byte[t.length + 1 + body.length];
        System.arraycopy(t, 0, envelope, 0, t.length);
        System.arraycopy(body, 0, envelope, t.length + 1, body.length);
        if (Log.DIAGNOSTICS) {
            Log.i(TAG, "Envelope for " + sNames[header & ~IF_RUNNING] + " (" + envelope.length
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
        Parcel p = Parcel.obtain();
        try {
            p.unmarshall(b, nul + 1, b.length - nul - 1);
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

    /** Runs the envelopes that arrive later on the main thread, from a daemon thread. */
    static void startInbox(final Handler main, final ClassLoader loader) {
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
            } else if (e.kind == SERVICE) {
                Services.start(e.intents[0]);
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

    private static final class LinePrefix extends FilterOutputStream {
        private final byte[] mPrefix;
        private boolean mLineStart = true;

        LinePrefix(OutputStream out, byte[] prefix) {
            super(out);
            mPrefix = prefix;
        }

        @Override
        public synchronized void write(int b) throws IOException {
            if (mLineStart) {
                out.write(mPrefix);
            }
            out.write(b);
            mLineStart = b == '\n';
        }

        @Override
        public synchronized void write(byte[] b, int off, int len) throws IOException {
            int end = off + len;
            while (off < end) {
                if (mLineStart) {
                    out.write(mPrefix);
                    mLineStart = false;
                }
                int nl = off;
                while (nl < end && b[nl] != '\n') {
                    nl++;
                }
                if (nl < end) {
                    nl++;
                    mLineStart = true;
                }
                out.write(b, off, nl - off);
                off = nl;
            }
        }
    }

    private static native boolean nSend(int header, byte[] envelope);

    private static native byte[] nReceive();

    private static native boolean nSignal(int pid, int signal);
}
