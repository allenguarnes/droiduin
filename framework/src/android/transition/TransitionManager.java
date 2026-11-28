package android.transition;

import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

/**
 * AOSP's TransitionManager with transitions played without animation (see
 * {@link Transition#play}): the scene change or the changes made after
 * {@code beginDelayedTransition} apply at once, and the transition starts and ends on the
 * scene root's next pre-draw, as AOSP's {@code MultiListener} runs it there. As on Android, a
 * root with a transition pending takes no other until then, a root not laid out yet takes
 * none, and {@code endTransitions} drops the pending one.
 */
public class TransitionManager {
    private static final Transition sDefaultTransition = new AutoTransition();
    /** Scene roots with a transition waiting for their pre-draw (AOSP sPendingTransitions). */
    private static final java.util.ArrayList<ViewGroup> sPendingTransitions =
            new java.util.ArrayList<>();

    private final java.util.HashMap<Scene, Transition> mSceneTransitions =
            new java.util.HashMap<>();
    private final java.util.HashMap<Scene, java.util.HashMap<Scene, Transition>>
            mScenePairTransitions = new java.util.HashMap<>();

    public TransitionManager() {
    }

    /** AOSP changeScene: the old scene exits and the new one enters, with the transition. */
    private static void changeScene(Scene scene, Transition transition) {
        final ViewGroup sceneRoot = scene.getSceneRoot();
        if (sPendingTransitions.contains(sceneRoot)) {
            return;
        }
        Scene oldScene = Scene.getCurrentScene(sceneRoot);
        if (transition == null) {
            if (oldScene != null) {
                oldScene.exit();
            }
            scene.enter();
        } else {
            sPendingTransitions.add(sceneRoot);
            Transition clone = transition.clone();
            if (oldScene != null) {
                oldScene.exit();
            }
            scene.enter();
            runOnPreDraw(sceneRoot, clone);
        }
    }

    /** AOSP sceneChangeRunTransition: plays it on the root's next pre-draw. */
    private static void runOnPreDraw(final ViewGroup sceneRoot, final Transition transition) {
        final class MultiListener
                implements ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
            private void removeListeners() {
                sceneRoot.getViewTreeObserver().removeOnPreDrawListener(this);
                sceneRoot.removeOnAttachStateChangeListener(this);
            }

            @Override
            public void onViewAttachedToWindow(View v) {
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                removeListeners();
                sPendingTransitions.remove(sceneRoot);
            }

            @Override
            public boolean onPreDraw() {
                removeListeners();
                // Ended (endTransitions) or detached meanwhile: it doesn't run.
                if (!sPendingTransitions.remove(sceneRoot)) {
                    return true;
                }
                transition.play(null, null);
                return true;
            }
        }
        MultiListener listener = new MultiListener();
        sceneRoot.addOnAttachStateChangeListener(listener);
        sceneRoot.getViewTreeObserver().addOnPreDrawListener(listener);
    }

    public static void beginDelayedTransition(android.view.ViewGroup p0) {
        beginDelayedTransition(p0, null);
    }
    public static void beginDelayedTransition(android.view.ViewGroup p0, android.transition.Transition p1) {
        if (!sPendingTransitions.contains(p0) && p0.isLaidOut()) {
            sPendingTransitions.add(p0);
            Transition clone = (p1 != null ? p1 : sDefaultTransition).clone();
            Scene.setCurrentScene(p0, null);
            runOnPreDraw(p0, clone);
        }
    }
    public static void endTransitions(android.view.ViewGroup p0) {
        // Nothing is running (transitions end as they start); a pending one is dropped.
        sPendingTransitions.remove(p0);
    }
    public static void go(android.transition.Scene p0) {
        changeScene(p0, sDefaultTransition);
    }
    public static void go(android.transition.Scene p0, android.transition.Transition p1) {
        changeScene(p0, p1);
    }
    public void setTransition(android.transition.Scene p0, android.transition.Transition p1) {
        mSceneTransitions.put(p0, p1);
    }
    public void setTransition(android.transition.Scene p0, android.transition.Scene p1, android.transition.Transition p2) {
        mScenePairTransitions.computeIfAbsent(p1, k -> new java.util.HashMap<>()).put(p0, p2);
    }
    public void transitionTo(android.transition.Scene p0) {
        changeScene(p0, getTransition(p0));
    }

    /** AOSP getTransition: the one set from the current scene, else to the scene, else the default. */
    private Transition getTransition(Scene scene) {
        ViewGroup sceneRoot = scene.getSceneRoot();
        if (sceneRoot != null) {
            Scene current = Scene.getCurrentScene(sceneRoot);
            if (current != null) {
                java.util.HashMap<Scene, Transition> from = mScenePairTransitions.get(scene);
                if (from != null) {
                    Transition t = from.get(current);
                    if (t != null) {
                        return t;
                    }
                }
            }
        }
        Transition t = mSceneTransitions.get(scene);
        return t != null ? t : sDefaultTransition;
    }
}
