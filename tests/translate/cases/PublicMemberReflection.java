// ART lets any caller use a public member; HotSpot also wants its class public. fw.Hidden is
// package-private and kept out of the dex, in the parent loader, so the app (in a child
// loader) is another runtime package, as a framework class such as
// droiduin.app.ApplicationPackageManager is to an app. The translator opens the member with
// droiduin.runtime.ReflectiveAccess before Method.invoke and Field.get/set.
//@framework fw/Shapes fw/Hidden
//@runtime ClassLoaders
import fw.Reflector;

public class PublicMemberReflection {
    public static void main(String[] args) throws Exception {
        new Reflector().run();
    }
}
