import android.graphics.Rect;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.WindowManager;
import android.view.WindowMetrics;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;

/**
 * The maximum window metrics of a phone-size window on a monitor are the window's, not the
 * monitor's: Chrome and Brave took the monitor's size for a tablet's and kept 40 dp for a tab
 * strip above the toolbar.
 */
public class MaximumWindowMetricsTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    public static void main(String[] args) throws Exception {
        Field modes = Class.forName("droiduin.display.Output").getDeclaredField("sModes");
        modes.setAccessible(true);
        modes.set(null, new int[] {0, 3440, 1440, 60000});

        DisplayMetrics metrics = new DisplayMetrics();
        metrics.widthPixels = 1126;
        metrics.heightPixels = 2000;
        metrics.density = 2.5f;
        Display display = Display.forWindow(metrics);
        WindowManager wm = (WindowManager) Proxy.newProxyInstance(
                MaximumWindowMetricsTest.class.getClassLoader(),
                new Class<?>[] {WindowManager.class}, (proxy, method, a) ->
                        method.getName().equals("getDefaultDisplay") ? display
                                : InvocationHandler.invokeDefault(proxy, method, a));

        check(display.getMode().getPhysicalWidth() == 3440, "the mode is the monitor's");
        WindowMetrics max = wm.getMaximumWindowMetrics();
        check(max.getBounds().equals(new Rect(0, 0, 1126, 2000)), "maximum " + max.getBounds());
        check(max.getDensity() == 2.5f, "density " + max.getDensity());
        check(max.getBounds().equals(wm.getCurrentWindowMetrics().getBounds()),
                "maximum is the current window");
        System.out.println("ok: maximum window metrics");
    }
}
