import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/** Its {@code values()} is renamed; the names' order is not the ordinals' order. */
enum Event {
    ON_CREATE,
    ON_START,
    ON_RESUME {
        @Override
        int step() {
            return 2;
        }
    },
    ON_ANY;

    int step() {
        return 1;
    }
}

/** Its {@code values()} is unused and removed. */
enum Empty {}

/** Its {@code values()} is kept. */
enum Kept { ONLY }

@Retention(RetentionPolicy.RUNTIME)
@interface On {
    Event value();
}

class Observer {
    @On(Event.ON_START)
    public static int steps() {
        int n = 0;
        for (Event e : Event.values()) {
            n += e.step();
        }
        return n;
    }
}
