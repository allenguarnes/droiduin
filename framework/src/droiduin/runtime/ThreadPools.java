package droiduin.runtime;

import java.util.concurrent.ThreadPoolExecutor;

/**
 * The stand-in for {@code ThreadPoolExecutor.setCorePoolSize}, which the translator redirects
 * app calls to (on {@code ThreadPoolExecutor} and its subclasses). Android's libcore reverts
 * the JDK's check that the core size is at most the maximum (for libraries such as Picasso
 * that set the core size before the maximum); the JDK throws
 * {@code IllegalArgumentException} there. A core size above the maximum raises the maximum to
 * it first, so the pool runs as many threads as Android's would and the call succeeds; the
 * pool then reports that maximum where Android's would keep the smaller one. Overrides of
 * either setter still run.
 */
public final class ThreadPools {
    private ThreadPools() {}

    public static void setCorePoolSize(ThreadPoolExecutor pool, int corePoolSize) {
        if (corePoolSize > pool.getMaximumPoolSize()) {
            pool.setMaximumPoolSize(corePoolSize);
        }
        pool.setCorePoolSize(corePoolSize);
    }
}
