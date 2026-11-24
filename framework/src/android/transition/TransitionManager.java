package android.transition;

public class TransitionManager {
    // Droiduin: transitions are not played; scene changes made after
    // beginDelayedTransition apply at once.

    public TransitionManager() {
    }

    /** AOSP changeScene with the transition skipped: the old scene exits, the new one enters. */
    private static void changeScene(Scene scene) {
        Scene old = Scene.getCurrentScene(scene.getSceneRoot());
        if (old != null) {
            old.exit();
        }
        scene.enter();
    }
    public static void beginDelayedTransition(android.view.ViewGroup p0) {
        // Not animated.
    }
    public static void beginDelayedTransition(android.view.ViewGroup p0, android.transition.Transition p1) {
        // Not animated.
    }
    public static void endTransitions(android.view.ViewGroup p0) {
        // Nothing runs.
    }
    public static void go(android.transition.Scene p0) {
        changeScene(p0);
    }
    public static void go(android.transition.Scene p0, android.transition.Transition p1) {
        changeScene(p0);
    }
    public void setTransition(android.transition.Scene p0, android.transition.Transition p1) {
        // Transitions are not played, so the choice is not kept.
    }
    public void setTransition(android.transition.Scene p0, android.transition.Scene p1, android.transition.Transition p2) {
        // Transitions are not played, so the choice is not kept.
    }
    public void transitionTo(android.transition.Scene p0) {
        changeScene(p0);
    }
}
