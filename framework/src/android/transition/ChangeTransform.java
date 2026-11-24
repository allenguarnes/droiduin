package android.transition;

public class ChangeTransform extends android.transition.Transition {
    // Droiduin: recorded, never played (see Transition).
    private boolean mReparent = true;
    private boolean mUseOverlay = true;

    public ChangeTransform() {
    }
    public ChangeTransform(android.content.Context p0, android.util.AttributeSet p1) {
        super(p0, p1);
        android.content.res.TypedArray a = p0.obtainStyledAttributes(p1,
                new int[] {android.R.attr.reparent, android.R.attr.reparentWithOverlay});
        mReparent = a.getBoolean(0, true);
        mUseOverlay = a.getBoolean(1, true);
        a.recycle();
    }
    public void captureEndValues(android.transition.TransitionValues p0) {
        // Never captured.
    }
    public void captureStartValues(android.transition.TransitionValues p0) {
        // Never captured.
    }
    public boolean getReparent() {
        return mReparent;
    }
    public boolean getReparentWithOverlay() {
        return mUseOverlay;
    }
    public void setReparent(boolean p0) {
        mReparent = p0;
    }
    public void setReparentWithOverlay(boolean p0) {
        mUseOverlay = p0;
    }
}
