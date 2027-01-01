import android.graphics.Insets;
import android.view.WindowInsets;

/** WindowInsets types, union, inset, consume and the zero desktop insets. */
public class WindowInsetsTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    public static void main(String[] args) {
        WindowInsets w = new WindowInsets.Builder()
                .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, 24, 0, 0))
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 48))
                .setInsetsIgnoringVisibility(WindowInsets.Type.systemBars(), Insets.of(0, 24, 0, 48))
                .build();
        check(w.getInsets(WindowInsets.Type.systemBars()).equals(Insets.of(0, 24, 0, 48)), "union");
        check(w.getSystemWindowInsetTop() == 24 && w.hasSystemWindowInsets(), "system window");
        WindowInsets in = w.inset(0, 10, 0, 0);
        check(in.getInsets(WindowInsets.Type.statusBars()).top == 14, "inset");
        WindowInsets c = w.consumeSystemWindowInsets();
        check(!c.hasSystemWindowInsets() && c.getStableInsetBottom() == 0 && c.isConsumed(),
                "consume");
        check(WindowInsets.forFrame(800, 600).consumeSystemWindowInsets().isConsumed(),
                "zero insets are consumed too");
        check(WindowInsets.CONSUMED.isConsumed(), "CONSUMED");
        WindowInsets hidden = new WindowInsets.Builder(w)
                .setVisible(WindowInsets.Type.navigationBars(), false).build();
        check(hidden.getInsets(WindowInsets.Type.navigationBars()).bottom == 0
                && !hidden.isVisible(WindowInsets.Type.navigationBars()), "visibility");
        WindowInsets desk = WindowInsets.forFrame(800, 600);
        check(!desk.hasInsets() && !desk.isConsumed() && desk.getFrame().getWidth() == 800,
                "desktop insets");
        check(!desk.isVisible(WindowInsets.Type.ime())
                && desk.isVisible(WindowInsets.Type.systemBars())
                && !new WindowInsets.Builder().build().isVisible(WindowInsets.Type.ime()),
                "no soft keyboard");
        System.out.println("ok: WindowInsetsTest");
    }
}
