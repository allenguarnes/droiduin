//@selfsuper SelfSuper$Sub name
// An invoke-super whose method id names the current class (a dex writer other than d8):
// ART starts the lookup at the superclass, so the override's super call reaches Base.
public class SelfSuper {
    static class Base {
        String name() {
            return "base";
        }
    }

    static class Sub extends Base {
        @Override
        String name() {
            return "sub+" + super.name();
        }
    }

    public static void main(String[] args) {
        System.out.println(new Sub().name());
    }
}
