package android.os;

/**
 * App-requested profiling (heap dumps, traces). There is no profiling service here:
 * {@code Context.getSystemService(PROFILING_SERVICE)} is null, and an instance behaves as
 * AOSP's when the service is unavailable: a request fails with {@link
 * ProfilingResult#ERROR_UNKNOWN}, triggers are never run, no result ever arrives.
 */
public final class ProfilingManager {
    public static final int PROFILING_TYPE_HEAP_PROFILE = 2;
    public static final int PROFILING_TYPE_JAVA_HEAP_DUMP = 1;
    public static final int PROFILING_TYPE_STACK_SAMPLING = 3;
    public static final int PROFILING_TYPE_SYSTEM_TRACE = 4;

    ProfilingManager() {
    }

    public void addProfilingTriggers(java.util.List<android.os.ProfilingTrigger> triggers) {
        java.util.Objects.requireNonNull(triggers);
    }

    public void clearProfilingTriggers() {
    }

    public void registerForAllProfilingResults(java.util.concurrent.Executor executor, java.util.function.Consumer<android.os.ProfilingResult> listener) {
        java.util.Objects.requireNonNull(executor);
        java.util.Objects.requireNonNull(listener);
    }

    public void removeProfilingTriggersByType(int[] triggers) {
    }

    public void requestProfiling(int profilingType, android.os.Bundle parameters, String tag, android.os.CancellationSignal cancellationSignal, java.util.concurrent.Executor executor, java.util.function.Consumer<android.os.ProfilingResult> listener) {
        if (executor == null || listener == null) {
            throw new IllegalArgumentException("Executor and listener must both be non-null.");
        }
        executor.execute(() -> listener.accept(new ProfilingResult(ProfilingResult.ERROR_UNKNOWN,
                null, tag, "ProfilingService is not available", ProfilingTrigger.TRIGGER_TYPE_NONE)));
    }

    public void unregisterForAllProfilingResults(java.util.function.Consumer<android.os.ProfilingResult> listener) {
    }
}
