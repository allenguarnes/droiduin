package fw;

// An app class in the framework's package, not a subclass: package access only.
public class Spy {
    public static String run(Widget w) {
        w.count += 40;
        w.hidden *= 2;
        return w.attachCount() + " " + w.count + " " + w.hidden + " " + w.describe() + " "
                + w.greet();
    }

    public static String statics() {
        Widget.created += 100;
        Widget.tag = Widget.tag + "!";
        return Widget.kind() + " " + Widget.created + " " + Widget.tag;
    }
}
