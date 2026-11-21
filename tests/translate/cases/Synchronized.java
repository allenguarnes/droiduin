// monitor-enter/monitor-exit and ACC_SYNCHRONIZED: nested monitors, locks
// released on exceptions, Thread.holdsLock, wait/notify misuse, and two
// threads joined deterministically.
public class Synchronized {
    private int count;
    private static int staticCount;
    private final Object lock = new Object();

    synchronized void inc() { count++; }
    static synchronized void sinc() { staticCount++; }

    synchronized int reentrant(int n) { return n == 0 ? (Thread.holdsLock(this) ? 1 : 0) : reentrant(n - 1) + 1; }

    void blockInc() {
        synchronized (lock) {
            synchronized (this) {
                count++;
            }
        }
    }

    String throwing() {
        try {
            synchronized (lock) {
                if (count >= 0) throw new IllegalStateException();
            }
        } catch (IllegalStateException e) {
            return "released " + !Thread.holdsLock(lock);
        }
        return "no throw";
    }

    synchronized String syncThrow() {
        throw new UnsupportedOperationException();
    }

    // Returning from inside a synchronized block must still release it.
    int returnInside(int x) {
        synchronized (lock) {
            if (x > 0) return x * 2;
        }
        return -1;
    }

    public static void main(String[] args) throws InterruptedException {
        final Synchronized s = new Synchronized();
        Thread[] ts = new Thread[4];
        for (int t = 0; t < ts.length; t++) {
            ts[t] = new Thread(new Runnable() {
                public void run() {
                    for (int i = 0; i < 10000; i++) {
                        s.inc();
                        s.blockInc();
                        sinc();
                    }
                }
            });
            ts[t].start();
        }
        for (Thread t : ts) t.join();
        System.out.println("count " + s.count + " static " + staticCount);
        System.out.println("reentrant " + s.reentrant(5) + " holds " + Thread.holdsLock(s));
        System.out.println(s.throwing());
        try {
            s.syncThrow();
        } catch (UnsupportedOperationException e) {
            System.out.println("sync method threw, holds " + Thread.holdsLock(s));
        }
        System.out.println(s.returnInside(4) + " " + s.returnInside(0) + " " + Thread.holdsLock(s.lock));
        try {
            s.lock.notify();
        } catch (IllegalMonitorStateException e) {
            System.out.println("notify: " + e.getClass().getName());
        }
        synchronized (s.lock) {
            s.lock.notifyAll();
            s.lock.wait(1);
            System.out.println("wait ok " + Thread.holdsLock(s.lock));
        }
        // Synchronizing on a class literal and on a string.
        synchronized (Synchronized.class) {
            System.out.println("class lock " + Thread.holdsLock(Synchronized.class));
        }
        // Producer/consumer handoff with wait/notify, joined deterministically.
        final int[] box = {0};
        final StringBuilder got = new StringBuilder();
        Thread consumer = new Thread(new Runnable() {
            public void run() {
                synchronized (box) {
                    for (int i = 0; i < 3; i++) {
                        while (box[0] == 0) {
                            try { box.wait(); } catch (InterruptedException e) { return; }
                        }
                        got.append(box[0]).append(' ');
                        box[0] = 0;
                        box.notifyAll();
                    }
                }
            }
        });
        consumer.start();
        for (int v = 1; v <= 3; v++) {
            synchronized (box) {
                while (box[0] != 0) box.wait();
                box[0] = v * 11;
                box.notifyAll();
            }
        }
        consumer.join();
        System.out.println("consumed " + got.toString().trim());
    }
}
