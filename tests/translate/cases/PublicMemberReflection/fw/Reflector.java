package fw;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/** App code using the public members of a package-private framework class. */
public class Reflector {
    private int own = 5;

    public void run() throws Exception {
        Object o = Shapes.make();
        Class<?> c = o.getClass();
        System.out.println(c.getMethod("size").invoke(o));
        System.out.println(c.getMethod("kind").invoke(null));
        for (Method m : c.getDeclaredMethods()) {
            if (m.getName().equals("size")) {
                System.out.println("declared " + m.invoke(o));
            }
        }
        Field count = c.getField("count");
        System.out.println(count.get(o) + " " + count.getInt(o) + " " + count.getLong(o));
        count.set(o, 8);
        System.out.println(count.getInt(o));
        count.setInt(o, 10);
        System.out.println(count.get(o));
        Field tag = c.getField("tag");
        tag.set(null, "u");
        System.out.println(tag.get(null));
        System.out.println(c.getField("id").getInt(o));
        try {
            c.getField("id").setInt(o, 1);
            System.out.println("wrote a final field");
        } catch (IllegalAccessException e) {
            System.out.println("final field refused");
        }
        try {
            c.getMethod("fail").invoke(o);
        } catch (InvocationTargetException e) {
            System.out.println(e.getCause().getMessage());
        }
        // The app's own private field: the caller of the check is still this class.
        Field mine = Reflector.class.getDeclaredField("own");
        mine.setInt(this, mine.getInt(this) + 1);
        System.out.println(mine.get(this));
        Method none = null;
        try {
            none.invoke(o);
        } catch (NullPointerException e) {
            System.out.println("null method");
        }
    }
}
