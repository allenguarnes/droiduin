package loaded;

public class Base {
    public int b = 1;

    public Base() {
        System.out.println("Base()");
    }

    public Base(int x) {
        if (x < 0) {
            throw new IllegalArgumentException("negative " + x);
        }
        b = x;
        System.out.println("Base(int) " + x);
    }
}
