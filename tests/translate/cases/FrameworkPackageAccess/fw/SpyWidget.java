package fw;

// An app subclass in the framework's package: protected members on another receiver.
public class SpyWidget extends Widget {
    public SpyWidget(String name) {
        super(name);
    }

    public String peek(Widget other) {
        other.count++;
        return other.attachCount() + " " + other.count + " " + other.greet();
    }

    public String own() {
        count = 7;
        return attachCount() + " " + count + " " + describe() + " " + hidden;
    }
}
