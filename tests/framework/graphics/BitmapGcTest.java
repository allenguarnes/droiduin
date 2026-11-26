import android.graphics.Bitmap;
import android.graphics.Color;

import java.io.BufferedReader;
import java.io.FileReader;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;

/**
 * Native bitmap memory and the Java GC: an app that churns bitmaps (here 400 of 4 MB, each
 * filled and dropped, with almost no other Java allocation, so the Java heap alone would never
 * fill) keeps the native pixels of live bitmaps bounded: their growth requests a collection
 * whose Cleaner frees the dropped ones. Prints the peaks of the counted native bytes and RSS
 * and the collections it took, then fails past the bounds. Run with the app VM's GC flags
 * ({@code -Xmx512m -XX:+ExplicitGCInvokesConcurrent}).
 */
public class BitmapGcTest {
    private static final int SIZE = 1000;
    private static final int COUNT = 400;
    private static final long MB = 1 << 20;

    public static void main(String[] args) throws Exception {
        long rss0 = rssKb() / 1024;
        long gcs0 = collections();
        long maxNative = 0;
        long maxRss = 0;
        Bitmap keep = null;
        for (int i = 0; i < COUNT; i++) {
            Bitmap b = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
            b.eraseColor(Color.RED); // touches every page
            keep = b;
            maxNative = Math.max(maxNative, Bitmap.nativeBytes());
            if (i % 20 == 0) {
                maxRss = Math.max(maxRss, rssKb() / 1024);
            }
        }
        long gcs = collections() - gcs0;
        long churned = (long) COUNT * SIZE * SIZE * 4 / MB;
        System.out.println("bitmap gc: churned=" + churned + "MB maxNative=" + maxNative / MB
                + "MB rss0=" + rss0 + "MB maxRss=" + maxRss + "MB collections=" + gcs
                + " last=" + (keep.getPixel(0, 0) == Color.RED));
        if (maxNative > 256 * MB || maxRss - rss0 > 512) {
            System.out.println("FAIL: native bitmap memory not bounded");
            System.exit(1);
        }
        System.out.println("ok: bitmap gc");
    }

    private static long collections() {
        long n = 0;
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            n += Math.max(0, gc.getCollectionCount());
        }
        return n;
    }

    private static long rssKb() throws Exception {
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/self/status"))) {
            for (String line; (line = r.readLine()) != null; ) {
                if (line.startsWith("VmRSS:")) {
                    return Long.parseLong(line.replaceAll("[^0-9]", ""));
                }
            }
        }
        return -1;
    }
}
