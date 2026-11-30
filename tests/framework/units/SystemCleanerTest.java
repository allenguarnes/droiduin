import android.system.SystemCleaner;

import java.lang.ref.Cleaner;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** The shared cleaner exists, is the same instance every time, and runs cleaning actions. */
public class SystemCleanerTest {
    public static void main(String[] args) throws Exception {
        Cleaner c = SystemCleaner.cleaner();
        if (c == null || c != SystemCleaner.cleaner()) {
            throw new AssertionError("one shared cleaner");
        }
        CountDownLatch ran = new CountDownLatch(1);
        c.register(new Object(), ran::countDown).clean();
        if (!ran.await(5, TimeUnit.SECONDS)) {
            throw new AssertionError("cleaning action ran");
        }
        System.out.println("ok system cleaner");
    }
}
