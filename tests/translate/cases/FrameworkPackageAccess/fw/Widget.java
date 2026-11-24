package fw;

// The fake framework class: not translated, loaded by the parent class loader.
public class Widget {
    protected int count;
    int hidden = 5;
    static int created;
    protected static String tag = "tag";
    private final String name;

    public Widget(String name) {
        this.name = name;
        created++;
    }

    protected int attachCount() {
        return count + 1;
    }

    String describe() {
        return "widget " + name;
    }

    static String kind() {
        return "kind";
    }

    protected String greet() {
        return "hello " + name;
    }
}
