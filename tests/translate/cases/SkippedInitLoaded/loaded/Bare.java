package loaded;

/** Loses its constructor (//@noinit), as R8 removes those of abstract bases. */
public abstract class Bare {
    public int bare = 9;

    public abstract String name();

    @Override
    public String toString() {
        return name() + " bare=" + bare;
    }
}
