package android.transition;

public abstract class Transition implements java.lang.Cloneable {
    // Droiduin: transitions play with no animation, as on Android with animations off: the
    // views change at once, and the listeners hear the start, then the end ({@link #play}).
    private long mDuration = -1;
    private long mStartDelay = -1;
    private android.animation.TimeInterpolator mInterpolator;
    private final String mName = getClass().getName();
    private java.util.ArrayList<Integer> mTargetIds = new java.util.ArrayList<>();
    private java.util.ArrayList<String> mTargetNames;
    private java.util.ArrayList<Class> mTargetTypes;
    private java.util.ArrayList<android.view.View> mTargets = new java.util.ArrayList<>();
    private java.util.ArrayList<TransitionListener> mListeners;
    private EpicenterCallback mEpicenterCallback;
    private PathMotion mPathMotion;
    private TransitionPropagation mPropagation;

    private static <E> java.util.ArrayList<E> add(java.util.ArrayList<E> list, E e) {
        if (list == null) {
            list = new java.util.ArrayList<>();
        }
        list.add(e);
        return list;
    }

    public static final int MATCH_ID = 3;
    public static final int MATCH_INSTANCE = 1;
    public static final int MATCH_ITEM_ID = 4;
    public static final int MATCH_NAME = 2;
    public Transition() {
    }
    public Transition(android.content.Context p0, android.util.AttributeSet p1) {
        // AOSP R.styleable.Transition, by attribute id: interpolator, duration, startDelay,
        // matchOrder.
        android.content.res.TypedArray a = p0.obtainStyledAttributes(p1, new int[] {
                android.R.attr.interpolator, android.R.attr.duration, android.R.attr.startDelay,
                android.R.attr.matchOrder});
        long duration = a.getInt(1, -1);
        if (duration >= 0) {
            setDuration(duration);
        }
        long startDelay = a.getInt(2, -1);
        if (startDelay > 0) {
            setStartDelay(startDelay);
        }
        int interpolator = a.getResourceId(0, 0);
        if (interpolator > 0) {
            setInterpolator(android.view.animation.AnimationUtils.loadInterpolator(p0,
                    interpolator));
        }
        String matchOrder = a.getString(3);
        a.recycle();
        if (matchOrder != null) {
            setMatchOrder(parseMatchOrder(matchOrder));
        }
    }
    /** AOSP parseMatchOrder: the matchOrder attribute's comma-separated match types. */
    private static int[] parseMatchOrder(String matchOrder) {
        java.util.StringTokenizer st = new java.util.StringTokenizer(matchOrder, ",");
        int[] matches = new int[st.countTokens()];
        int index = 0;
        while (st.hasMoreTokens()) {
            String token = st.nextToken().trim();
            if ("id".equalsIgnoreCase(token)) {
                matches[index] = MATCH_ID;
            } else if ("instance".equalsIgnoreCase(token)) {
                matches[index] = MATCH_INSTANCE;
            } else if ("name".equalsIgnoreCase(token)) {
                matches[index] = MATCH_NAME;
            } else if ("viewName".equalsIgnoreCase(token)) {
                matches[index] = MATCH_NAME;
            } else if ("itemId".equalsIgnoreCase(token)) {
                matches[index] = MATCH_ITEM_ID;
            } else if (token.isEmpty()) {
                int[] smallerMatches = new int[matches.length - 1];
                System.arraycopy(matches, 0, smallerMatches, 0, index);
                matches = smallerMatches;
                index--;
            } else {
                throw new android.view.InflateException(
                        "Unknown match type in matchOrder: '" + token + "'");
            }
            index++;
        }
        return matches;
    }

    public android.transition.Transition addListener(android.transition.Transition.TransitionListener p0) {
        mListeners = add(mListeners, p0);
        return this;
    }
    public android.transition.Transition addTarget(int p0) {
        if (p0 != 0) {
            mTargetIds.add(p0);
        }
        return this;
    }
    public android.transition.Transition addTarget(String p0) {
        mTargetNames = add(mTargetNames, p0);
        return this;
    }
    public android.transition.Transition addTarget(Class p0) {
        mTargetTypes = add(mTargetTypes, p0);
        return this;
    }
    public android.transition.Transition addTarget(android.view.View p0) {
        mTargets.add(p0);
        return this;
    }
    public boolean canRemoveViews() {
        return false;
    }
    public abstract void captureEndValues(android.transition.TransitionValues p0);
    public abstract void captureStartValues(android.transition.TransitionValues p0);
    public android.transition.Transition clone() {
        try {
            Transition clone = (Transition) super.clone();
            clone.mTargetIds = new java.util.ArrayList<>(mTargetIds);
            clone.mTargets = new java.util.ArrayList<>(mTargets);
            clone.mTargetNames = mTargetNames != null ? new java.util.ArrayList<>(mTargetNames) : null;
            clone.mTargetTypes = mTargetTypes != null ? new java.util.ArrayList<>(mTargetTypes) : null;
            clone.mListeners = mListeners != null ? new java.util.ArrayList<>(mListeners) : null;
            return clone;
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
    public android.animation.Animator createAnimator(android.view.ViewGroup p0, android.transition.TransitionValues p1, android.transition.TransitionValues p2) {
        return null;
    }
    public android.transition.Transition excludeChildren(int p0, boolean p1) {
        return this;
    }
    public android.transition.Transition excludeChildren(android.view.View p0, boolean p1) {
        return this;
    }
    public android.transition.Transition excludeChildren(Class p0, boolean p1) {
        return this;
    }
    public android.transition.Transition excludeTarget(int p0, boolean p1) {
        return this;
    }
    public android.transition.Transition excludeTarget(String p0, boolean p1) {
        return this;
    }
    public android.transition.Transition excludeTarget(android.view.View p0, boolean p1) {
        return this;
    }
    public android.transition.Transition excludeTarget(Class p0, boolean p1) {
        return this;
    }
    public long getDuration() {
        return mDuration;
    }
    public android.graphics.Rect getEpicenter() {
        return mEpicenterCallback != null ? mEpicenterCallback.onGetEpicenter(this) : null;
    }
    public android.transition.Transition.EpicenterCallback getEpicenterCallback() {
        return mEpicenterCallback;
    }
    public android.animation.TimeInterpolator getInterpolator() {
        return mInterpolator;
    }
    public String getName() {
        return mName;
    }
    public android.transition.PathMotion getPathMotion() {
        return mPathMotion;
    }
    public android.transition.TransitionPropagation getPropagation() {
        return mPropagation;
    }
    public long getStartDelay() {
        return mStartDelay;
    }
    public java.util.List<java.lang.Integer> getTargetIds() {
        return mTargetIds;
    }
    public java.util.List<java.lang.String> getTargetNames() {
        return mTargetNames;
    }
    public java.util.List<java.lang.Class> getTargetTypes() {
        return mTargetTypes;
    }
    public java.util.List<android.view.View> getTargets() {
        return mTargets;
    }
    public String[] getTransitionProperties() {
        return null;
    }
    public android.transition.TransitionValues getTransitionValues(android.view.View p0, boolean p1) {
        return null;
    }
    public boolean isTransitionRequired(android.transition.TransitionValues p0, android.transition.TransitionValues p1) {
        throw new droiduin.NotImplemented("android.transition.Transition#isTransitionRequired(android.transition.TransitionValues,android.transition.TransitionValues)");
    }
    public android.transition.Transition removeListener(android.transition.Transition.TransitionListener p0) {
        if (mListeners != null) {
            mListeners.remove(p0);
        }
        return this;
    }
    public android.transition.Transition removeTarget(int p0) {
        mTargetIds.remove((Integer) p0);
        return this;
    }
    public android.transition.Transition removeTarget(String p0) {
        if (mTargetNames != null) {
            mTargetNames.remove(p0);
        }
        return this;
    }
    public android.transition.Transition removeTarget(android.view.View p0) {
        mTargets.remove(p0);
        return this;
    }
    public android.transition.Transition removeTarget(Class p0) {
        if (mTargetTypes != null) {
            mTargetTypes.remove(p0);
        }
        return this;
    }
    public android.transition.Transition setDuration(long p0) {
        mDuration = p0;
        return this;
    }
    public void setEpicenterCallback(android.transition.Transition.EpicenterCallback p0) {
        mEpicenterCallback = p0;
    }
    public android.transition.Transition setInterpolator(android.animation.TimeInterpolator p0) {
        mInterpolator = p0;
        return this;
    }
    public void setMatchOrder(int... p0) {
        // Matching is never run.
    }
    public void setPathMotion(android.transition.PathMotion p0) {
        mPathMotion = p0;
    }
    public void setPropagation(android.transition.TransitionPropagation p0) {
        mPropagation = p0;
    }
    public android.transition.Transition setStartDelay(long p0) {
        mStartDelay = p0;
        return this;
    }
    /**
     * Plays the transition with no animation, as AOSP's {@code runAnimators} with none to run:
     * {@code start()}, then {@code end()}, each telling the listeners. {@code started} and
     * {@code ended} run after them: the set this one is in hears it (AOSP's
     * {@code TransitionSetListener}, added after the app's listeners).
     */
    void play(Runnable started, Runnable ended) {
        notifyListeners(true);
        if (started != null) {
            started.run();
        }
        notifyListeners(false);
        if (ended != null) {
            ended.run();
        }
    }

    final void notifyListeners(boolean start) {
        if (mListeners == null) {
            return;
        }
        // A copy: listeners may remove themselves (AOSP clones the list too).
        for (Object o : mListeners.toArray()) {
            TransitionListener l = (TransitionListener) o;
            if (start) {
                l.onTransitionStart(this);
            } else {
                l.onTransitionEnd(this);
            }
        }
    }

    public abstract static class EpicenterCallback {
        public EpicenterCallback() {
        }
        public abstract android.graphics.Rect onGetEpicenter(android.transition.Transition p0);
    }
    public static interface TransitionListener {
        public void onTransitionCancel(android.transition.Transition p0);
        public void onTransitionEnd(android.transition.Transition p0);
        public void onTransitionPause(android.transition.Transition p0);
        public void onTransitionResume(android.transition.Transition p0);
        public void onTransitionStart(android.transition.Transition p0);
    }
}
