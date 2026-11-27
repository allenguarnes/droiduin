package q;

// A sibling subclass: reached through the bridge's virtual dispatch.
public class Other extends Base {
    public Other(String name) {
        super(name);
    }

    @Override
    protected String greet(String to) {
        return "other " + name + " greets " + to;
    }
}
