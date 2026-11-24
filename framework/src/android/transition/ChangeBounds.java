package android.transition;

public class ChangeBounds extends android.transition.Transition {
    private boolean mResizeClip;

    public ChangeBounds() {
    }
    public ChangeBounds(android.content.Context p0, android.util.AttributeSet p1) {
        super(p0, p1);
        android.content.res.TypedArray a = p0.obtainStyledAttributes(p1,
                new int[] {android.R.attr.resizeClip});
        setResizeClip(a.getBoolean(0, false));
        a.recycle();
    }
    public void captureEndValues(android.transition.TransitionValues p0) {
        // Never captured.
    }
    public void captureStartValues(android.transition.TransitionValues p0) {
        // Never captured.
    }
    public boolean getResizeClip() {
        return mResizeClip;
    }
    @Deprecated public void setReparent(boolean p0) {
        // Never played.
    }
    public void setResizeClip(boolean p0) {
        mResizeClip = p0;
    }
}
