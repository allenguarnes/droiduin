package droiduin.explore;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.WindowManagerGlobal;

import droiduin.view.Frames;
import droiduin.view.ViewRoot;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.concurrent.Callable;

/**
 * The {@link Explorer}'s hands on the app, from its own thread: work run on the main thread,
 * input delivered like real input, and waiting until the app is idle.
 *
 * <p>Taps are DOWN/UP touch events through {@link ViewRoot#dispatchTouch} of the topmost
 * touchable window (the entry the Wayland input path uses), and so are flings (DOWN, MOVEs,
 * UP); a wheel is one {@code ACTION_SCROLL} from the mouse through {@link
 * ViewRoot#dispatchGenericMotion}, as {@code droiduin.display.Input} delivers it. Back and
 * typed text are key events to the window keys go to ({@code WindowManagerGlobal.keyTarget}).
 *
 * <p>Idle means: no main-thread message due within {@link #SOON_MS}, no frame scheduled and
 * no input, animation or traversal callback due, and the app's other threads not computing
 * either (under {@link #BACKGROUND_SHARE} of one core between polls, by their CPU time),
 * throughout {@link #QUIET_MS} ({@link #LAUNCH_QUIET_MS} after launch; polled every
 * {@link #POLL_MS}): an app that loads its data on worker threads is not tapped before it
 * shows it, which no person could do (Fossify Notes reads its notes from Room at launch and
 * sets its pager adapter afterwards); at most
 * {@code droiduin.explore_wait_ms} (default 2000), after which the step counts as busy, or
 * {@link #BUSY_WAIT_MS} while the app keeps being busy.
 */
final class Actions {
    private static final long WAIT_MS = Long.getLong("droiduin.explore_wait_ms", 2000);
    /** The main thread not running a posted action for this long is a hang. */
    private static final long HANG_MS = 10_000;
    private static final long POLL_MS = 3;
    /**
     * A message due this soon still counts as busy: the clicks of list items and the like
     * run from messages posted with a delay (AbsListView: the pressed-state duration).
     */
    private static final long SOON_MS = 200;
    /**
     * How long the app must stay idle after a step: work the step started on other threads
     * waits on I/O between bursts (a database written at first use).
     */
    private static final long QUIET_MS = 50;
    /**
     * How long it must stay idle after launch, before the first step: apps load their data
     * then, and no person taps the first frame.
     */
    static final long LAUNCH_QUIET_MS = 500;
    /** Background threads using more than this share of a core count as busy. */
    private static final double BACKGROUND_SHARE = 0.3;
    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();
    /**
     * The wait cap after {@link #BUSY_STREAK} busy waits in a row: an app that never idles
     * (a ticking clock, an endless animation) costs this per step instead of the full wait.
     */
    private static final long BUSY_WAIT_MS = 300;
    private static final int BUSY_STREAK = 2;
    /** How long the explorer lets a crashing app's handler end the process. */
    private static final long CRASH_EXIT_MS = 3000;
    /** A fling: this many moves this far apart, an 80 ms swipe. */
    private static final int FLING_MOVES = 8;
    private static final long FLING_MOVE_MS = 10;

    private static Handler sMain;
    private static Thread sMainThread;
    private static int sBusy;

    private Actions() {}

    /** Called on the main thread before any other method. */
    static void init(Looper main) {
        sMain = new Handler(main);
        sMainThread = Thread.currentThread();
    }

    /**
     * Performs a step ({@code action|x|y|...}, see {@link Explorer}): {@code tap},
     * {@code long} (held past the long-press timeout), {@code edit} (a tap, then {@code "1"}
     * typed), {@code back}, {@code fling:dx:dy} (a swipe from {@code x, y} by {@code dx, dy}
     * px) or {@code wheel:dx:dy} (detents at {@code x, y}; positive: right, down).
     */
    static void perform(String step) {
        String[] f = step.split("\\|", -1);
        String action = f[0];
        if (action.equals("back")) {
            key(KeyEvent.KEYCODE_BACK, 0);
            return;
        }
        float x = Integer.parseInt(f[1]);
        float y = Integer.parseInt(f[2]);
        long down = SystemClock.uptimeMillis();
        String[] scroll = action.split(":");
        if (scroll.length == 3) {
            int dx = Integer.parseInt(scroll[1]);
            int dy = Integer.parseInt(scroll[2]);
            if (scroll[0].equals("wheel")) {
                wheel(x, y, dx, dy);
                return;
            }
            touch(MotionEvent.ACTION_DOWN, down, x, y);
            for (int i = 1; i <= FLING_MOVES; i++) {
                sleep(FLING_MOVE_MS);
                touch(MotionEvent.ACTION_MOVE, down, x + dx * i / FLING_MOVES,
                        y + dy * i / FLING_MOVES);
            }
            touch(MotionEvent.ACTION_UP, down, x + dx, y + dy);
            return;
        }
        touch(MotionEvent.ACTION_DOWN, down, x, y);
        if (action.equals("long")) {
            sleep(ViewConfiguration.getLongPressTimeout() + 100);
        }
        touch(MotionEvent.ACTION_UP, down, x, y);
        if (action.equals("edit")) {
            waitIdle();
            key(KeyEvent.KEYCODE_1, '1');
        }
    }

    private static void touch(final int action, final long down, final float x, final float y) {
        onMain(new Callable<Void>() {
            @Override
            public Void call() {
                ViewRoot root = WindowManagerGlobal.getInstance().topTouchable();
                if (root == null) {
                    return null;
                }
                MotionEvent ev = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x,
                        y, 0);
                ev.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                try {
                    root.dispatchTouch(ev);
                } finally {
                    ev.recycle();
                }
                return null;
            }
        });
    }

    private static void wheel(final float x, final float y, final int dx, final int dy) {
        onMain(new Callable<Void>() {
            @Override
            public Void call() {
                ViewRoot root = WindowManagerGlobal.getInstance().topTouchable();
                if (root == null) {
                    return null;
                }
                MotionEvent.PointerProperties p = new MotionEvent.PointerProperties();
                p.toolType = MotionEvent.TOOL_TYPE_MOUSE;
                MotionEvent.PointerCoords c = new MotionEvent.PointerCoords();
                c.x = x;
                c.y = y;
                c.setAxisValue(MotionEvent.AXIS_HSCROLL, dx);
                c.setAxisValue(MotionEvent.AXIS_VSCROLL, -dy);
                long now = SystemClock.uptimeMillis();
                MotionEvent ev = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1,
                        new MotionEvent.PointerProperties[] {p},
                        new MotionEvent.PointerCoords[] {c}, 0, 0, 1f, 1f, 0, 0,
                        InputDevice.SOURCE_MOUSE, 0);
                try {
                    root.dispatchGenericMotion(ev);
                } finally {
                    ev.recycle();
                }
                return null;
            }
        });
    }

    private static void key(final int code, final int unicode) {
        onMain(new Callable<Void>() {
            @Override
            public Void call() {
                WindowManagerGlobal wm = WindowManagerGlobal.getInstance();
                ViewRoot top = wm.topTouchable();
                if (top == null) {
                    return null;
                }
                ViewRoot root = wm.keyTarget(top);
                long now = SystemClock.uptimeMillis();
                for (int action : new int[] {KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) {
                    KeyEvent ev = new KeyEvent(now, SystemClock.uptimeMillis(), action, code, 0,
                            0, 0, 0, 0, InputDevice.SOURCE_KEYBOARD);
                    if (unicode != 0) {
                        ev.setUnicodeChar(unicode);
                    }
                    root.dispatchKey(ev);
                }
                return null;
            }
        });
    }

    /** Waits until the app is idle; false if it was still busy after the wait cap. */
    static boolean waitIdle() {
        return waitIdle(QUIET_MS);
    }

    /**
     * Waits until the app has been idle for {@code quietMs}; false if it was still busy after
     * the wait cap.
     */
    static boolean waitIdle(long quietMs) {
        final long end = SystemClock.uptimeMillis()
                + (sBusy >= BUSY_STREAK ? BUSY_WAIT_MS : WAIT_MS);
        Callable<Boolean> idle = new Callable<Boolean>() {
            @Override
            public Boolean call() {
                return Looper.myQueue().nextDue() > SystemClock.uptimeMillis() + SOON_MS
                        && Frames.current().isIdle();
            }
        };
        long quietSince = -1;
        long cpu = otherThreadsCpuNanos();
        long at = System.nanoTime();
        while (true) {
            boolean mainIdle = onMain(idle);
            long cpuNow = otherThreadsCpuNanos();
            long now = System.nanoTime();
            boolean backgroundIdle = cpuNow - cpu < (now - at) * BACKGROUND_SHARE;
            cpu = cpuNow;
            at = now;
            if (mainIdle && backgroundIdle) {
                long t = SystemClock.uptimeMillis();
                if (quietSince < 0) {
                    quietSince = t;
                } else if (t - quietSince >= quietMs) {
                    sBusy = 0;
                    return true;
                }
            } else {
                quietSince = -1;
            }
            if (SystemClock.uptimeMillis() >= end) {
                sBusy++;
                return false;
            }
            sleep(POLL_MS);
        }
    }

    /**
     * The CPU time of every live thread but the explorer's, in ns (the JVM's compiler and GC
     * threads are not among them). A thread that ended drops out, so the sum can go down.
     */
    private static long otherThreadsCpuNanos() {
        long self = Thread.currentThread().threadId();
        long sum = 0;
        for (long id : THREADS.getAllThreadIds()) {
            if (id != self) {
                long t = THREADS.getThreadCpuTime(id);
                if (t > 0) {
                    sum += t;
                }
            }
        }
        return sum;
    }

    /**
     * Runs {@code action} on the main thread and returns its result. An exception it throws
     * is the app's to handle, as with real input: it propagates on the main thread. A main
     * thread that does not get to it within {@link #HANG_MS} is a hang; one that has ended
     * (the last Activity finished) ends the process for a new launch.
     */
    static <T> T onMain(final Callable<T> action) {
        final Object[] result = new Object[1];
        final boolean[] done = new boolean[1];
        Runnable r = new Runnable() {
            @Override
            public void run() {
                try {
                    result[0] = action.call();
                } catch (RuntimeException | Error e) {
                    throw e;
                } catch (Exception e) {
                    throw new RuntimeException(e);
                } finally {
                    synchronized (done) {
                        done[0] = true;
                        done.notifyAll();
                    }
                }
            }
        };
        if (!sMain.post(r)) {
            System.exit(Explorer.EXIT_RESTART); // the main loop has quit
        }
        final long end = SystemClock.uptimeMillis() + HANG_MS;
        synchronized (done) {
            while (!done[0] && !Explorer.ending()) {
                long left = end - SystemClock.uptimeMillis();
                if (left <= 0) {
                    break;
                }
                if (!sMainThread.isAlive()) {
                    System.exit(Explorer.EXIT_RESTART);
                }
                try {
                    done.wait(Math.min(left, 100));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        if (Explorer.ending()) {
            // The app is going down; let its handler end the process, else end it here.
            sleep(CRASH_EXIT_MS);
            System.exit(10);
        }
        if (!done[0]) {
            Explorer.hung(HANG_MS, sMainThread.getStackTrace());
        }
        @SuppressWarnings("unchecked")
        T t = (T) result[0];
        return t;
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
