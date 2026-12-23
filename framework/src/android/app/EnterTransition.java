package android.app;

import android.os.Bundle;
import android.transition.Transition;
import android.transition.TransitionManager;
import android.transition.TransitionSet;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;

/**
 * An Activity's window enter transitions (AOSP's ActivityTransitionState and
 * EnterTransitionCoordinator), when it was started with
 * {@link ActivityOptions#makeSceneTransitionAnimation} and its theme has
 * {@code FEATURE_ACTIVITY_TRANSITIONS}. The window shows at once and nothing moves, but the
 * shared-element and enter transitions the app set play without animation, as those of
 * {@link TransitionManager} do: their listeners hear the start, then the end. Apps wait for
 * that end to go on (WhatsApp's media viewer creates its video player then). They play after
 * the first frame, or once {@code startPostponedEnterTransition} ends a postponement.
 */
final class EnterTransition {
    private final Activity mActivity;
    /** The scene transition's options, until its transitions begin. */
    private Bundle mOptions;
    private boolean mPostponed;
    /** The Activity started: a postponement that ends before that changes nothing yet. */
    private boolean mStarted;

    EnterTransition(Activity activity) {
        mActivity = activity;
    }

    /** The options the Activity was started with, before {@code onStart}. */
    void setOptions(Bundle options) {
        if (ActivityOptions.isSceneTransition(options)) {
            mOptions = options;
        }
    }

    void postpone() {
        mPostponed = true;
    }

    void startPostponed() {
        mPostponed = false;
        if (mStarted) {
            ready();
        }
    }

    /** The Activity started, or its postponement ended: begins what is due. */
    void ready() {
        mStarted = true;
        if (mOptions == null || mPostponed) {
            return;
        }
        final boolean shared = ActivityOptions.hasSharedElements(mOptions);
        mOptions = null;
        final Window window = mActivity.getWindow();
        final ViewGroup decor = (ViewGroup) window.getDecorView();
        if (!window.hasFeature(Window.FEATURE_ACTIVITY_TRANSITIONS)) {
            return;
        }
        if (decor.isLaidOut()) {
            begin(window, decor, shared);
            return;
        }
        decor.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                decor.getViewTreeObserver().removeOnPreDrawListener(this);
                decor.post(new Runnable() {
                    @Override
                    public void run() {
                        begin(window, decor, shared);
                    }
                });
                return true;
            }
        });
    }

    private void begin(Window window, ViewGroup decor, boolean shared) {
        if (mActivity.isFinishing() || mActivity.isDestroyed()) {
            return;
        }
        // AOSP mergeTransitions: the shared elements' and the content's, together.
        Transition elements = shared ? window.getSharedElementEnterTransition() : null;
        Transition content = window.getEnterTransition();
        if (elements == null && content == null) {
            return;
        }
        TransitionManager.beginDelayedTransition(decor,
                new TransitionSet().addTransition(elements).addTransition(content));
        // A frame for its pre-draw, even when no view changed or drew yet.
        if (decor.getParent() instanceof droiduin.view.ViewRoot root) {
            root.invalidate();
        }
    }
}
