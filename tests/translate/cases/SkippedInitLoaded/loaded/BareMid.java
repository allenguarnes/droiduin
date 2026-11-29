package loaded;

/** Loses its constructor too: subclasses call Base's, two steps up. */
public abstract class BareMid extends Base {
    public int bareMid = 8;

    @Override
    public String toString() {
        return "b=" + b + " bareMid=" + bareMid;
    }
}
