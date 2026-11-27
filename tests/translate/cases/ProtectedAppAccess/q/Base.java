package q;

// The app superclass declaring the protected members.
public abstract class Base {
    protected int count;
    protected final String name;

    protected Base(String name) {
        this.name = name;
    }

    protected abstract String greet(String to);

    protected String describe() {
        return "base " + name;
    }
}
