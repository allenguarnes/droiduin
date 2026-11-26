package android.system;

/** A {@code struct pollfd} for {@link Os#poll}: the descriptor, the events to wait for, and
 * the events that happened; {@link #userData} is the caller's. */
public final class StructPollfd {
    public short events;
    public java.io.FileDescriptor fd;
    public short revents;
    public Object userData;

    public StructPollfd() {
    }

    @Override
    public String toString() {
        return "StructPollfd[fd=" + fd + ",events=" + events + ",revents=" + revents
                + ",userData=" + userData + "]";
    }
}
