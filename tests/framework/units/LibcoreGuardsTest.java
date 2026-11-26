import dalvik.system.BlockGuard;
import dalvik.system.CloseGuard;

/** libcore's CloseGuard and BlockGuard, as libraries bundling Conscrypt call them. */
public class LibcoreGuardsTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    public static void main(String[] args) throws Exception {
        String[] reported = new String[1];
        CloseGuard.setReporter((message, site) -> reported[0] = site.getMessage());
        CloseGuard off = CloseGuard.get();
        off.open("close");
        off.warnIfOpen();
        check(!CloseGuard.isEnabled() && reported[0] == null, "disabled by default");
        CloseGuard.setEnabled(true);
        CloseGuard leaked = CloseGuard.get();
        leaked.open("release");
        leaked.warnIfOpen();
        check(reported[0] != null && reported[0].contains("'release'"), "leak reported: " + reported[0]);
        reported[0] = null;
        CloseGuard closed = CloseGuard.get();
        closed.open("close");
        closed.close();
        closed.warnIfOpen();
        check(reported[0] == null, "closed not reported");
        CloseGuard.setEnabled(false);

        check(BlockGuard.getThreadPolicy() == BlockGuard.LAX_POLICY, "lax by default");
        BlockGuard.getThreadPolicy().onNetwork();
        int[] network = new int[1];
        BlockGuard.Policy counting = new BlockGuard.Policy() {
            public void onWriteToDisk() {}
            public void onReadFromDisk() {}
            public void onNetwork() { network[0]++; }
            public void onUnbufferedIO() {}
            public int getPolicyMask() { return 4; }
        };
        BlockGuard.setThreadPolicy(counting);
        BlockGuard.getThreadPolicy().onNetwork();
        Thread other = new Thread(() -> BlockGuard.getThreadPolicy().onNetwork());
        other.start();
        other.join();
        check(network[0] == 1, "per-thread policy: " + network[0]);
        System.out.println("ok: LibcoreGuardsTest");
    }
}
