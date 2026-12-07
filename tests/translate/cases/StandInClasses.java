// The classes the translator creates in place of JDK ones (droiduin.runtime.ArrayList, File,
// SimpleDateFormat, ZipInputStream: subclasses with Android's behavior) are never an app's to
// see: getClass() on one gives the JDK's class, as on Android, so class comparisons, casts
// through a Class, names and class-keyed lookups agree with objects the JDK made. Both halves
// print the same here, except through show(), which proves the translated half's lists are
// the stand-in (Android's iterators) while they report java.util.ArrayList.
//@runtime SimpleDateFormat ZipInputStream ZipFile droiduin/Internal dalvik/system/ZipPathValidator com/android/internal/os/SafeZipPathValidatorCallback
import java.io.ByteArrayInputStream;
import java.io.File;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Vector;
import java.util.function.Function;
import java.util.zip.ZipInputStream;

public class StandInClasses {
    static final boolean TRANSLATED = translated();

    static boolean translated() {
        try {
            Class.forName("droiduin.runtime.ArrayList");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    /** Prints {@code out}; on the JDK half, Android's outcome {@code android} instead. */
    static void show(String what, String out, String android) {
        System.out.println(what + ": " + (TRANSLATED ? out : android));
    }

    static class Names extends ArrayList<String> {}

    static final class Point {
        final int x;

        Point(int x) {
            this.x = x;
        }

        @Override
        public boolean equals(Object o) {
            return o != null && getClass() == o.getClass() && ((Point) o).x == x;
        }

        @Override
        public int hashCode() {
            return x;
        }
    }

    static ArrayList<String> abc() {
        ArrayList<String> l = new ArrayList<>();
        l.add("a");
        l.add("b");
        l.add("c");
        return l;
    }

    /** A list the JDK creates: a plain java.util.ArrayList on both halves. */
    static ArrayList<String> jdkMade() {
        return Collections.list(new Vector<>(abc()).elements());
    }

    static <T> Class<?> classOf(T t) {
        return t.getClass();
    }

    static String addDuringLast(ArrayList<String> l) {
        try {
            for (String s : l) {
                if (s.equals("c")) {
                    l.add("d");
                }
            }
            return "ended " + l;
        } catch (ConcurrentModificationException e) {
            return "CME";
        }
    }

    /** Casts {@code value} to the class of {@code like}, as an app with a default value does. */
    static String castTo(Object like, Object value) {
        try {
            return "cast " + like.getClass().cast(value);
        } catch (ClassCastException e) {
            return "ClassCastException";
        }
    }

    public static void main(String[] args) throws Exception {
        ArrayList<String> app = abc();
        ArrayList<String> jdk = jdkMade();
        List<String> asList = app;
        Object asObject = app;

        System.out.println("== literal: " + (app.getClass() == ArrayList.class)
                + " " + (asList.getClass() == ArrayList.class)
                + " " + (asObject.getClass() == ArrayList.class)
                + " " + (classOf(app) == ArrayList.class)
                + " " + (new ArrayList<Integer>(4).getClass() == jdk.getClass()));
        System.out.println("name: " + app.getClass().getName() + " " + app.getClass().getSimpleName()
                + " " + app.getClass() + " super=" + app.getClass().getSuperclass().getName());
        System.out.println("literal cast: " + ArrayList.class.cast(app) + " " + ArrayList.class.cast(jdk));
        System.out.println("class cast: " + castTo(app, jdk) + ", " + castTo(jdk, app)
                + ", " + castTo(app, "text"));
        System.out.println("isInstance: " + app.getClass().isInstance(jdk)
                + " " + jdk.getClass().isInstance(app)
                + " " + ArrayList.class.isInstance(app)
                + " " + app.getClass().isAssignableFrom(jdk.getClass())
                + " " + app.getClass().isInstance(Collections.emptyList()));

        Map<Class<?>, String> adapters = new HashMap<>();
        adapters.put(ArrayList.class, "list adapter");
        adapters.put(File.class, "file adapter");
        System.out.println("class key: " + adapters.get(app.getClass()) + ", "
                + adapters.get(jdk.getClass()) + ", " + adapters.get(new File("a").getClass()));
        Map<Class<?>, String> seen = new HashMap<>();
        seen.put(app.getClass(), "app list");
        System.out.println("class key from instance: " + seen.get(ArrayList.class) + ", "
                + seen.get(jdk.getClass()));

        @SuppressWarnings("unchecked")
        ArrayList<String> clone = (ArrayList<String>) app.clone();
        Object made = app.getClass().getConstructor().newInstance();
        System.out.println("clone: " + clone.getClass().getName()
                + ", constructed: " + made.getClass().getName());
        Function<Object, Class<?>> classes = Object::getClass;
        System.out.println("method reference: " + classes.apply(app).getName());
        System.out.println("equals: " + app.equals(jdk) + " " + jdk.equals(app)
                + " " + (app.hashCode() == jdk.hashCode()));

        // The lists above are still Android's, and classes of the app's own are untouched.
        show("add during last", addDuringLast(app), "ended [a, b, c, d]");
        show("add during last (clone)", addDuringLast(clone), "ended [a, b, c, d]");
        System.out.println("add during last (JDK-made): " + addDuringLast(jdk));
        ArrayList<String> anonymous = new ArrayList<String>() {};
        System.out.println("subclasses: " + new Names().getClass().getName()
                + " " + anonymous.getClass().getSuperclass().getName()
                + " " + (anonymous.getClass() == ArrayList.class)
                + " " + AbstractList.class.isInstance(app));
        System.out.println("own classes: " + new Point(1).equals(new Point(1))
                + " " + new Point(1).equals(new Point(2)) + " " + new Point(1).equals("1")
                + " " + new int[0].getClass().getName() + " " + "s".getClass().getName()
                + " " + new ArrayList[1].getClass().getName());

        // getClass() as a null check (result unused) and on null.
        Object none = null;
        app.getClass();
        try {
            none.getClass();
            System.out.println("null check: passed");
        } catch (NullPointerException e) {
            System.out.println("null check: NullPointerException");
        }
        try {
            System.out.println("null class: " + none.getClass());
        } catch (NullPointerException e) {
            System.out.println("null class: NullPointerException");
        }

        File file = new File("dir/name.txt");
        System.out.println("file: " + file.getClass().getName()
                + " " + (file.getClass() == File.class)
                + " " + (file.getClass() == file.getParentFile().getClass())
                + " " + castTo(file, file.getParentFile()) + " " + castTo(file.getParentFile(), file));

        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        DateFormat jdkFormat = DateFormat.getDateInstance(DateFormat.SHORT, Locale.US);
        System.out.println("date format: " + format.getClass().getName()
                + " " + (format.getClass() == SimpleDateFormat.class)
                + " " + (format.getClass() == jdkFormat.getClass())
                + " " + format.getClass().isInstance(jdkFormat)
                + " " + format.equals(new SimpleDateFormat("yyyy-MM-dd", Locale.US)));

        ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(new byte[0]));
        String text = zip.toString();
        System.out.println("zip stream: " + zip.getClass().getName()
                + " " + (zip.getClass() == ZipInputStream.class)
                + " " + text.substring(0, text.indexOf('@') + 1)
                + " " + text.endsWith("@" + Integer.toHexString(zip.hashCode())));
    }
}
