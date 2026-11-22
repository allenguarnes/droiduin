import java.util.AbstractMap;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

// Super calls to inherited interface defaults: through a direct superinterface that
// only inherits the method, from an interface default, through a superclass that
// implements the interface, and Map.getOrDefault on an AbstractMap subclass (the shape
// R8 rebinds to an indirect superinterface).
public class InterfaceSuper {
    interface A {
        default String m() { return "A.m"; }
        default String n() { return "A.n"; }
    }

    interface B extends A {
        @Override default String n() { return "B.n>" + A.super.n(); }
    }

    interface K extends B {
        default String k() { return "K.k>" + B.super.m() + "," + B.super.n(); }
    }

    static class ViaInterface implements B {
        @Override public String m() { return "ViaInterface>" + B.super.m(); }
        @Override public String n() { return "ViaInterface>" + B.super.n(); }
    }

    static class Base implements B {}

    static class ViaSuperclass extends Base {
        @Override public String m() { return "ViaSuperclass>" + super.m(); }
        @Override public String n() { return "ViaSuperclass>" + super.n(); }
    }

    static class KImpl implements K {}

    static class Small extends AbstractMap<String, Integer> {
        private final Map<String, Integer> m = new HashMap<>();

        Small() { m.put("one", 1); }

        @Override public Set<Map.Entry<String, Integer>> entrySet() {
            return Collections.unmodifiableSet(m.entrySet());
        }

        @Override public Integer getOrDefault(Object key, Integer dflt) {
            if (!(key instanceof String)) return dflt;
            return super.getOrDefault(key, dflt);
        }
    }

    public static void main(String[] args) {
        System.out.println(new ViaInterface().m());
        System.out.println(new ViaInterface().n());
        System.out.println(new ViaSuperclass().m());
        System.out.println(new ViaSuperclass().n());
        System.out.println(new KImpl().k());
        Small s = new Small();
        System.out.println(s.getOrDefault("one", -1));
        System.out.println(s.getOrDefault("two", -1));
        System.out.println(s.getOrDefault(3, -1));
    }
}
