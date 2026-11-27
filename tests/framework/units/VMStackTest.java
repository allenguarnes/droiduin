import dalvik.system.VMStack;

/**
 * dalvik.system.VMStack answers as ART's: getStackClass2 is the caller's caller's caller
 * (Flogger's caller finder checks exactly that before naming loggers, Google Calculator's
 * static loggers among them), getStackClass1 and getCallingClassLoader the caller's caller.
 */
public class VMStackTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    /** Calls VMStack from a method of its own, as Flogger's Platform does. */
    static class Probe {
        static Class<?> stack2() {
            return VMStack.getStackClass2();
        }

        static Class<?> stack1() {
            return VMStack.getStackClass1();
        }

        static ClassLoader loader() {
            return VMStack.getCallingClassLoader();
        }
    }

    /** The caller of the probes. */
    static class Middle {
        static Class<?> stack2() {
            return Probe.stack2();
        }

        static Class<?> stack1() {
            return Probe.stack1();
        }
    }

    public static void main(String[] args) throws Exception {
        // Probe.stack2 (caller), Middle.stack2 (caller's caller), main (caller's caller's).
        check(Middle.stack2() == VMStackTest.class, "stack2: " + Middle.stack2());
        // Probe.stack1 (caller), Middle.stack1 (caller's caller).
        check(Middle.stack1() == Middle.class, "stack1: " + Middle.stack1());
        check(Probe.stack1() == VMStackTest.class, "stack1 direct");
        check(Probe.loader() == VMStackTest.class.getClassLoader(), "calling loader");
        // Reflection frames are skipped.
        check(Middle.class.getDeclaredMethod("stack2").invoke(null) == VMStackTest.class,
                "through reflection");
        StackTraceElement[] four = new StackTraceElement[64];
        int n = VMStack.fillStackTraceElements(Thread.currentThread(), four);
        check(n > 0 && n < 64 && four[n] == null, "fill: " + n);
        check(VMStack.getThreadStackTrace(Thread.currentThread()).length > 0, "trace");
        Thread done = new Thread(() -> { });
        done.start();
        done.join();
        check(VMStack.getThreadStackTrace(done) == null, "exited thread");
        System.out.println("ok VMStackTest");
    }
}
