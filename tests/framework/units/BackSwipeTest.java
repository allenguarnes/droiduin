import droiduin.display.BackSwipe;

/**
 * droiduin.display.BackSwipe: which touchpad swipes are Back (density 2: the 8 dp slop is
 * 16 px, the 96 dp trigger 192 px).
 */
public class BackSwipeTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    /** Feeds `dx` per frame for `frames` frames; returns whether the lift is Back. */
    static boolean swipe(BackSwipe s, boolean enabled, boolean canScrollLeft, float dx, float dy,
            int frames) {
        s.start(enabled, canScrollLeft);
        for (int i = 0; i < frames; i++) {
            s.move(dx, dy);
        }
        return s.end();
    }

    public static void main(String[] args) {
        BackSwipe s = new BackSwipe(2f);
        // Leftward scroll (fingers right with natural scrolling), far enough: Back.
        check(swipe(s, true, false, -20f, 1f, 12), "long left swipe is Back");
        // Too short.
        check(!swipe(s, true, false, -20f, 0f, 5), "short swipe is not Back");
        // Something under the pointer can still scroll left: the app's.
        check(!swipe(s, true, true, -20f, 0f, 12), "scrollable content keeps its swipe");
        // Switched off in the Hub.
        check(!swipe(s, false, false, -20f, 0f, 12), "off");
        // Rightward or vertical scrolls are the app's, decided once past the slop.
        s.start(true, false);
        check(s.move(10f, 0f) == BackSwipe.UNDECIDED, "undecided within the slop");
        check(s.move(10f, 0f) == BackSwipe.APP, "rightward goes to the app");
        check(s.heldX() == 20f && s.heldY() == 0f, "held movement is handed over");
        check(!s.end(), "not Back");
        s.start(true, false);
        s.move(-6f, 20f);
        check(s.state() == BackSwipe.APP, "mostly vertical goes to the app");
        s.end();
        // A diagonal that isn't clearly horizontal stays the app's.
        check(!swipe(s, true, false, -20f, -15f, 12), "diagonal");
        // Back and forth: ending near the start cancels.
        s.start(true, false);
        for (int i = 0; i < 12; i++) {
            s.move(-20f, 0f);
        }
        check(s.state() == BackSwipe.BACK, "held as Back");
        for (int i = 0; i < 11; i++) {
            s.move(20f, 0f);
        }
        check(!s.end(), "swiping back cancels");
        System.out.println("ok: BackSwipeTest");
    }
}
