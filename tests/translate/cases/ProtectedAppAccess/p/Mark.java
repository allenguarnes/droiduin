package p;

// Only a cast target for javac; Retarget renames Sub's uses of it to q.Base.
public abstract class Mark extends Sub {
    Mark() {
        super("mark");
    }
}
