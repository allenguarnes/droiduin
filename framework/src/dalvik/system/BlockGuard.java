package dalvik.system;

/**
 * libcore's hidden per-thread hooks for StrictMode (disk and network access on a thread),
 * for libraries built against it (apps' bundled Conscrypt reports network use here). Every
 * thread starts with {@link #LAX_POLICY}, which allows everything; StrictMode doesn't install
 * a policy here.
 */
public final class BlockGuard {
    /** A thread's checks; each call is the thread about to do that kind of access. */
    public interface Policy {
        void onWriteToDisk();

        void onReadFromDisk();

        void onNetwork();

        void onUnbufferedIO();

        default void onExplicitGc() {}

        int getPolicyMask();
    }

    /** Process-wide checks, for leaked closeables and the like. */
    public interface VmPolicy {
        void onPathAccess(String path);
    }

    /** Allows everything. */
    public static final Policy LAX_POLICY = new Policy() {
        @Override public void onWriteToDisk() {}
        @Override public void onReadFromDisk() {}
        @Override public void onNetwork() {}
        @Override public void onUnbufferedIO() {}
        @Override public int getPolicyMask() {
            return 0;
        }
        @Override public String toString() {
            return "LAX_POLICY";
        }
    };

    /** Allows everything. */
    public static final VmPolicy LAX_VM_POLICY = path -> {};

    private static final ThreadLocal<Policy> sThreadPolicy =
            ThreadLocal.withInitial(() -> LAX_POLICY);
    private static volatile VmPolicy sVmPolicy = LAX_VM_POLICY;

    private BlockGuard() {}

    public static Policy getThreadPolicy() {
        return sThreadPolicy.get();
    }

    public static void setThreadPolicy(Policy policy) {
        if (policy == null) {
            throw new NullPointerException("policy == null");
        }
        sThreadPolicy.set(policy);
    }

    public static VmPolicy getVmPolicy() {
        return sVmPolicy;
    }

    public static void setVmPolicy(VmPolicy policy) {
        if (policy == null) {
            throw new NullPointerException("policy == null");
        }
        sVmPolicy = policy;
    }
}
