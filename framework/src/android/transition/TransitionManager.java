package android.transition;

public class TransitionManager {
    // Droiduin: transitions are not played; scene changes made after
    // beginDelayedTransition apply at once.

    public TransitionManager() {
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
        throw new droiduin.NotImplemented("android.transition.TransitionManager#go(android.transition.Scene)");
    }
    public static void go(android.transition.Scene p0, android.transition.Transition p1) {
        throw new droiduin.NotImplemented("android.transition.TransitionManager#go(android.transition.Scene,android.transition.Transition)");
    }
    public void setTransition(android.transition.Scene p0, android.transition.Transition p1) {
        throw new droiduin.NotImplemented("android.transition.TransitionManager#setTransition(android.transition.Scene,android.transition.Transition)");
    }
    public void setTransition(android.transition.Scene p0, android.transition.Scene p1, android.transition.Transition p2) {
        throw new droiduin.NotImplemented("android.transition.TransitionManager#setTransition(android.transition.Scene,android.transition.Scene,android.transition.Transition)");
    }
    public void transitionTo(android.transition.Scene p0) {
        throw new droiduin.NotImplemented("android.transition.TransitionManager#transitionTo(android.transition.Scene)");
    }
}
