package android.transition;

public class TransitionSet extends android.transition.Transition {
    // Droiduin: played with no animation (see Transition).
    private java.util.ArrayList<Transition> mTransitions = new java.util.ArrayList<>();
    private int mOrdering = ORDERING_TOGETHER;

    public static final int ORDERING_SEQUENTIAL = 1;
    public static final int ORDERING_TOGETHER = 0;
    public TransitionSet() {
    }
    public TransitionSet(android.content.Context p0, android.util.AttributeSet p1) {
        super(p0, p1);
        android.content.res.TypedArray a = p0.obtainStyledAttributes(p1,
                new int[] {android.R.attr.transitionOrdering});
        setOrdering(a.getInt(0, ORDERING_TOGETHER));
        a.recycle();
    }
    public android.transition.TransitionSet addListener(android.transition.Transition.TransitionListener p0) {
        return (TransitionSet) super.addListener(p0);
    }
    public android.transition.TransitionSet addTarget(android.view.View p0) {
        return (TransitionSet) super.addTarget(p0);
    }
    public android.transition.TransitionSet addTarget(int p0) {
        return (TransitionSet) super.addTarget(p0);
    }
    public android.transition.TransitionSet addTarget(String p0) {
        return (TransitionSet) super.addTarget(p0);
    }
    public android.transition.TransitionSet addTarget(Class p0) {
        return (TransitionSet) super.addTarget(p0);
    }
    public android.transition.TransitionSet addTransition(android.transition.Transition p0) {
        if (p0 != null) {
            mTransitions.add(p0);
            if (getDuration() >= 0) {
                p0.setDuration(getDuration());
            }
            if (getInterpolator() != null) {
                p0.setInterpolator(getInterpolator());
            }
        }
        return this;
    }
    public void captureEndValues(android.transition.TransitionValues p0) {
        // Never captured.
    }
    public void captureStartValues(android.transition.TransitionValues p0) {
        // Never captured.
    }
    public android.transition.TransitionSet clone() {
        TransitionSet clone = (TransitionSet) super.clone();
        clone.mTransitions = new java.util.ArrayList<>();
        for (Transition t : mTransitions) {
            clone.mTransitions.add(t.clone());
        }
        return clone;
    }
    /**
     * AOSP {@code TransitionSet.runAnimators} with nothing to animate: each child in order, the
     * set starting with its first child's start and ending with its last child's end; an
     * empty set starts and ends at once.
     */
    @Override
    void play(final Runnable started, final Runnable ended) {
        final Object[] children = mTransitions.toArray();
        if (children.length == 0) {
            super.play(started, ended);
            return;
        }
        final int[] left = {children.length};
        final boolean[] begun = {false};
        Runnable childStarted = () -> {
            if (!begun[0]) {
                begun[0] = true;
                notifyListeners(true);
                if (started != null) {
                    started.run();
                }
            }
        };
        Runnable childEnded = () -> {
            if (--left[0] == 0) {
                notifyListeners(false);
                if (ended != null) {
                    ended.run();
                }
            }
        };
        for (Object c : children) {
            ((Transition) c).play(childStarted, childEnded);
        }
    }
    public int getOrdering() {
        return mOrdering;
    }
    public android.transition.Transition getTransitionAt(int p0) {
        return p0 < 0 || p0 >= mTransitions.size() ? null : mTransitions.get(p0);
    }
    public int getTransitionCount() {
        return mTransitions.size();
    }
    public android.transition.TransitionSet removeListener(android.transition.Transition.TransitionListener p0) {
        return (TransitionSet) super.removeListener(p0);
    }
    public android.transition.TransitionSet removeTarget(int p0) {
        return (TransitionSet) super.removeTarget(p0);
    }
    public android.transition.TransitionSet removeTarget(android.view.View p0) {
        return (TransitionSet) super.removeTarget(p0);
    }
    public android.transition.TransitionSet removeTarget(Class p0) {
        return (TransitionSet) super.removeTarget(p0);
    }
    public android.transition.TransitionSet removeTarget(String p0) {
        return (TransitionSet) super.removeTarget(p0);
    }
    public android.transition.TransitionSet removeTransition(android.transition.Transition p0) {
        mTransitions.remove(p0);
        return this;
    }
    public android.transition.TransitionSet setDuration(long p0) {
        super.setDuration(p0);
        // Null while Transition(Context, AttributeSet) runs, as in AOSP.
        if (p0 >= 0 && mTransitions != null) {
            for (Transition t : mTransitions) {
                t.setDuration(p0);
            }
        }
        return this;
    }
    public android.transition.TransitionSet setInterpolator(android.animation.TimeInterpolator p0) {
        super.setInterpolator(p0);
        if (mTransitions != null) {
            for (Transition t : mTransitions) {
                t.setInterpolator(p0);
            }
        }
        return this;
    }
    public android.transition.TransitionSet setOrdering(int p0) {
        switch (p0) {
            case ORDERING_SEQUENTIAL, ORDERING_TOGETHER -> mOrdering = p0;
            default -> throw new android.util.AndroidRuntimeException(
                    "Invalid parameter for TransitionSet ordering: " + p0);
        }
        return this;
    }
    public android.transition.TransitionSet setStartDelay(long p0) {
        return (TransitionSet) super.setStartDelay(p0);
    }
}
