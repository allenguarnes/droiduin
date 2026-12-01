package com.example.ndk;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.MutableCallSite;

/**
 * HotSpot's deoptimization traps while the app has a SIGILL handler of its own (natives in
 * libndktest.so): two threads run a compiled loop that inlines a {@link MutableCallSite}'s
 * target and makes a call that is never inlined (megamorphic), while this thread retargets
 * the site every millisecond for a second, and on until a trap is seen (up to 30 s: under
 * load the loop's compilation can come after the first second); each retarget deoptimizes the loop where it runs,
 * and a thread that returns into it hits HotSpot's trap instruction. Hundreds a second on
 * JDK 25. They all belong to the JVM: the app's handler must see none.
 */
final class JitTraps {
    private JitTraps() {}

    /** Installs (or removes) the app's SIGILL handler and a counter in front of the kernel's. */
    static native void watch(boolean on);

    /** Deoptimization traps the app's handler saw (app), else that reached the process. */
    static native int count(boolean app);

    interface Step {
        int step(int x);
    }

    static final MutableCallSite SITE =
            new MutableCallSite(MethodType.methodType(int.class, int.class));
    static final MethodHandle TARGET = SITE.dynamicInvoker();
    static final Step[] STEPS = {
        new Step() { public int step(int x) { return x * 3; } },
        new Step() { public int step(int x) { return x ^ 5; } },
        new Step() { public int step(int x) { return x + 7; } },
    };
    static volatile int sink;
    static volatile boolean running;

    static int one(int x) {
        return x + 1;
    }

    static int two(int x) {
        return x + 2;
    }

    static int spin(int n) throws Throwable {
        int s = 0;
        for (int i = 0; i < n; i++) {
            s += (int) TARGET.invokeExact(i);
            s += STEPS[i % 3].step(s);
        }
        return s;
    }

    /** "seen=<any trap reached the process> app=<traps the app's handler saw>". */
    static String run() throws Exception {
        MethodType type = MethodType.methodType(int.class, int.class);
        MethodHandle one = MethodHandles.lookup().findStatic(JitTraps.class, "one", type);
        MethodHandle two = MethodHandles.lookup().findStatic(JitTraps.class, "two", type);
        SITE.setTarget(one);
        watch(true);
        running = true;
        Thread[] threads = new Thread[2];
        for (int t = 0; t < threads.length; t++) {
            threads[t] = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        while (running) {
                            sink = spin(1000);
                        }
                    } catch (Throwable e) {
                        throw new RuntimeException(e);
                    }
                }
            });
            threads[t].start();
        }
        long start = System.nanoTime();
        for (int k = 0; ; k++) {
            long t = System.nanoTime() - start;
            if (t > 30_000_000_000L || t > 1_000_000_000L && count(false) > 0) {
                break;
            }
            SITE.setTarget((k & 1) == 0 ? two : one);
            Thread.sleep(1);
        }
        running = false;
        for (Thread t : threads) {
            t.join();
        }
        watch(false);
        return "seen=" + (count(false) > 0) + " app=" + count(true);
    }
}
