package droiduin.display;

/**
 * Which shortcuts work as Android's Back, from the Hub's switches (Hub, Windows): Escape and
 * Alt+Left when the app doesn't handle them, the mouse's back button, and a two-finger
 * touchpad swipe ({@link BackSwipe}). Read live, so a change applies at once.
 */
public final class BackKeys {
    private static final int ESCAPE = 1;
    private static final int MOUSE = 2;
    private static final int ALT_LEFT = 4;
    private static final int SWIPE = 8;

    private BackKeys() {}

    public static boolean escape() {
        return on(ESCAPE);
    }

    public static boolean mouse() {
        return on(MOUSE);
    }

    public static boolean altLeft() {
        return on(ALT_LEFT);
    }

    public static boolean swipe() {
        return on(SWIPE);
    }

    private static boolean on(int bit) {
        try {
            return (Bridge.backKeys() & bit) != 0;
        } catch (UnsatisfiedLinkError e) {
            // No natives (plain JVM tests): the defaults, all on.
            return true;
        }
    }
}
