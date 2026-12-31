package fw;

/** A fake framework handing out instances of a package-private class. */
public class Shapes {
    public static Object make() {
        return new Hidden();
    }
}

class Hidden {
    public static String tag = "t";
    public int count = 7;
    public final int id = 9;

    public int size() {
        return 3;
    }

    public static String kind() {
        return "hidden";
    }

    public void fail() {
        throw new IllegalStateException("from the target");
    }
}
