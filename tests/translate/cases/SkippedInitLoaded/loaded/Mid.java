package loaded;

public class Mid extends Base {
    public int m = 2;

    public Mid() {
        System.out.println("Mid()");
    }

    public Mid(int x) {
        super(x);
        m = x;
        System.out.println("Mid(int)");
    }

    @Override
    public String toString() {
        return "b=" + b + " m=" + m;
    }
}
