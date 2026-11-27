package lib;

public class Frame {
    private final Shape shape;

    /** Public, with a parameter of the package-private class. */
    public Frame(Shape shape) {
        this.shape = shape;
    }

    public String describe() {
        return "frame of " + shape.name();
    }
}
