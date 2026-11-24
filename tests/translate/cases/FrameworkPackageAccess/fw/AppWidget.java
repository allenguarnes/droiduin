package fw;

// An app subclass: its override is reached through the bridge's virtual dispatch.
public class AppWidget extends Widget {
    public AppWidget(String name) {
        super(name);
    }

    @Override
    protected String greet() {
        return "app " + super.greet();
    }

    public String both() {
        return super.describe() + " / " + greet() + " / " + hidden;
    }
}
