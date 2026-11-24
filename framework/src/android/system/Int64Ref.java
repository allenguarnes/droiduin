package android.system;

/** A mutable long, for {@link Os#sendfile}'s offset. */
public class Int64Ref {
    public long value;

    public Int64Ref(long p0) {
        value = p0;
    }
}
