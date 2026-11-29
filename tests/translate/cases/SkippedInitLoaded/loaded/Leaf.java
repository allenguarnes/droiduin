package loaded;

public class Leaf extends Mid {
    public int l = 3;

    public Leaf(int x) {
        super(x);
        l = x;
        System.out.println("Leaf(int)");
    }

    @Override
    public String toString() {
        return super.toString() + " l=" + l;
    }
}
