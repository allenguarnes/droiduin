// Virtual dispatch, abstract classes, super calls, constructor chaining,
// field hiding, static method hiding, protected access, and calling an
// overridden method from a superclass constructor.
public class Inheritance {
    static abstract class Animal {
        protected String name;
        String kind = "animal";
        static String category() { return "Animal"; }
        Animal(String name) {
            this.name = name;
            System.out.println("Animal(" + name + ") describe=" + describe());
        }
        abstract String sound();
        String describe() { return name + " says " + sound(); }
        public String toString() { return "Animal:" + name; }
    }

    static class Dog extends Animal {
        String kind = "dog";
        private final String breed;
        static String category() { return "Dog"; }
        Dog(String name, String breed) {
            super(name);
            this.breed = breed;
        }
        Dog(String name) { this(name, "mutt"); }
        String sound() { return "woof"; }
        String describe() { return super.describe() + " (" + breed + ")"; }
        String kinds() { return kind + "/" + super.kind + "/" + ((Animal) this).kind; }
    }

    static class Puppy extends Dog {
        Puppy() { super("pup", "beagle"); }
        String sound() { return "yip"; }
        String describe() { return "small " + super.describe(); }
        public String toString() { return "Puppy<" + super.toString() + ">"; }
    }

    static class Cat extends Animal {
        int lives = 9;
        Cat() { super("cat"); }
        String sound() { return "meow x" + lives; }
    }

    static class Base {
        int value() { return 1; }
        int callValue() { return value(); }
        private int priv() { return 10; }
        int callPriv() { return priv(); }
        final int fin() { return 100; }
    }

    static class Derived extends Base {
        int value() { return 2; }
        int priv() { return 20; } // does not override Base.priv
        int superValue() { return super.value(); }
    }

    public static void main(String[] args) {
        Animal[] zoo = {new Dog("rex"), new Puppy(), new Cat()};
        for (Animal a : zoo) System.out.println(a + " | " + a.describe() + " | " + a.kind + " | " + a.getClass().getSimpleName());
        Dog d = (Dog) zoo[0];
        System.out.println(d.kinds() + " " + Animal.category() + " " + Dog.category());
        Base b = new Derived();
        System.out.println(b.value() + " " + b.callValue() + " " + b.callPriv() + " " + ((Derived) b).priv() + " " + b.fin() + " " + ((Derived) b).superValue());
        System.out.println(zoo[1].getClass().getSuperclass().getSimpleName() + " " + zoo[1].getClass().getSuperclass().getSuperclass().getSimpleName()
                + " " + java.lang.reflect.Modifier.isAbstract(Animal.class.getModifiers()));
        Object o = new Puppy();
        System.out.println(o.toString() + " " + o.equals(o) + " " + (o.hashCode() == System.identityHashCode(o)));
        // Overriding equals/hashCode; used in collections.
        java.util.Set<Point> set = new java.util.HashSet<>();
        set.add(new Point(1, 2));
        set.add(new Point(1, 2));
        set.add(new Point(2, 1));
        System.out.println(set.size() + " " + set.contains(new Point(2, 1)) + " " + new Point(3, 4));
    }

    static final class Point {
        final int x, y;
        Point(int x, int y) { this.x = x; this.y = y; }
        @Override public boolean equals(Object o) {
            if (!(o instanceof Point)) return false;
            Point p = (Point) o;
            return x == p.x && y == p.y;
        }
        @Override public int hashCode() { return 31 * x + y; }
        @Override public String toString() { return "(" + x + "," + y + ")"; }
    }
}
