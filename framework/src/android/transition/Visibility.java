package android.transition;

public abstract class Visibility extends android.transition.Transition {
    // Droiduin: recorded, never played (see Transition).
    private int mMode = MODE_IN | MODE_OUT;

    public static final int MODE_IN = 1;
    public static final int MODE_OUT = 2;
    public Visibility() {
    }
    public Visibility(android.content.Context p0, android.util.AttributeSet p1) {
        super(p0, p1);
        android.content.res.TypedArray a = p0.obtainStyledAttributes(p1,
                new int[] {android.R.attr.transitionVisibilityMode});
        int mode = a.getInt(0, 0);
        if (mode != 0) {
            setMode(mode);
        }
        a.recycle();
    }
    public void captureEndValues(android.transition.TransitionValues p0) {
        // Never captured.
    }
    public void captureStartValues(android.transition.TransitionValues p0) {
        // Never captured.
    }
    public int getMode() {
        return mMode;
    }
    public boolean isVisible(android.transition.TransitionValues p0) {
        return false;
    }
    public android.animation.Animator onAppear(android.view.ViewGroup p0, android.transition.TransitionValues p1, int p2, android.transition.TransitionValues p3, int p4) {
        return null;
    }
    public android.animation.Animator onAppear(android.view.ViewGroup p0, android.view.View p1, android.transition.TransitionValues p2, android.transition.TransitionValues p3) {
        return null;
    }
    public android.animation.Animator onDisappear(android.view.ViewGroup p0, android.transition.TransitionValues p1, int p2, android.transition.TransitionValues p3, int p4) {
        return null;
    }
    public android.animation.Animator onDisappear(android.view.ViewGroup p0, android.view.View p1, android.transition.TransitionValues p2, android.transition.TransitionValues p3) {
        return null;
    }
    public void setMode(int p0) {
        if ((p0 & ~(MODE_IN | MODE_OUT)) != 0) {
            throw new IllegalArgumentException("Only MODE_IN and MODE_OUT flags are allowed");
        }
        mMode = p0;
    }
}
