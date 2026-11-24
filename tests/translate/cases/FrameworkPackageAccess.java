// App classes in a framework package (fw, a fake framework beside this file) use the
// package's package-private and protected members, as Instagram's android.view.JavaViewSpy
// calls View.getWindowAttachCount() on a View parameter. On ART the package name decides;
// on the JVM fw.Widget, kept out of the dex and on the parent class path, is in another
// class loader and so another runtime package. The translator routes these accesses through
// droiduin.runtime.MemberAccess. The translated half runs the app in a child class loader
// (ChildLoader.java).
//@framework fw/Widget
//@runtime MemberAccess
import fw.AppWidget;
import fw.Spy;
import fw.SpyWidget;
import fw.Widget;

public class FrameworkPackageAccess {
    public static void main(String[] args) {
        Widget a = new Widget("a");
        Widget b = new AppWidget("b");
        System.out.println(Spy.run(a));
        System.out.println(Spy.run(b));
        System.out.println(Spy.statics());
        System.out.println(((AppWidget) b).both());
        SpyWidget s = new SpyWidget("s");
        System.out.println(s.peek(a));
        System.out.println(s.peek(b));
        System.out.println(s.own());
    }
}
