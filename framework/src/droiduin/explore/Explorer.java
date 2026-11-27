package droiduin.explore;

import android.content.Intent;
import android.os.Looper;
import android.util.Log;

import droiduin.view.ViewRoot;

import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.concurrent.Callable;

/**
 * The UI explorer ({@code -Ddroiduin.explore=<events file>}, headless): taps every reachable
 * control of the app and records what happens, for {@code tests/compat/explore.sh}. Off
 * unless that property is set; the hooks elsewhere then do nothing.
 *
 * <p>It runs on its own thread and acts on the main thread like input does, and waits for
 * the app to be idle after each step ({@link Actions}).
 *
 * <p>Exploration is depth-first over {@link Screen}s up to {@code droiduin.explore_depth}
 * (default 4) taps deep. Each control is tried once per screen; a tap that leads to a new
 * screen explores it, then Back must return to the screen before; otherwise, and when the app
 * finishes or crashes, the process exits ({@link #EXIT_RESTART}, or the crash's exit) and the
 * driver starts it again. The new process reads the events file, picks the shallowest screen
 * with untried controls (at most {@link #MAX_ATTEMPTS} failed replays each) and replays the
 * recorded taps from launch to it. When no screen has untried controls it writes {@code D}
 * and exits 0; past {@code droiduin.explore_deadline} (epoch ms) it writes {@code Q} and exits.
 *
 * <p>Scrollable containers are controls too ({@link Screen}): a fling and a wheel, tried like
 * taps, last. Controls a scroll brings into view join the screen ({@code scrolled}), and
 * scrolls that brought any go into the paths recorded from there on. A fling that brought new
 * controls is tried again, up to {@link #MAX_FLINGS} times per container and screen in a
 * process; so is one whose screen has untried controls first seen after a scroll and not in
 * view now (after a new launch).
 *
 * <p>The events file is TSV, appended by every launch, one event per line, the event's letter
 * first: {@code L} launch; {@code S screen depth parent path} screen found; {@code C screen key
 * desc scrolled} control found ({@code scrolled} when first seen after a scroll, else {@code
 * -}); {@code T screen step} control tapped; {@code R screen key result busy} the outcome
 * ({@code same}, {@code new}, {@code known}, {@code deep}, {@code finished}); {@code P screen
 * step} replayed step; {@code K screen} Back; {@code A screen}, {@code V screen}
 * replay attempted and arrived; {@code E screen intent} an intent that would leave the app,
 * blocked ({@link #blocksExternal}); {@code X exception message framework-frame
 * not-implemented-member app-frame path trail} a crash or hang ({@link #crashed}), the path
 * being the recorded path to the screen acted on plus the last step; {@code D}
 * done; {@code Q} out of time; {@code Z message} explorer failure. A step is {@code
 * action|x|y|screen-x|screen-y|key|description}, {@code x, y} in the window acted on, the
 * action one of {@link Actions#perform}'s; a path or trail is steps joined by {@code " > "},
 * the trail being every step since launch.
 *
 * <p>{@code -Ddroiduin.explore_replay=<file>} replays the trail in that file instead (one
 * line) and exits 0 after it, so a crash it reproduces is recorded like one found exploring.
 */
@droiduin.Internal
public final class Explorer {
    private static final String TAG = "Explore";
    private static final String EVENTS = System.getProperty("droiduin.explore");
    /** Whether the explorer runs in this process. */
    public static final boolean ENABLED = EVENTS != null;
    private static final String REPLAY = System.getProperty("droiduin.explore_replay");
    private static final long DEADLINE = Long.getLong("droiduin.explore_deadline",
            Long.MAX_VALUE);
    private static final int MAX_DEPTH = Integer.getInteger("droiduin.explore_depth", 4);
    private static final int MAX_ATTEMPTS = 2;
    private static final int MAX_FLINGS = 3;
    /** Exit code asking the driver for a new launch. */
    static final int EXIT_RESTART = 75;
    private static final int EXIT_HANG = 76;
    private static final int EXIT_ERROR = 70;
    private static final String SEP = " > ";
    private static final String BACK = "back|0|0|0|0|-|Back";

    private static FileOutputStream sOut;
    /** Steps since launch; guarded by itself. */
    private static final ArrayList<String> sTrail = new ArrayList<>();
    /** The screen acted on and its recorded path from launch, for crash records. */
    private static volatile String sScreen = "-";
    private static volatile String sPath = "";
    private static boolean sCrashed;

    /** A screen found: how to reach it from launch, and its controls. */
    private static final class Rec {
        final String id;
        final int depth;
        final String parent;
        final String path;
        final LinkedHashSet<String> controls = new LinkedHashSet<>();
        /** The window it was last seen in, in this process. */
        ViewRoot root;

        Rec(String id, int depth, String parent, String path) {
            this.id = id;
            this.depth = depth;
            this.parent = parent;
            this.path = path;
        }
    }

    /** Leaves {@link #explore} for a new launch. */
    private static final class Restart extends RuntimeException {
        Restart() {
            super(null, null, false, false);
        }
    }

    /**
     * Leaves {@link #explore} frames up to the one whose screen is shown in {@link #window}'s
     * window, which is on top again, now showing {@link #to}.
     */
    private static final class Popped extends RuntimeException {
        final Rec window;
        final Rec to;

        Popped(Rec window, Rec to) {
            super(null, null, false, false);
            this.window = window;
            this.to = to;
        }
    }

    private final LinkedHashMap<String, Rec> mScreens = new LinkedHashMap<>();
    private final HashSet<String> mTapped = new HashSet<>();
    /** {@link #generic} keys of the controls tried, and of those whose tap crashed. */
    private final HashSet<String> mTappedGeneric = new HashSet<>();
    private final HashSet<String> mCrashed = new HashSet<>();
    private final HashMap<String, Integer> mAttempts = new HashMap<>();
    /** Controls first seen after a scroll; flings per container and screen, this process. */
    private final HashSet<String> mScrolled = new HashSet<>();
    private final HashMap<String, Integer> mFlings = new HashMap<>();
    private int mLaunches;

    private Explorer() {}

    /** Starts exploring once the first Activity is up; called on the main thread. */
    public static void start(Looper main) {
        Actions.init(main);
        // Compose builds its accessibility nodes, the explorer's view of it, only for a
        // listener; no event types are asked for.
        android.view.accessibility.AccessibilityManager.setState(true, 0);
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                new Explorer().run();
            }
        }, "Explorer");
        t.setDaemon(true);
        t.start();
    }

    /**
     * An uncaught exception on any thread (the launcher's handlers call this before the app
     * ends): records the crash with the trail that led to it, once per process.
     */
    public static void crashed(Throwable t) {
        if (!ENABLED) {
            return;
        }
        synchronized (Explorer.class) {
            if (sCrashed) {
                return;
            }
            sCrashed = true;
        }
        Throwable root = t;
        String member = "-";
        for (Throwable c = t; c != null; c = c.getCause() == c ? null : c.getCause()) {
            root = c;
            if (c instanceof droiduin.NotImplemented ni) {
                member = ni.member();
            }
        }
        record(root.getClass().getName(), String.valueOf(root.getMessage()),
                root.getStackTrace(), member);
    }

    /**
     * An Activity intent nothing in the app handles, which would go to another app or the
     * host: while exploring it is recorded and dropped (true); otherwise false.
     */
    public static boolean blocksExternal(Intent intent) {
        if (!ENABLED) {
            return false;
        }
        emit("E", sScreen, intent.toString());
        return true;
    }

    private static void record(String exception, String message, StackTraceElement[] stack,
            String member) {
        String framework = "-";
        String app = "-";
        for (StackTraceElement e : stack) {
            String c = e.getClassName();
            boolean fw = c.startsWith("android.") || c.startsWith("droiduin.")
                    || c.startsWith("com.android.");
            if (fw && framework.equals("-") && !c.equals("droiduin.NotImplemented")) {
                framework = c + "." + e.getMethodName();
            } else if (!fw && app.equals("-") && !c.startsWith("java.")
                    && !c.startsWith("jdk.") && !c.startsWith("sun.")) {
                app = c + "." + e.getMethodName();
            }
        }
        String trail;
        String path;
        synchronized (sTrail) {
            trail = String.join(SEP, sTrail);
            // The short way: the recorded path to the screen acted on, then the last step.
            String last = sTrail.isEmpty() ? "" : sTrail.get(sTrail.size() - 1);
            path = sPath.isEmpty() ? last : sPath.endsWith(last) ? sPath : sPath + SEP + last;
        }
        emit("X", exception, message, framework, member, app, path.isEmpty() ? "-" : path,
                trail.isEmpty() ? "-" : trail);
    }

    // ---- the explorer thread ----

    private void run() {
        try {
            load();
            String launched = System.getProperty("droiduin.launch_ms");
            emit("L", Integer.toString(++mLaunches), launched == null ? "-"
                    : Long.toString(System.currentTimeMillis() - Long.parseLong(launched)));
            if (REPLAY != null) {
                replayOnly();
                return;
            }
            explore();
        } catch (Restart r) {
            restart();
        } catch (Throwable t) {
            if (sCrashed) {
                return; // the app is ending
            }
            Log.e(TAG, "Explorer failed", t);
            emit("Z", t.toString());
            System.exit(EXIT_ERROR);
        }
    }

    private void explore() {
        Actions.waitIdle(Actions.LAUNCH_QUIET_MS);
        Screen s = scan();
        if (s == null) {
            done();
        }
        Rec rec = mScreens.get(s.id);
        if (mScreens.isEmpty()) {
            rec = register(s, 0, null, "");
        } else if (rec == null || rec.depth > 0) {
            rec = null; // not the launch screen we know: replay from launch
        }
        if (rec != null) {
            rec.root = s.root;
        }
        while (true) {
            if (rec == null || !hasPending(rec)) {
                rec = travel(rec);
            }
            try {
                rec = explore(rec);
                // Done here: up one screen, as a user would.
                Rec parent = rec.parent == null ? null : mScreens.get(rec.parent);
                if (parent != null) {
                    rec = goBack(parent);
                }
            } catch (Popped p) {
                rec = p.to;
            }
        }
    }

    /**
     * Goes from {@code from} (on top; null: just launched, unknown) to the next screen with
     * untried controls by replaying its path, when that path passes through {@code from};
     * otherwise a new launch does. Writes {@code D} and exits when nothing is left.
     */
    private Rec travel(Rec from) {
        Rec target = pickTarget();
        if (target == null) {
            done();
        }
        String suffix;
        if (from == null || from.depth == 0) {
            suffix = target.path;
        } else if (target.path.startsWith(from.path + SEP)) {
            suffix = target.path.substring(from.path.length() + SEP.length());
        } else {
            throw new Restart();
        }
        emit("A", target.id);
        mAttempts.merge(target.id, 1, Integer::sum);
        if (!suffix.isEmpty()) {
            replayPath(suffix.equals(target.path) ? "" : from.path, suffix);
        }
        Screen now = scan();
        if (now == null) {
            throw new Restart();
        }
        if (now.id.equals(target.id)) {
            emit("V", target.id);
            mAttempts.merge(target.id, -1, Integer::sum);
            target.root = now.root;
            return target;
        }
        // The path led to another screen this time (the app is not deterministic): go on
        // from there, a known screen or a new one at the target's place.
        return arrive(now, target.depth, target.parent, target.path);
    }

    private boolean hasPending(Rec rec) {
        for (String key : rec.controls) {
            if (!mTapped.contains(key)) {
                return true;
            }
        }
        return false;
    }

    private static void done() {
        emit("D");
        System.exit(0);
    }

    /**
     * Tries every untried control of {@code rec}, which is on top, and of the variants its
     * window changes into on the way; returns the screen it ends on, done.
     */
    private Rec explore(Rec rec) {
        Rec cur = rec;
        // The path to cur as it is now: its recorded path, then the scrolls done on it.
        Rec at = null;
        String here = "";
        while (true) {
            checkDeadline();
            Screen s = scan();
            if (s == null || !s.id.equals(cur.id)) {
                throw new Restart();
            }
            cur.root = s.root;
            if (at != cur) {
                at = cur;
                here = cur.path;
            }
            boolean scrolled = here.length() != cur.path.length();
            sScreen = cur.id;
            sPath = here;
            // Untried controls in tree order, those never tried on another screen of this
            // window first; ones that crashed elsewhere in this window are skipped.
            Screen.Control c = null;
            Screen.Control seen = null;
            for (Screen.Control k : s.controls) {
                if (cur.controls.add(k.key)) {
                    emit("C", cur.id, k.key, k.desc, scrolled ? "scrolled" : "-");
                    if (scrolled) {
                        mScrolled.add(k.key);
                    }
                }
                if (c != null || mTapped.contains(k.key)) {
                    continue;
                }
                String g = generic(k.key);
                if (mCrashed.contains(g)) {
                    mTapped.add(k.key);
                    emit("R", cur.id, k.key, "skipped", "-");
                } else if (!mTappedGeneric.contains(g)) {
                    c = k;
                } else if (seen == null) {
                    seen = k;
                }
            }
            if (c == null) {
                c = seen;
            }
            if (c == null) {
                c = dig(cur, s);
            }
            if (c == null) {
                // Controls seen here before but not now are given up.
                for (String key : cur.controls) {
                    if (mTapped.add(key)) {
                        emit("R", cur.id, key, "missing", "-");
                    }
                }
                return cur;
            }
            mTapped.add(c.key);
            mTappedGeneric.add(generic(c.key));
            String step = step(c);
            boolean fling = c.action.startsWith("fling:");
            if (fling) {
                mFlings.merge(c.key, 1, Integer::sum);
            }
            emit("T", cur.id, step);
            perform(step);
            String busy = waitIdle() ? "-" : "busy";
            Screen after = scan();
            if (after == null) {
                emit("R", cur.id, c.key, "finished", busy);
                throw new Restart();
            }
            String path = here.isEmpty() ? step : here + SEP + step;
            if (after.id.equals(cur.id)) {
                emit("R", cur.id, c.key, "same", busy);
                // A scroll that brought new controls into view is part of the way to them.
                if (c.action.indexOf(':') > 0 && revealed(cur, after)) {
                    here = path;
                    if (fling && mFlings.get(c.key) < MAX_FLINGS) {
                        mTapped.remove(c.key); // another page
                    }
                }
                continue;
            }
            Rec known = mScreens.get(after.id);
            if (after.root == s.root) {
                // The same window changed: go on with what it is now.
                emit("R", cur.id, c.key, "changed " + after.id, busy);
                cur = arrive(after, cur.depth + 1, cur.parent, path);
                continue;
            }
            Rec below = ancestorOf(cur, after.root);
            if (below != null) {
                // Closed back to a window below (a dialog's button): go on there.
                emit("R", cur.id, c.key, "closed " + after.id, busy);
                throw new Popped(below, arrive(after, cur.depth + 1, below.parent, path));
            }
            if (known == null && cur.depth < MAX_DEPTH) {
                emit("R", cur.id, c.key, "new " + after.id, busy);
                Rec child = register(after, cur.depth + 1, cur.id, path);
                child.root = after.root;
                try {
                    explore(child);
                    cur = goBack(cur);
                } catch (Popped p) {
                    if (p.window.root != cur.root) {
                        throw p;
                    }
                    cur = p.to;
                }
                continue;
            }
            emit("R", cur.id, c.key, (known == null ? "deep " : "known ") + after.id, busy);
            cur = goBack(cur);
        }
    }

    /** Whether {@code after} shows controls {@code rec} has not had. */
    private static boolean revealed(Rec rec, Screen after) {
        for (Screen.Control k : after.controls) {
            if (!rec.controls.contains(k.key)) {
                return true;
            }
        }
        return false;
    }

    /**
     * A fling of {@code s} with flings left when {@code rec} has untried controls, none in
     * view, that a scroll brought into view before; else null.
     */
    private Screen.Control dig(Rec rec, Screen s) {
        boolean hidden = false;
        for (String key : rec.controls) {
            if (!mTapped.contains(key) && mScrolled.contains(key)) {
                hidden = true;
                break;
            }
        }
        if (!hidden) {
            return null;
        }
        for (Screen.Control k : s.controls) {
            if (k.action.startsWith("fling:") && mFlings.getOrDefault(k.key, 0) < MAX_FLINGS) {
                return k;
            }
        }
        return null;
    }

    /**
     * The screen for {@code s}, on top now: known, else registered with this place (null
     * past the depth limit, which ends this launch).
     */
    private Rec arrive(Screen s, int depth, String parent, String path) {
        Rec r = mScreens.get(s.id);
        if (r == null) {
            if (depth > MAX_DEPTH) {
                throw new Restart();
            }
            r = register(s, depth, parent, path);
        }
        r.root = s.root;
        return r;
    }

    /** The nearest ancestor of {@code rec} shown in {@code root} in this process, or null. */
    private Rec ancestorOf(Rec rec, ViewRoot root) {
        for (String a = rec.parent; a != null; a = mScreens.get(a).parent) {
            Rec r = mScreens.get(a);
            if (r.root == root) {
                return r;
            }
        }
        return null;
    }

    /**
     * Presses Back (twice at most) to get from the window above {@code to} back to it;
     * returns the screen that window shows then. When a window further down comes up
     * instead, that is {@link Popped}; when none of them does, a new launch.
     */
    private Rec goBack(Rec to) {
        for (int i = 0; i < 2; i++) {
            emit("K", sScreen);
            perform(BACK);
            waitIdle();
            Screen s = scan();
            if (s == null) {
                throw new Restart();
            }
            if (s.root == to.root) {
                sScreen = s.id;
                sPath = to.path;
                return s.id.equals(to.id) ? to
                        : arrive(s, to.depth, to.parent, to.path);
            }
            Rec below = ancestorOf(to, s.root);
            if (below != null) {
                throw new Popped(below, arrive(s, below.depth, below.parent, below.path));
            }
        }
        throw new Restart();
    }

    /** The shallowest screen with untried controls and replays left, first found first. */
    private Rec pickTarget() {
        // Windows (Activity, dialog, popup) with the fewest controls tried come first, so a
        // new Activity is explored before yet another variant of one well known.
        HashMap<String, Integer> tried = new HashMap<>();
        for (String key : mTapped) {
            tried.merge(window(key), 1, Integer::sum);
        }
        Rec best = null;
        int bestTried = 0;
        for (Rec r : mScreens.values()) {
            if (mAttempts.getOrDefault(r.id, 0) >= MAX_ATTEMPTS || !hasPending(r)) {
                continue;
            }
            int t = tried.getOrDefault(window(r.id), 0);
            if (best == null || t < bestTried || t == bestTried && r.depth < best.depth) {
                best = r;
                bestTried = t;
            }
        }
        return best;
    }

    /** A screen's or control key's window: the screen id without its hash. */
    private static String window(String id) {
        return id.substring(0, id.indexOf(':'));
    }

    /** A control key without the screen hash: the same control on any screen of its window. */
    private static String generic(String key) {
        int colon = key.indexOf(':');
        return key.substring(0, colon) + key.substring(key.indexOf('/', colon));
    }

    private Rec register(Screen s, int depth, String parent, String path) {
        Rec r = new Rec(s.id, depth, parent, path);
        mScreens.put(s.id, r);
        emit("S", s.id, Integer.toString(depth), parent == null ? "-" : parent,
                path.isEmpty() ? "-" : path);
        for (Screen.Control k : s.controls) {
            if (r.controls.add(k.key)) {
                emit("C", r.id, k.key, k.desc, "-");
            }
        }
        return r;
    }

    /** Replays {@code path}'s steps from the screen whose recorded path is {@code base}. */
    private void replayPath(String base, String path) {
        String done = base;
        for (String step : path.split(SEP)) {
            sPath = done;
            waitIdle();
            Screen s = scan();
            Rec known = s == null ? null : mScreens.get(s.id);
            if (known != null) {
                known.root = s.root;
            }
            String[] f = step.split("\\|", -1);
            Screen.Control c = s == null ? null : s.find(f[5]);
            // The control where it is now, else where it was.
            String live = c != null ? step(c) : step;
            emit("P", s == null ? "-" : s.id, live);
            perform(live);
            done = done.isEmpty() ? step : done + SEP + step;
        }
        waitIdle();
    }

    private void replayOnly() throws IOException {
        String trail = Files.readString(Path.of(REPLAY), StandardCharsets.UTF_8).trim();
        if (!trail.isEmpty() && !trail.equals("-")) {
            replayPath("", trail);
        }
        emit("D");
        System.exit(0);
    }

    private void load() throws IOException {
        Path p = Path.of(EVENTS);
        if (!Files.exists(p)) {
            return;
        }
        for (String line : Files.readAllLines(p, StandardCharsets.UTF_8)) {
            String[] f = line.split("\t", -1);
            switch (f[0]) {
                case "L" -> mLaunches++;
                case "S" -> mScreens.put(f[1], new Rec(f[1], Integer.parseInt(f[2]),
                        f[3].equals("-") ? null : f[3], f[4].equals("-") ? "" : f[4]));
                case "C" -> {
                    Rec r = mScreens.get(f[1]);
                    if (r != null) {
                        r.controls.add(f[2]);
                    }
                    if (f.length > 4 && f[4].equals("scrolled")) {
                        mScrolled.add(f[2]);
                    }
                }
                case "T" -> {
                    String key = f[2].split("\\|", -1)[5];
                    mTapped.add(key);
                    mTappedGeneric.add(generic(key));
                }
                case "R" -> {
                    if (f[3].equals("missing") || f[3].equals("skipped")) {
                        mTapped.add(f[2]);
                    }
                }
                case "X" -> {
                    // The control whose tap crashed: the trail's last step.
                    String[] steps = f[f.length - 1].split(SEP);
                    String[] last = steps[steps.length - 1].split("\\|", -1);
                    if (last.length > 5 && !last[5].equals("-")) {
                        mCrashed.add(generic(last[5]));
                    }
                }
                case "A" -> mAttempts.merge(f[1], 1, Integer::sum);
                case "V" -> mAttempts.merge(f[1], -1, Integer::sum);
                default -> {
                }
            }
        }
    }

    private void checkDeadline() {
        if (System.currentTimeMillis() > DEADLINE) {
            emit("Q");
            System.exit(0);
        }
    }

    private void restart() {
        System.exit(pickTarget() == null ? doneExit() : EXIT_RESTART);
    }

    private static int doneExit() {
        emit("D");
        return 0;
    }

    private static String step(Screen.Control c) {
        return c.action + "|" + c.x + "|" + c.y + "|" + c.screenX + "|" + c.screenY + "|"
                + c.key + "|" + c.desc;
    }

    private static Screen scan() {
        return Actions.onMain(new Callable<Screen>() {
            @Override
            public Screen call() {
                return Screen.scan();
            }
        });
    }

    private static boolean waitIdle() {
        return Actions.waitIdle();
    }

    /** Performs a step (see {@link Actions#perform}), as the trail's next step. */
    private static void perform(String step) {
        synchronized (sTrail) {
            sTrail.add(step);
        }
        Actions.perform(step);
    }

    /** Whether the app is going down after a crash or hang this process recorded. */
    static boolean ending() {
        return sCrashed;
    }

    /** The main thread ran nothing for {@code ms}: records a hang and ends the process. */
    static void hung(long ms, StackTraceElement[] stack) {
        synchronized (Explorer.class) {
            if (sCrashed) {
                return;
            }
            sCrashed = true;
        }
        record("hang", "main thread busy for " + ms + " ms", stack, "-");
        System.exit(EXIT_HANG);
    }

    // ---- events file ----

    /** Text for one field: no tabs or line breaks; {@code step}: no step separators either. */
    static String clean(String s, boolean step) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0, n = s.length(); i < n; i++) {
            char c = s.charAt(i);
            sb.append(c == '\t' || c == '\n' || c == '\r' || step && (c == '|' || c == '>')
                    ? ' ' : c);
        }
        return sb.toString();
    }

    private static synchronized void emit(String... fields) {
        StringBuilder sb = new StringBuilder(128);
        for (int i = 0; i < fields.length; i++) {
            if (i > 0) {
                sb.append('\t');
            }
            sb.append(clean(fields[i], false));
        }
        sb.append('\n');
        try {
            if (sOut == null) {
                sOut = new FileOutputStream(EVENTS, true);
            }
            sOut.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            sOut.flush();
        } catch (IOException e) {
            Log.w(TAG, "Cannot write " + EVENTS + ": " + e);
        }
    }
}
