// ThreadPoolExecutor.setCorePoolSize: the translator sends app calls on ThreadPoolExecutor and
// its subclasses (named by their own type, as Picasso's executor is) to
// droiduin.runtime.ThreadPools, which accepts a core size above the maximum as Android's
// libcore does (raising the maximum first) where the JDK throws IllegalArgumentException.
// The expected half runs on the JDK, so it prints Android's outcome when the JDK throws; the
// translated half has the stand-in on its class path and must not throw (it prints "threw"
// if it does). Sizes the JDK accepts, negative sizes and an override's own super call agree
// on both halves.
//@runtime ThreadPools
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public class CorePoolSize {
    static final boolean TRANSLATED = translated();

    static boolean translated() {
        try {
            Class.forName("droiduin.runtime.ThreadPools");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    /** Like Picasso's executor: sets the core size before the maximum. */
    static class Pool extends ThreadPoolExecutor {
        Pool() {
            super(1, 1, 0, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<Runnable>());
        }

        void setThreadCount(int n) {
            setCorePoolSize(n);
            setMaximumPoolSize(n);
        }
    }

    /** Overrides the setter and calls its super implementation. */
    static class Counting extends Pool {
        int calls;

        @Override
        public void setCorePoolSize(int n) {
            calls++;
            super.setCorePoolSize(n);
        }
    }

    static void show(String what, ThreadPoolExecutor p) {
        System.out.println(what + ": core=" + p.getCorePoolSize());
    }

    /** Sets {@code n} through {@code set}; on the JDK half, Android's outcome where it throws. */
    static void attempt(String what, ThreadPoolExecutor p, int n, Runnable set) {
        try {
            set.run();
            show(what, p);
        } catch (IllegalArgumentException e) {
            if (n < 0) {
                System.out.println(what + ": IllegalArgumentException");
            } else if (TRANSLATED) {
                System.out.println(what + ": threw " + e);
            } else {
                System.out.println(what + ": core=" + n);
            }
        }
    }

    public static void main(String[] args) {
        final Pool pool = new Pool();
        attempt("subclass up", pool, 4, () -> pool.setThreadCount(4));
        attempt("subclass down", pool, 2, () -> pool.setThreadCount(2));

        final ThreadPoolExecutor plain = new ThreadPoolExecutor(1, 2, 0, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<Runnable>());
        attempt("plain above max", plain, 3, () -> plain.setCorePoolSize(3));
        attempt("plain negative", plain, -1, () -> plain.setCorePoolSize(-1));

        final Counting counting = new Counting();
        attempt("override", counting, 5, () -> counting.setThreadCount(5));
        System.out.println("override calls=" + counting.calls);

        final ScheduledThreadPoolExecutor scheduled = new ScheduledThreadPoolExecutor(1);
        attempt("scheduled", scheduled, 6, () -> scheduled.setCorePoolSize(6));

        pool.shutdown();
        plain.shutdown();
        counting.shutdown();
        scheduled.shutdown();
    }
}
