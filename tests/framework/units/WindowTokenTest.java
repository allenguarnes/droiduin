import android.graphics.drawable.Animatable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableWrapper;
import android.os.Binder;
import android.os.IBinder;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;

/**
 * Framework pieces apps hand on unchanged: a window token is a Binder, so it can go to
 * another process (Play services' getService takes the activity's token), and the
 * {@code <animated-rotate>} drawable tag inflates (progress dialogs' spinners).
 */
public class WindowTokenTest {
    public static void main(String[] args) throws Exception {
        Constructor<?> c = Class.forName("droiduin.view.WindowToken").getDeclaredConstructor();
        c.setAccessible(true);
        IBinder token = (IBinder) c.newInstance();
        assert token instanceof Binder : "a window token must be a Binder to cross processes";
        assert token.pingBinder() && token.queryLocalInterface("x") == null;

        Method forTag = Drawable.class.getDeclaredMethod("newForTag", String.class);
        forTag.setAccessible(true);
        Object spinner = forTag.invoke(null, "animated-rotate");
        assert spinner instanceof DrawableWrapper && spinner instanceof Animatable
                : "animated-rotate: " + spinner;
        DrawableWrapper w = (DrawableWrapper) spinner;
        w.setDrawable(new ColorDrawable(0xff00ff00));
        Animatable a = (Animatable) spinner;
        a.start();
        assert a.isRunning();
        a.stop();
        assert !a.isRunning();
        System.out.println("ok WindowTokenTest");
    }
}
