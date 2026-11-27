package p;

import q.Base;

// The accessing subclass, in another package. Its casts to Mark become casts to q.Base.
public class Sub extends Base {
    public Sub(String name) {
        super(name);
    }

    @Override
    protected String greet(String to) {
        return "sub " + name + " greets " + to;
    }

    public String peek(Object other) {
        ((Mark) other).count += 3;
        return ((Mark) other).greet("you") + " / " + ((Mark) other).describe() + " / "
                + ((Mark) other).count;
    }

    public String own() {
        count++;
        return greet("me") + " / " + describe() + " / " + count;
    }
}
