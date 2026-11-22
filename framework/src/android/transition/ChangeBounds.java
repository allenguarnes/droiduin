package android.transition;

public class ChangeBounds extends android.transition.Transition {
    private boolean mResizeClip;

    public ChangeBounds() {
    }
    public ChangeBounds(android.content.Context p0, android.util.AttributeSet p1) {
        throw new droiduin.NotImplemented("android.transition.ChangeBounds#<init>(android.content.Context,android.util.AttributeSet)");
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
